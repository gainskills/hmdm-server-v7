#!/bin/bash
# Run the renewal workflow with real OpenSSL/keytool and isolated service fixtures.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
export TOMCAT_HOME="$tmp/tomcat" BASE_DOMAIN=mdm.example TOMCAT_USER=test
mkdir -p "$TOMCAT_HOME/conf" "$TOMCAT_HOME/ssl" "$tmp/certs"
server_xml="$TOMCAT_HOME/conf/server.xml"
ssl="$TOMCAT_HOME/ssl"
store="$ssl/$BASE_DOMAIN.jks"
password_file="$ssl/.keystore_pass.$BASE_DOMAIN"
printf '<Server>\n    <!--\n    <Connector port="8443" />\n    -->\n</Server>\n' > "$server_xml"
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj "/CN=$BASE_DOMAIN" \
    -keyout "$tmp/certs/privkey.pem" -out "$tmp/certs/cert.pem" 2>/dev/null
cp "$tmp/certs/cert.pem" "$tmp/certs/fullchain.pem"
cd "$tmp"
cat > fixtures.sh <<'FIXTURES'
set -eu
DOMAIN=$BASE_DOMAIN
HTTP_REDIRECT=1
chown() { :; }
mv() { [[ "$1" == -fT ]] || exit 1; command mv -f "$2" "$3"; }
firewall() {
    case "$1" in
        -D) echo removed > redirect ;;
        -C) grep -q restored redirect ;;
        -A) echo restored > redirect ;;
    esac
}
certbot() { [[ "${FAIL:-}" != certbot ]]; }
keytool() {
    if [[ "${FAIL:-}" == keytool ]]; then return 1; fi
    command keytool "$@"
}
FIXTURES
# Omit system discovery and service restart. Reject any remaining system commands.
cp fixtures.sh renew.sh
sed -n '/^SSL_DIR=/,/^ENCRYPTION=RSA/p' "$root/letsencrypt-ssl.sh" |
    sed 's@/sbin/iptables@firewall@g; s@^CERTBOT_DIR=.*@CERTBOT_DIR="$PWD/certs"@' >> renew.sh
if grep -Eq '/sbin/|/etc/|/var/lib/' renew.sh; then exit 1; fi
# Exercise the installer's actual connector check with a sandboxed renewal script.
mkdir scripts
printf '#!%s\n' "$BASH" > letsencrypt-ssl.sh
cat renew.sh >> letsencrypt-ssl.sh
cp fixtures.sh install.sh
printf '%s\n' 'SCRIPT_LOCATION="$PWD/scripts"' >> install.sh
awk '/^    install_renewal_script\(\)/ {copy=1} copy{print} /^    connector_found=/{exit}' "$root/hmdm_install.sh" >> install.sh
printf '%s\n' 'printf "%s" "$connector_found"' >> install.sh
check_connector() {
    found=$("$BASH" install.sh)
    [[ "$found" == "$1" ]] || { echo "Unexpected connector state $found" >&2; exit 1; }
}
"$BASH" renew.sh
test -s "$password_file"
# An active subdomain certificate must not supply the parent domain's password.
sed 's|<Server>|<Server><Certificate certificateKeystoreFile="/ssl/sub.mdm.example.jks" certificateKeystorePassword="unrelated"/>|' "$server_xml" > subdomain.xml
cp subdomain.xml "$server_xml"
printf '%s' 'no-newline' > "$password_file"
check_connector 0
printf '%s' 'no-newline' | cmp - "$password_file"
keytool -list -keystore "$store" -storepass:file "$password_file" >/dev/null

# A commented connector must also fall back to the domain-specific file.
sed 's|<Server>|<Server><!-- <Certificate certificateKeystoreFile="/ssl/mdm.example.jks" certificateKeystorePassword="unused"/> -->|' subdomain.xml > "$server_xml"
check_connector 0
printf '%s' 'no-newline' | cmp - "$password_file"
# The next active connector will write a newline on renewal.
printf '%s\n' 'no-newline' > initial
cp fixtures.sh configure.sh
printf '%s\n' 'server_xml="$TOMCAT_HOME/conf/server.xml"' 'ENCRYPTION_TYPE=RSA' >> configure.sh
awk '/^xml_escape_attr\(\)/{copy=1} copy{print} copy && /^}/{exit}' "$root/hmdm_install.sh" >> configure.sh
awk '/^                IFS= read -r password /{copy=1} copy{print} /mv -fT .*"\$server_xml"$/{exit}' "$root/hmdm_install.sh" >> configure.sh
"$BASH" configure.sh
grep -q 'certificateKeystorePassword=' "$server_xml"
check_connector 1
cmp initial "$password_file"
# A legacy connector can have XML entities and a stale password file.
printf '%s\n' '<Server><Certificate certificateKeystoreFile="mdm.example.jks" certificateKeystorePassword="old&amp;pass"/></Server>' > "$server_xml"
"$BASH" renew.sh
printf 'old&pass\n' | cmp - "$password_file"
keytool -list -keystore "$store" -storepass:file "$password_file" >/dev/null
cp "$store" saved
for failure in certbot keytool; do
    if FAIL=$failure "$BASH" renew.sh; then echo "Expected failure at $failure" >&2; exit 1; fi
    grep -q restored redirect
    cmp saved "$store"
done
echo "HTTPS renewal checks passed"

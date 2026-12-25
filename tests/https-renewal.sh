#!/bin/bash
# Run the native PEM renewal workflow with real OpenSSL certs and isolated service fixtures.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
export TOMCAT_HOME="$tmp/tomcat" BASE_DOMAIN=mdm.example TOMCAT_USER=test
mkdir -p "$TOMCAT_HOME/conf" "$TOMCAT_HOME/ssl" "$tmp/certs"
server_xml="$TOMCAT_HOME/conf/server.xml"
ssl="$TOMCAT_HOME/ssl"
key_pem="$ssl/$BASE_DOMAIN.key.pem"
fullchain_pem="$ssl/$BASE_DOMAIN.fullchain.pem"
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
FIXTURES
# Omit system discovery and service restart. Reject any remaining system commands.
cp fixtures.sh renew.sh
sed -n '/^SSL_DIR=/,/^\/usr\/sbin\/service/p' "$root/letsencrypt-ssl.sh" |
    sed '/^\/usr\/sbin\/service/d; s@/sbin/iptables@firewall@g; s@^CERTBOT_DIR=.*@CERTBOT_DIR="$PWD/certs"@' >> renew.sh
if grep -Eq '/sbin/|/etc/|/var/lib/' renew.sh; then
    echo "Unexpected system path in renew.sh" >&2
    exit 1
fi
# Ensure no legacy keytool/JKS conversion remains in letsencrypt-ssl.sh
if grep -Eq '\bkeytool\b|pkcs12|\.keystore_pass' "$root/letsencrypt-ssl.sh"; then
    echo "Legacy keytool/PKCS12 plumbing found in letsencrypt-ssl.sh" >&2
    exit 1
fi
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
    [[ "$found" == "$1" ]] || { echo "Unexpected connector state $found (expected $1)" >&2; exit 1; }
}

"$BASH" renew.sh
test -s "$key_pem" || { echo "Missing key PEM" >&2; exit 1; }
test -s "$fullchain_pem" || { echo "Missing fullchain PEM" >&2; exit 1; }
cmp "$tmp/certs/privkey.pem" "$key_pem" || { echo "Key PEM mismatch" >&2; exit 1; }
cmp "$tmp/certs/fullchain.pem" "$fullchain_pem" || { echo "Fullchain PEM mismatch" >&2; exit 1; }
[[ ! -e "$ssl/$BASE_DOMAIN.jks" && ! -e "$ssl/$BASE_DOMAIN.p12" ]] || { echo "Unexpected legacy JKS/P12 files" >&2; exit 1; }

# An active subdomain PEM certificate must not match the parent domain.
sed 's|<Server>|<Server><Certificate certificateKeyFile="/ssl/sub.mdm.example.key.pem" certificateFile="/ssl/sub.mdm.example.fullchain.pem"/>|' "$server_xml" > subdomain.xml
cp subdomain.xml "$server_xml"
check_connector 0

# A commented PEM connector must also report 0.
sed 's|<Server>|<Server><!-- <Certificate certificateKeyFile="/ssl/mdm.example.key.pem" certificateFile="/ssl/mdm.example.fullchain.pem"/> -->|' subdomain.xml > "$server_xml"
check_connector 0

# A legacy JKS connector warns and still reports 0 so operators migrate to native PEM.
printf '%s\n' '<Server><Certificate certificateKeystoreFile="/ssl/mdm.example.jks" certificateKeystorePassword="old"/></Server>' > "$server_xml"
check_connector 0 2>legacy.err
grep -q 'WARNING:.*legacy mdm.example.jks' legacy.err || { echo "Missing legacy JKS migration warning" >&2; exit 1; }

# Restore clean server.xml and exercise the installer's native PEM connector configuration.
printf '<Server>\n    <!--\n    <Connector port="8443" />\n    -->\n</Server>\n' > "$server_xml"
cp fixtures.sh configure.sh
printf '%s\n' 'server_xml="$TOMCAT_HOME/conf/server.xml"' >> configure.sh
awk '/^xml_escape_attr\(\)/{copy=1} copy{print} copy && /^}/{exit}' "$root/hmdm_install.sh" >> configure.sh
awk '/^                connector=/{copy=1} copy{print} /mv -fT .*"\$server_xml"$/{exit}' "$root/hmdm_install.sh" >> configure.sh
"$BASH" configure.sh
grep -q 'certificateKeyFile=' "$server_xml" || { echo "Missing certificateKeyFile in server.xml" >&2; exit 1; }
grep -q 'certificateFile=' "$server_xml" || { echo "Missing certificateFile in server.xml" >&2; exit 1; }
if grep -q 'certificateKeystorePassword=' "$server_xml"; then
    echo "Unexpected keystore password in server.xml" >&2
    exit 1
fi
check_connector 1

# Failures must restore the iptables redirect and preserve the previously installed PEM files.
cp "$key_pem" saved_key.pem
cp "$fullchain_pem" saved_fullchain.pem
if FAIL=certbot "$BASH" renew.sh; then
    echo "Expected failure at certbot" >&2
    exit 1
fi
grep -q restored redirect || { echo "HTTP redirect was not restored after certbot failure" >&2; exit 1; }
cmp saved_key.pem "$key_pem" || { echo "Key PEM changed on failure" >&2; exit 1; }
cmp saved_fullchain.pem "$fullchain_pem" || { echo "Fullchain PEM changed on failure" >&2; exit 1; }

rm -f "$tmp/certs/privkey.pem"
if "$BASH" renew.sh 2>/dev/null; then
    echo "Expected failure when Certbot PEM is missing" >&2
    exit 1
fi
cmp saved_key.pem "$key_pem" || { echo "Key PEM changed on missing cert failure" >&2; exit 1; }
cmp saved_fullchain.pem "$fullchain_pem" || { echo "Fullchain PEM changed on missing cert failure" >&2; exit 1; }

echo "HTTPS native PEM renewal checks passed"

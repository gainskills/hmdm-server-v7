#!/bin/bash
#
# LetsEncrypt renewal script for Headwind MDM
#
set -euo pipefail

# Set this parameter to 1 if you're redirecting port 80 to 8080 to be able to run Headwind MDM on port 80
HTTP_REDIRECT=0
DOMAIN=your-domain.com

# The installer pins the selected instance. Standalone copies use auto-detection.
TOMCAT_HOME=""
if [[ -z "$TOMCAT_HOME" ]]; then
    shopt -s nullglob
    tomcat_dirs=(/var/lib/tomcat*)
    if (( ${#tomcat_dirs[@]} == 0 )); then
        echo "No Tomcat installation found under /var/lib/tomcat*" >&2
        exit 1
    fi
    TOMCAT_HOME=$(printf '%s\n' "${tomcat_dirs[@]}" | sort -V | tail -n1)
fi
TOMCAT_USER=$(ls -ld "$TOMCAT_HOME/webapps" | awk '{print $3}')
TOMCAT_SERVICE=$(basename "$TOMCAT_HOME")
SSL_DIR="$TOMCAT_HOME/ssl"

if [[ "$DOMAIN" == "your-domain.com" ]]; then
    echo "Please edit this script and update HTTP_REDIRECT and DOMAIN variables!"
    exit 1
fi

mkdir -p -m 0750 "$SSL_DIR"
chown root:"$TOMCAT_USER" "$SSL_DIR"

chmod 0750 "$SSL_DIR"
PASS_FILE="$SSL_DIR/.keystore_pass.$DOMAIN"
SERVER_XML="$TOMCAT_HOME/conf/server.xml"
[[ -r "$SERVER_XML" ]] || { echo "Cannot read $SERVER_XML" >&2; exit 1; }
work=$(mktemp -d "$SSL_DIR/.renew.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
umask 077

# Older installers put the password in server.xml and the generated renewal script.
# Use the active connector's value on upgrade, including XML-escaped characters.
found=0
if grep -Fq -e "/$DOMAIN.jks" -e "\"$DOMAIN.jks" -e "'$DOMAIN.jks" "$SERVER_XML"; then
    command -v python3 >/dev/null || { echo "Install python3 to read the existing Tomcat connector." >&2; exit 1; }
    rc=0
    python3 -B -I - "$SERVER_XML" "$DOMAIN.jks" > "$work/password" <<'XML' || rc=$?
import os, sys, xml.etree.ElementTree as ET
values = {cert.get("certificateKeystorePassword") for cert in ET.parse(sys.argv[1]).iter("Certificate")
          if os.path.basename(cert.get("certificateKeystoreFile", "")) == sys.argv[2]}
if len(values) == 0:
    sys.exit(3)
if len(values) != 1:
    sys.exit("Cannot identify a unique Tomcat keystore password. Leaving the keystore unchanged.")
password = values.pop()
if not password or "${" in password or "\n" in password or "\r" in password:
    sys.exit("Cannot resolve Tomcat keystore password. Leaving the keystore unchanged.")
print(password)
XML
    if [[ $rc -eq 0 ]]; then found=1; elif [[ $rc -ne 3 ]]; then exit "$rc"; fi
fi
# The installer uses this same XML result to decide whether to offer setup.
if [[ ${1:-} == --report-connector ]]; then
    printf '%s\n' "$found" >&3
    exec 3>&-
fi
if [[ $found -eq 0 ]]; then
    if [[ -f "$PASS_FILE" ]]; then
        cp "$PASS_FILE" "$work/password"
    elif [[ -f "$SSL_DIR/.keystore_pass" ]]; then
        cp "$SSL_DIR/.keystore_pass" "$work/password"
    elif [[ -e "$SSL_DIR/$DOMAIN.jks" ]]; then
        echo "Existing keystore has no known password. Configure $PASS_FILE before renewing." >&2
        exit 1
    else
        openssl rand -hex 24 > "$work/password"
    fi
fi
IFS= read -r PASSWORD < "$work/password" || [[ -n "$PASSWORD" ]]
[[ -n "$PASSWORD" ]] || { echo "Empty keystore password" >&2; exit 1; }

# Only restore a rule actually removed by this invocation, even on Certbot failure.
(
    rule=(PREROUTING -t nat -p tcp -m tcp --dport 80 -j REDIRECT --to-ports 8080)
    if [[ "$HTTP_REDIRECT" == "1" ]] && /sbin/iptables -D "${rule[@]}"; then
        trap '/sbin/iptables -C "${rule[@]}" 2>/dev/null || /sbin/iptables -A "${rule[@]}"' EXIT
    fi
    certbot certonly --agree-tos --no-eff-email --standalone --keep-until-expiring -d "$DOMAIN"
)

CERTBOT_DIR="/etc/letsencrypt/live/$DOMAIN"
(
    export HMDM_KEYSTORE_PASS="$PASSWORD"
    openssl pkcs12 -export \
        -out "$work/store.p12" \
        -inkey "$CERTBOT_DIR/privkey.pem" \
        -in "$CERTBOT_DIR/cert.pem" \
        -certfile "$CERTBOT_DIR/fullchain.pem" \
        -passout env:HMDM_KEYSTORE_PASS
    keytool -importkeystore \
        -destkeystore "$work/store.jks" \
        -srckeystore "$work/store.p12" \
        -srcstoretype PKCS12 \
        -srcstorepass:env HMDM_KEYSTORE_PASS \
        -deststorepass:env HMDM_KEYSTORE_PASS \
        -noprompt
)
chown root:"$TOMCAT_USER" "$work/store.p12" "$work/store.jks"
chmod 640 "$work/store.p12" "$work/store.jks"
chmod 600 "$work/password"
mv -fT "$work/password" "$PASS_FILE"
mv -fT "$work/store.p12" "$SSL_DIR/$DOMAIN.p12"
mv -fT "$work/store.jks" "$SSL_DIR/$DOMAIN.jks"
echo "Keystore password saved in root-only file $PASS_FILE."

ENCRYPTION=RSA
CERTBOT_VERSION=$(certbot --version | awk '{print $2}' | awk '{n=split($1,A,"."); print A[1]}')
if [[ -n "$CERTBOT_VERSION" ]] && (( CERTBOT_VERSION >= 2 )); then
    # In certbot 2, default encryption is ECDSA so we need to adjust it in Tomcat config
    ENCRYPTION=EC
fi

echo "The certificates are stored here: $SSL_DIR/$DOMAIN.jks (mode 0640, root:$TOMCAT_USER)"
echo "Ensure $TOMCAT_HOME/conf/server.xml references $SSL_DIR/$DOMAIN.jks with type=\"$ENCRYPTION\"."

/usr/sbin/service "$TOMCAT_SERVICE" restart

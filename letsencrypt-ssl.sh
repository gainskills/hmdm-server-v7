#!/bin/bash
#
# LetsEncrypt renewal script for Headwind MDM (Tomcat 10.1+/11 native PEM & MQTT PEM)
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

SERVER_XML="$TOMCAT_HOME/conf/server.xml"
[[ -r "$SERVER_XML" ]] || { echo "Cannot read $SERVER_XML" >&2; exit 1; }
work=$(mktemp -d "$SSL_DIR/.renew.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
umask 077

# Detect whether Tomcat server.xml already configures a native PEM connector for this domain.
found=0
legacy_jks=0
if grep -Fq -e "$DOMAIN.key.pem" -e "$DOMAIN.jks" "$SERVER_XML"; then
    command -v python3 >/dev/null || { echo "Install python3 to inspect the existing Tomcat connector." >&2; exit 1; }
    connector_state=$(python3 -B -I - "$SERVER_XML" "$DOMAIN.key.pem" "$DOMAIN.jks" <<'XML'
import os, sys, xml.etree.ElementTree as ET
pem_found = False
jks_found = False
for cert in ET.parse(sys.argv[1]).iter("Certificate"):
    if os.path.basename(cert.get("certificateKeyFile", "")) == sys.argv[2]:
        pem_found = True
    if os.path.basename(cert.get("certificateKeystoreFile", "")) == sys.argv[3]:
        jks_found = True
print("pem" if pem_found else ("jks" if jks_found else "none"))
XML
    )
    if [[ "$connector_state" == "pem" ]]; then
        found=1
    elif [[ "$connector_state" == "jks" ]]; then
        legacy_jks=1
    fi
fi

# The installer uses this same XML result to decide whether to offer setup.
if [[ ${1:-} == --report-connector ]]; then
    printf '%s\n' "$found" >&3
    exec 3>&-
fi

# Only restore a rule actually removed by this invocation, even on Certbot failure.
(
    rule=(PREROUTING -t nat -p tcp -m tcp --dport 80 -j REDIRECT --to-ports 8080)
    if [[ "$HTTP_REDIRECT" == "1" ]] && /sbin/iptables -D "${rule[@]}"; then
        trap '/sbin/iptables -C "${rule[@]}" 2>/dev/null || /sbin/iptables -A "${rule[@]}"' EXIT
    fi
    certbot certonly --agree-tos --no-eff-email --standalone --keep-until-expiring -d "$DOMAIN"
)

CERTBOT_DIR="/etc/letsencrypt/live/$DOMAIN"
[[ -s "$CERTBOT_DIR/privkey.pem" && -s "$CERTBOT_DIR/fullchain.pem" ]] || {
    echo "Missing Certbot PEM files in $CERTBOT_DIR" >&2
    exit 1
}

cp -L "$CERTBOT_DIR/privkey.pem" "$work/key.pem"
cp -L "$CERTBOT_DIR/fullchain.pem" "$work/fullchain.pem"
chown root:"$TOMCAT_USER" "$work/key.pem" "$work/fullchain.pem"
chmod 640 "$work/key.pem"
chmod 644 "$work/fullchain.pem"
mv -fT "$work/key.pem" "$SSL_DIR/$DOMAIN.key.pem"
mv -fT "$work/fullchain.pem" "$SSL_DIR/$DOMAIN.fullchain.pem"

echo "The PEM certificates are stored here:"
echo "  Private key: $SSL_DIR/$DOMAIN.key.pem (mode 0640, root:$TOMCAT_USER)"
echo "  Full chain:  $SSL_DIR/$DOMAIN.fullchain.pem (mode 0644, root:$TOMCAT_USER)"
echo "Ensure $TOMCAT_HOME/conf/server.xml references them via certificateKeyFile and certificateFile."
echo "Embedded MQTT TLS can share the same files via ssl.pem.key.path and ssl.pem.cert.path."
if [[ "$legacy_jks" -eq 1 ]]; then
    echo "WARNING: $SERVER_XML still references legacy $DOMAIN.jks. Switch <Certificate> to:" >&2
    echo "  <Certificate certificateKeyFile=\"$SSL_DIR/$DOMAIN.key.pem\" certificateFile=\"$SSL_DIR/$DOMAIN.fullchain.pem\" />" >&2
fi

/usr/sbin/service "$TOMCAT_SERVICE" restart

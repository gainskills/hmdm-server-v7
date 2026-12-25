#!/bin/bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

apt update
apt install -y openjdk-21-jdk
systemctl stop tomcat9 || true
systemctl disable tomcat9 || true

# We do not create user because on Ubuntu 22.04 with Tomcat9 it already exists
TOMCAT_USER=tomcat
TOMCAT_BASE_URL="https://downloads.apache.org/tomcat/tomcat-11"
# Magic: read the directory contents
TOMCAT_VERSION=$(curl -fsSL "$TOMCAT_BASE_URL/" | grep -oE 'v11\.[0-9]+\.[0-9]+/' | sed 's|^v||; s|/$||' | sort -V | tail -n 1)
if [[ -z "$TOMCAT_VERSION" ]]; then
    echo "Failed to determine the latest Tomcat version" >&2
    exit 1
fi
TOMCAT_DIR_OLD="${TOMCAT_DIR_OLD:-/var/lib/tomcat9}"
TOMCAT_DIR_NEW="${TOMCAT_DIR_NEW:-/var/lib/tomcat11}"
CONTEXT_NAME="${CONTEXT_NAME:-ROOT}"
tmp_dir=$(mktemp -d)
trap 'rm -rf "$tmp_dir"' EXIT
archive="$tmp_dir/apache-tomcat-$TOMCAT_VERSION.tar.gz"
wget -O "$archive" "$TOMCAT_BASE_URL/v$TOMCAT_VERSION/bin/apache-tomcat-$TOMCAT_VERSION.tar.gz"
wget -O "$archive.sha512" "$TOMCAT_BASE_URL/v$TOMCAT_VERSION/bin/apache-tomcat-$TOMCAT_VERSION.tar.gz.sha512"
(cd "$tmp_dir" && sha512sum -c "$(basename "$archive.sha512")")
mkdir -p "$TOMCAT_DIR_NEW"
tar xzf "$archive" -C "$TOMCAT_DIR_NEW" --strip-components=1
chmod +x "$TOMCAT_DIR_NEW"/bin/*.sh
rm -rf "$TOMCAT_DIR_NEW"/webapps/*

# Copy old runtime data; preserve Tomcat 11's own server.xml (Tomcat 9 connectors/listeners are incompatible).
cp -rL "$TOMCAT_DIR_OLD/work" "$TOMCAT_DIR_NEW"
if [[ -d "$TOMCAT_DIR_OLD/ssl" ]]; then
    cp -r "$TOMCAT_DIR_OLD/ssl" "$TOMCAT_DIR_NEW"
fi
install -m 0640 -o root -g "$TOMCAT_USER" "$TOMCAT_DIR_OLD/conf/server.xml" "$TOMCAT_DIR_NEW/conf/server.xml.tomcat9.bak"
echo "Saved Tomcat 9 server.xml to $TOMCAT_DIR_NEW/conf/server.xml.tomcat9.bak; merge custom TLS connectors into $TOMCAT_DIR_NEW/conf/server.xml manually."
mkdir -p "$TOMCAT_DIR_NEW/conf/Catalina/localhost"
chown root:"$TOMCAT_USER" "$TOMCAT_DIR_NEW/conf/Catalina/localhost"
chmod 750 "$TOMCAT_DIR_NEW/conf/Catalina/localhost"
(
    umask 027
    tmp_ctx_xml=$(mktemp "$TOMCAT_DIR_NEW/conf/Catalina/localhost/.${CONTEXT_NAME}.XXXXXXXX")
    trap 'rm -f "$tmp_ctx_xml"' EXIT
    sed -e 's/tomcat9/tomcat11/g' -e 's/name="log4j\.config"/name="logback.config"/g' -e 's/log4j-hmdm\.xml/logback-hmdm.xml/g' \
        "$TOMCAT_DIR_OLD/conf/Catalina/localhost/${CONTEXT_NAME}.xml" > "$tmp_ctx_xml"
    chown root:"$TOMCAT_USER" "$tmp_ctx_xml"
    chmod 640 "$tmp_ctx_xml"
    mv -fT "$tmp_ctx_xml" "$TOMCAT_DIR_NEW/conf/Catalina/localhost/${CONTEXT_NAME}.xml"
)

cd "$SCRIPT_DIR"

# Generate Logback configuration if migrating from Log4j
if [[ ! -f "$TOMCAT_DIR_NEW/work/logback-hmdm.xml" && -f "./install/logback_template.xml" ]]; then
    sed "s|_BASE_DIRECTORY_|$TOMCAT_DIR_NEW/work|g" ./install/logback_template.xml > "$TOMCAT_DIR_NEW/work/logback-hmdm.xml"
fi

# Validate and deploy shared libraries and WAR
LIB_DIR="./lib"
if [[ -d "./target/shared-libs" ]]; then
    LIB_DIR="./target/shared-libs"
fi
bash ./install/check-shared-libs.sh "$LIB_DIR" "$TOMCAT_DIR_NEW/lib"
cp "$LIB_DIR"/*.jar "$TOMCAT_DIR_NEW/lib/"
SERVER_WAR=./server/target/launcher.war
if [[ ! -f "$SERVER_WAR" ]]; then
    shopt -s nullglob
    war_candidates=(hmdm*.war)
    shopt -u nullglob
    if (( ${#war_candidates[@]} > 0 )); then
        SERVER_WAR=$(printf '%s\n' "${war_candidates[@]}" | sort -V | tail -n 1)
    else
        echo "FAILED to find the WAR file of Headwind MDM!" >&2
        exit 1
    fi
fi
cp "$SERVER_WAR" "$TOMCAT_DIR_NEW/webapps/${CONTEXT_NAME}.war"
chmod 644 "$TOMCAT_DIR_NEW/webapps/${CONTEXT_NAME}.war"

# Keep bin/, lib/, conf/, and ssl/ root-owned (group-readable by tomcat); grant tomcat write access only to runtime directories.
chown -R root:"$TOMCAT_USER" "$TOMCAT_DIR_NEW/bin" "$TOMCAT_DIR_NEW/lib" "$TOMCAT_DIR_NEW/conf"
if [[ -d "$TOMCAT_DIR_NEW/ssl" ]]; then
    chown -R root:"$TOMCAT_USER" "$TOMCAT_DIR_NEW/ssl"
    chmod 750 "$TOMCAT_DIR_NEW/ssl"
    find "$TOMCAT_DIR_NEW/ssl" -type f ! -name '.keystore_pass*' -exec chmod 640 {} +
    find "$TOMCAT_DIR_NEW/ssl" -type f -name '*.fullchain.pem' -exec chmod 644 {} +
    find "$TOMCAT_DIR_NEW/ssl" -type f -name '.keystore_pass*' -exec chmod 600 {} +
fi
chown -R "$TOMCAT_USER:$TOMCAT_USER" "$TOMCAT_DIR_NEW/work" "$TOMCAT_DIR_NEW/temp" "$TOMCAT_DIR_NEW/logs" "$TOMCAT_DIR_NEW/webapps"

cp tomcat11.service /etc/systemd/system
systemctl daemon-reload
systemctl enable tomcat11
systemctl start tomcat11

# Update legacy Headwind MDM scripts if present (preserve scripts already using sort -V)
for script in /opt/hmdm/letsencrypt-ssl.sh /opt/hmdm/update-web-app.sh; do
    if [[ -f "$script" ]]; then
        sed -i 's#ls -d /var/lib/tomcat\* | tail -n1#ls -d /var/lib/tomcat* | sort -V | tail -n1#g' "$script"
    fi
done
if [[ -f /opt/hmdm/cpu_monitor.sh ]]; then
    sed -i 's/tomcat9/tomcat11/g' /opt/hmdm/cpu_monitor.sh
fi



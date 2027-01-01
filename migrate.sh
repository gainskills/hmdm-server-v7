#!/bin/bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

apt update
java_home=${JAVA_HOME:-}
if [[ -z "$java_home" ]]; then
    apt install -y openjdk-25-jdk-headless || {
        echo "Install a Java 25 JDK and rerun with JAVA_HOME pointing to it." >&2
        exit 1
    }
    java_home=$(dpkg -L openjdk-25-jdk-headless | sed -n 's|/bin/javac$||p')
fi
apt install -y python3
if ! [[ "$java_home" =~ ^/[a-zA-Z0-9_./+-]+$ ]] ||
   ! java_version=$("$java_home/bin/java" -version 2>&1) ||
   ! [[ "$java_version" =~ (openjdk|java)\ version\ \"([1-9][0-9]*)([.\"+-]) ]] ||
   (( BASH_REMATCH[2] < 25 )); then
    echo "Set JAVA_HOME to a Java 25 or later installation at an absolute path without spaces or systemd special characters." >&2
    exit 1
fi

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
cd "$SCRIPT_DIR"
case "$CONTEXT_NAME" in
    */*|.|..) echo "Invalid Tomcat context name" >&2; exit 1 ;;
esac
if [[ ! -f "$TOMCAT_DIR_OLD/conf/Catalina/localhost/$CONTEXT_NAME.xml" || ! -d "$TOMCAT_DIR_OLD/work" ]]; then
    echo "Missing Tomcat 9 context or work directory" >&2
    exit 1
fi
if [[ ! "$TOMCAT_DIR_NEW" =~ ^/[a-zA-Z0-9_./+-]+$ || -e "$TOMCAT_DIR_NEW" || -L "$TOMCAT_DIR_NEW" ]]; then
    echo "Choose a new absolute Tomcat installation path without spaces or systemd special characters" >&2
    exit 1
fi
unit=/etc/systemd/system/tomcat11.service
if [[ -e "$unit" || -L "$unit" ]] || systemctl is-active --quiet tomcat11; then
    echo "Tomcat 11 is already installed" >&2
    exit 1
fi
tmp_dir=$(mktemp -d)
trap 'rm -rf "$tmp_dir"' EXIT
archive="$tmp_dir/apache-tomcat-$TOMCAT_VERSION.tar.gz"
wget -O "$archive" "$TOMCAT_BASE_URL/v$TOMCAT_VERSION/bin/apache-tomcat-$TOMCAT_VERSION.tar.gz"
wget -O "$archive.sha512" "$TOMCAT_BASE_URL/v$TOMCAT_VERSION/bin/apache-tomcat-$TOMCAT_VERSION.tar.gz.sha512"
(cd "$tmp_dir" && sha512sum -c "$(basename "$archive.sha512")")
mkdir -p "$(dirname "$TOMCAT_DIR_NEW")"
# Never clean up a pre-existing target. Only arm this trap after exclusive creation.
mkdir -m 0755 "$TOMCAT_DIR_NEW"
trap 'rm -rf -- "$tmp_dir" "$TOMCAT_DIR_NEW"' EXIT
tar xzf "$archive" --no-same-owner -C "$TOMCAT_DIR_NEW" --strip-components=1
chmod +x "$TOMCAT_DIR_NEW"/bin/*.sh
[[ -x "$TOMCAT_DIR_NEW/bin/startup.sh" && -x "$TOMCAT_DIR_NEW/bin/shutdown.sh" ]] || exit 1
rm -rf "$TOMCAT_DIR_NEW"/webapps/*

# Copy old runtime data; preserve Tomcat 11's own server.xml (Tomcat 9 connectors/listeners are incompatible).
if [[ -d "$TOMCAT_DIR_OLD/ssl" ]]; then
    cp -r "$TOMCAT_DIR_OLD/ssl" "$TOMCAT_DIR_NEW"
fi
install -m 0640 -o root -g "$TOMCAT_USER" "$TOMCAT_DIR_OLD/conf/server.xml" "$TOMCAT_DIR_NEW/conf/server.xml.tomcat9.bak"
echo "Saved Tomcat 9 server.xml to $TOMCAT_DIR_NEW/conf/server.xml.tomcat9.bak; merge custom TLS connectors into $TOMCAT_DIR_NEW/conf/server.xml manually."
mkdir -p "$TOMCAT_DIR_NEW/conf/Catalina/localhost"
chmod 750 "$TOMCAT_DIR_NEW/conf/Catalina/localhost"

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
chmod 750 "$TOMCAT_DIR_NEW"/{bin,conf,conf/Catalina,lib}
find "$TOMCAT_DIR_NEW/conf" -type d -exec chmod 750 {} +
find "$TOMCAT_DIR_NEW/conf" -type f -exec chmod 640 {} +
if [[ -d "$TOMCAT_DIR_NEW/ssl" ]]; then
    chown -R root:"$TOMCAT_USER" "$TOMCAT_DIR_NEW/ssl"
    chmod 750 "$TOMCAT_DIR_NEW/ssl"
    find "$TOMCAT_DIR_NEW/ssl" -type f ! -name '.keystore_pass*' -exec chmod 640 {} +
    find "$TOMCAT_DIR_NEW/ssl" -type f -name '*.fullchain.pem' -exec chmod 644 {} +
    find "$TOMCAT_DIR_NEW/ssl" -type f -name '.keystore_pass*' -exec chmod 600 {} +
fi
# Prepare the context, service and logging before taking Tomcat 9 offline.
files_directory=$(umask 077; python3 -I install/migrate-context.py "$TOMCAT_DIR_OLD" "$TOMCAT_DIR_NEW" "$CONTEXT_NAME")
context="$TOMCAT_DIR_NEW/conf/Catalina/localhost/$CONTEXT_NAME.xml"
chown root:"$TOMCAT_USER" "$context"
chmod 640 "$context"
sed "s|_BASE_DIRECTORY_|$TOMCAT_DIR_NEW/work|g" install/logback_template.xml > "$tmp_dir/logback-hmdm.xml"
sed -e "s|/var/lib/tomcat11|$TOMCAT_DIR_NEW|g" -e "s|/usr/lib/jvm/default-java|$java_home|g" tomcat11.service > "$tmp_dir/tomcat11.service"
trap 'rm -f -- "$unit"; rm -rf -- "$tmp_dir" "$TOMCAT_DIR_NEW"' EXIT
install -m 0644 "$tmp_dir/tomcat11.service" "$unit"
systemctl daemon-reload

# Copy live data only once writes have stopped.
was_active=0
if systemctl is-active --quiet tomcat9; then was_active=1; fi
starting=0
recover() {
    rm -rf "$tmp_dir"
    if (( starting )); then
        systemctl stop tomcat11 || true
        echo "Tomcat 11 startup failed. Tomcat 9 is disabled. Check logs and restore the pre-migration database backup before rolling back to Tomcat 9." >&2
    else
        rm -f -- "$unit"
        rm -rf -- "$TOMCAT_DIR_NEW"
        systemctl daemon-reload || true
        if (( was_active )); then systemctl start tomcat9; fi
    fi
}
systemctl stop tomcat9
trap recover EXIT
cp -a "$TOMCAT_DIR_OLD/work/." "$TOMCAT_DIR_NEW/work/"
if [[ ! -e "$TOMCAT_DIR_NEW/work/logback-hmdm.xml" && ! -L "$TOMCAT_DIR_NEW/work/logback-hmdm.xml" ]]; then
    cp "$tmp_dir/logback-hmdm.xml" "$TOMCAT_DIR_NEW/work/"
fi
chown -R "$TOMCAT_USER:$TOMCAT_USER" "$TOMCAT_DIR_NEW/work" "$TOMCAT_DIR_NEW/temp" "$TOMCAT_DIR_NEW/logs" "$TOMCAT_DIR_NEW/webapps"

# The first start can migrate PostgreSQL even if the readiness check fails.
systemctl disable tomcat9
starting=1
systemctl start tomcat11
flag="$TOMCAT_DIR_NEW/temp/hmdm_install_flag"
for i in {1..120}; do
    [[ ! -f "$flag" ]] || break
    systemctl is-active --quiet tomcat11 || exit 1
    sleep 1
done
[[ -f "$flag" && $(< "$flag") == OK ]] || exit 1
trap 'rm -rf "$tmp_dir"' EXIT
rm -f "$flag"
systemctl enable tomcat11

# Update legacy Headwind MDM scripts if present (preserve scripts already using sort -V)
if [[ -f /opt/hmdm/update-web-app.sh ]]; then
    bash ./install/install-updater.sh /opt/hmdm "$TOMCAT_DIR_NEW" tomcat11 "$files_directory" "$CONTEXT_NAME.war" "$flag"
fi
script=/opt/hmdm/letsencrypt-ssl.sh
if [[ -f "$script" ]]; then
    sed -i 's#ls -d /var/lib/tomcat\* | tail -n1#ls -d /var/lib/tomcat* | sort -V | tail -n1#g' "$script"
fi
if [[ -f /opt/hmdm/cpu_monitor.sh ]]; then
    sed -i 's/tomcat9/tomcat11/g' /opt/hmdm/cpu_monitor.sh
fi



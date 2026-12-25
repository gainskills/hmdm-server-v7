#!/bin/bash
#
# Web application update script
set -euo pipefail

shopt -s nullglob
tomcat_dirs=(/var/lib/tomcat*)
if (( ${#tomcat_dirs[@]} == 0 )); then
    echo "No Tomcat installation found under /var/lib/tomcat*" >&2
    exit 1
fi
TOMCAT_HOME=$(printf '%s\n' "${tomcat_dirs[@]}" | sort -V | tail -n1)
TOMCAT_SERVICE=$(basename "$TOMCAT_HOME")
TOMCAT_USER=$(stat -c '%U' "$TOMCAT_HOME/webapps" 2>/dev/null || ls -ld "$TOMCAT_HOME/webapps" | awk '{print $3}')
FILES_DIRECTORY=$(realpath -e -- "${FILES_DIRECTORY:-$TOMCAT_HOME/work/files}")
WAR_NAME="${WAR_NAME:-ROOT.war}"
WAR_FILE="$TOMCAT_HOME/webapps/$WAR_NAME"
MANIFEST_FILE="$FILES_DIRECTORY/hmdm_web_update_manifest.txt"

if [[ ! -f "$MANIFEST_FILE" || -L "$MANIFEST_FILE" ]]; then
    echo "No updates found. Select 'admin - Check for updates' in the web panel"
    exit 1
fi

IFS= read -r RAW_WAR_PATH < "$MANIFEST_FILE" || true
if [[ -z "$RAW_WAR_PATH" ]]; then
    echo "Update manifest is empty." >&2
    exit 1
fi
if [[ -L "$RAW_WAR_PATH" ]]; then
    echo "Refusing symlink update path: $RAW_WAR_PATH" >&2
    exit 1
fi
NEW_WAR_FILE=$(realpath -e -- "$RAW_WAR_PATH") || {
    echo "$RAW_WAR_PATH is not found."
    echo " Select 'admin - Check for updates - Get updates' in the web panel"
    exit 1
}

# Confine the candidate WAR strictly inside $FILES_DIRECTORY and require a regular .war file.
if [[ "$NEW_WAR_FILE" != "$FILES_DIRECTORY/"* || "$NEW_WAR_FILE" != *.war || ! -f "$NEW_WAR_FILE" ]]; then
    echo "Refusing invalid update WAR path outside $FILES_DIRECTORY: $NEW_WAR_FILE" >&2
    exit 1
fi

echo "Version to install: $NEW_WAR_FILE"
echo "Destination: $WAR_FILE"
read -p "Update web panel? [Y/n]? " -n 1 -r
echo

if [[ ! "$REPLY" =~ ^[Yy]$ ]]; then
    exit 1
fi

# Note: major upgrades that update shared-libs require running install/check-shared-libs.sh and syncing $TOMCAT_HOME/lib.
service "$TOMCAT_SERVICE" stop
install -m 0644 -o root -g "$TOMCAT_USER" -- "$NEW_WAR_FILE" "$WAR_FILE"
rm -f -- "$NEW_WAR_FILE" "$MANIFEST_FILE"
service "$TOMCAT_SERVICE" start

echo "Update successful. Please check the web panel version in 'admin - About'."

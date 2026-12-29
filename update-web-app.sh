#!/bin/bash
#
# Web application update script
set -euo pipefail

TOMCAT_HOME=${default_home:-}
if [[ -z "$TOMCAT_HOME" ]]; then
    shopt -s nullglob
    tomcat_dirs=(/var/lib/tomcat11*)
    if (( ${#tomcat_dirs[@]} == 0 )); then
        echo "No Tomcat 11 installation found under /var/lib/tomcat11*" >&2
        exit 1
    fi
    TOMCAT_HOME=$(printf '%s\n' "${tomcat_dirs[@]}" | sort -V | tail -n1)
fi
TOMCAT_SERVICE=${default_service:-$(basename "$TOMCAT_HOME")}
TOMCAT_USER=$(stat -c '%U' "$TOMCAT_HOME/webapps" 2>/dev/null || ls -ld "$TOMCAT_HOME/webapps" | awk '{print $3}')
FILES_DIRECTORY=$(realpath -e -- "${FILES_DIRECTORY:-${default_files:-$TOMCAT_HOME/work/files}}")
WAR_NAME="${WAR_NAME:-${default_war:-ROOT.war}}"
case "$WAR_NAME" in
    */*|.|..) echo "Invalid Tomcat WAR name" >&2; exit 1 ;;
esac
WAR_FILE="$TOMCAT_HOME/webapps/$WAR_NAME"
INSTALL_FLAG_FILE=${INSTALL_FLAG_FILE:-${default_flag:-$TOMCAT_HOME/work/hmdm_install_flag}}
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

# The installed standalone updater embeds the same check used by the installer.
if ! declare -F check_tomcat >/dev/null; then
    source "$(dirname "$0")/install/check-tomcat.sh"
fi
check_tomcat

echo "Version to install: $NEW_WAR_FILE"
echo "Destination: $WAR_FILE"
read -p "Update web panel? [Y/n]? " -n 1 -r
echo

if [[ ! "$REPLY" =~ ^[Yy]$ ]]; then
    exit 1
fi

# Note: major upgrades that update shared-libs require running install/check-shared-libs.sh and syncing $TOMCAT_HOME/lib.
stage=$(mktemp "$TOMCAT_HOME/webapps/.update.XXXXXXXX")
trap 'rm -f -- "$stage"' EXIT
install -m 0644 -o root -g "$TOMCAT_USER" -- "$NEW_WAR_FILE" "$stage"
# The installed standalone updater embeds the validator.
if ! declare -F check_war >/dev/null; then
    check_war() { python3 -I "$(dirname "$0")/install/check-war.py" "$1"; }
fi
check_war "$stage"

backup=$(mktemp "$TOMCAT_HOME/$WAR_NAME.bak.XXXXXXXX")
cp -- "$WAR_FILE" "$backup"
echo "Previous WAR saved to $backup"
service "$TOMCAT_SERVICE" stop
rm -f -- "$INSTALL_FLAG_FILE"
mv -fT "$stage" "$WAR_FILE"
if service "$TOMCAT_SERVICE" start; then
    for i in {1..120}; do
        [[ ! -f "$INSTALL_FLAG_FILE" ]] || break
        sleep 1
    done
    if [[ -f "$INSTALL_FLAG_FILE" && $(< "$INSTALL_FLAG_FILE") == OK ]]; then
        rm -f -- "$INSTALL_FLAG_FILE" "$NEW_WAR_FILE" "$MANIFEST_FILE"
        echo "Update successful. Please check the web panel version in 'admin - About'."
        exit 0
    fi
fi
service "$TOMCAT_SERVICE" stop || true
echo "Headwind MDM startup failed. Check logs and database migrations before restoring $backup." >&2
exit 1

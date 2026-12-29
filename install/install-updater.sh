#!/bin/bash
# Embed shell-quoted installation defaults in the standalone updater.
set -eu
target=$1/update-web-app.sh
tmp=$(mktemp "$1/.updater.XXXXXXXX")
trap 'rm -f "$tmp"' EXIT
{
    printf '#!/bin/bash\n'
    printf 'default_home=%q\ndefault_service=%q\ndefault_files=%q\ndefault_war=%q\n' "$2" "$3" "$4" "$5"
    printf 'default_flag=%q\n' "$6"
    cat ./install/check-tomcat.sh
    cat <<'SHELL'
check_war() {
    python3 -I - "$1" <<'PYTHON'
SHELL
    cat ./install/check-war.py
    printf 'PYTHON\n}\n'
    tail -n +2 ./update-web-app.sh
} > "$tmp"
chmod 755 "$tmp"
mv -fT "$tmp" "$target"

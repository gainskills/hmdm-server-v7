#!/usr/bin/env bash
#
# Creates a new Headwind MDM plugin from the template in templates/simple
# and adds it to plugins/pom.xml and server/pom.xml (commented out for the war packaging).
#
# Usage: plugin-dev/create-plugin-simple.sh
#

set -eu

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
TEMPLATE_DIR="$SCRIPT_DIR/templates/simple"
PLUGINS_DIR="$ROOT_DIR/plugins"
PLUGINS_POM="$PLUGINS_DIR/pom.xml"
SERVER_POM="$ROOT_DIR/server/pom.xml"
DEFAULT_PORT=4250

fail() {
    echo "Error: $1" >&2
    exit 1
}

# Asks a yes/no question, returns 0 for yes and 1 for no
ask_yes_no() {
    while true; do
        read -r -p "$1 [y/n]: " answer
        case "$answer" in
            y|Y|yes|Yes|YES) return 0 ;;
            n|N|no|No|NO) return 1 ;;
            *) echo "Please answer y or n." ;;
        esac
    done
}

# Trims leading and trailing spaces
trim() {
    printf '%s' "$1" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//'
}

# The text is inserted into Java, XML, SQL and JSON files, so the special characters are not allowed
is_safe_text() {
    case "$1" in
        *\"*|*\'*|*\\*|*\<*|*\>*|*\&*|*\$*) return 1 ;;
    esac
    return 0
}

command -v perl >/dev/null 2>&1 || fail "perl is required to run this script."
[ -d "$TEMPLATE_DIR" ] || fail "Template directory not found: $TEMPLATE_DIR"

# ---------------------------------------------------------------------------------------------------------------------
# Questions
# ---------------------------------------------------------------------------------------------------------------------

while true; do
    read -r -p "Enter the plugin identifier (a word, e.g. demo): " PLUGIN_ID
    PLUGIN_ID="$(trim "$PLUGIN_ID")"
    if printf '%s' "$PLUGIN_ID" | grep -Eq '^[a-z][a-z0-9]*$'; then
        break
    fi
    echo "The identifier must start with a lowercase Latin letter and contain only lowercase Latin letters and digits."
done

if [ -e "$PLUGINS_DIR/$PLUGIN_ID" ]; then
    fail "The plugin directory already exists: $PLUGINS_DIR/$PLUGIN_ID"
fi

while true; do
    read -r -p "Enter the plugin description (what is its purpose): " PLUGIN_DESCRIPTION
    PLUGIN_DESCRIPTION="$(trim "$PLUGIN_DESCRIPTION")"
    if [ -z "$PLUGIN_DESCRIPTION" ]; then
        echo "The description must not be empty."
    elif ! is_safe_text "$PLUGIN_DESCRIPTION"; then
        echo "The description must not contain the characters: \" ' \\ < > & \$"
    else
        break
    fi
done

PLUGIN_CLASS="$(printf '%s' "${PLUGIN_ID:0:1}" | tr '[:lower:]' '[:upper:]')${PLUGIN_ID:1}"
PLUGIN_ID_UPPER="$(printf '%s' "$PLUGIN_ID" | tr '[:lower:]' '[:upper:]')"
DEFAULT_NAME="$PLUGIN_CLASS Plugin"

while true; do
    read -r -p "Enter the plugin name (shown in the menu) [$DEFAULT_NAME]: " PLUGIN_NAME
    PLUGIN_NAME="$(trim "$PLUGIN_NAME")"
    [ -n "$PLUGIN_NAME" ] || PLUGIN_NAME="$DEFAULT_NAME"
    if is_safe_text "$PLUGIN_NAME"; then
        break
    fi
    echo "The name must not contain the characters: \" ' \\ < > & \$"
done

echo "Material icon list is available at"
echo "https://www.angularjswiki.com/angular/angular-material-icons-list-mat-icon-list/"
while true; do
    read -r -p "Enter the plugin icon id (e.g. extension): " PLUGIN_ICON
    PLUGIN_ICON="$(trim "$PLUGIN_ICON")"
    if printf '%s' "$PLUGIN_ICON" | grep -Eq '^[a-z0-9_]+$'; then
        break
    fi
    echo "The icon id must contain only lowercase Latin letters, digits and underscores."
done

while true; do
    read -r -p "Enter the plugin packaging option (defaults to war): " PLUGIN_PACKAGING
    PLUGIN_PACKAGING="$(trim "$PLUGIN_PACKAGING" | tr '[:upper:]' '[:lower:]')"
    [ -n "$PLUGIN_PACKAGING" ] || PLUGIN_PACKAGING="war"
    case "$PLUGIN_PACKAGING" in
        war|jar) break ;;
    esac
    echo "The packaging option must be war or jar."
done

if ask_yes_no "Does the plugin have an action for a single device in the list?"; then
    DEVICE_ACTION=1
else
    DEVICE_ACTION=0
fi

SETTINGS_PERMISSION_REQUIRED=0
if ask_yes_no "Does the plugin have a settings page?"; then
    HAS_SETTINGS=1
    if ask_yes_no "Is a separate permission required to access the plugin settings?"; then
        SETTINGS_PERMISSION_REQUIRED=1
    fi
else
    HAS_SETTINGS=0
fi

while true; do
    read -r -p "Enter the port for development purposes [$DEFAULT_PORT]: " DEV_PORT
    DEV_PORT="$(trim "$DEV_PORT")"
    [ -n "$DEV_PORT" ] || DEV_PORT="$DEFAULT_PORT"
    if ! printf '%s' "$DEV_PORT" | grep -Eq '^[0-9]+$' || [ "$DEV_PORT" -lt 1024 ] || [ "$DEV_PORT" -gt 65535 ]; then
        echo "The port must be a number from 1024 to 65535."
        continue
    fi
    USED_BY="$(grep -l "localhost:$DEV_PORT'" "$PLUGINS_DIR"/*/src/main/resources/liquibase/*.xml 2>/dev/null || true)"
    if [ -n "$USED_BY" ]; then
        echo "The port $DEV_PORT is already used in:"
        echo "$USED_BY"
        continue
    fi
    break
done

if [ "$SETTINGS_PERMISSION_REQUIRED" = 1 ]; then
    SETTINGS_PERMISSION="plugin_${PLUGIN_ID}_settings_access"
else
    SETTINGS_PERMISSION="plugin_${PLUGIN_ID}_access"
fi

yes_no() {
    if [ "$1" = 1 ]; then echo "yes"; else echo "no"; fi
}

echo
echo "The plugin will be created with the following parameters:"
echo "  Identifier:                    $PLUGIN_ID"
echo "  Description:                   $PLUGIN_DESCRIPTION"
echo "  Name:                          $PLUGIN_NAME"
echo "  Icon:                          $PLUGIN_ICON"
echo "  Packaging:                     $PLUGIN_PACKAGING"
echo "  Action for a device:           $(yes_no $DEVICE_ACTION)"
echo "  Settings page:                 $(yes_no $HAS_SETTINGS)"
echo "  Separate settings permission:  $(yes_no $SETTINGS_PERMISSION_REQUIRED)"
echo "  Development port:              $DEV_PORT"
echo "  Directory:                     $PLUGINS_DIR/$PLUGIN_ID"
echo
ask_yes_no "Create the plugin?" || { echo "Cancelled."; exit 0; }

# ---------------------------------------------------------------------------------------------------------------------
# Generation
# ---------------------------------------------------------------------------------------------------------------------

PLUGIN_DIR="$PLUGINS_DIR/$PLUGIN_ID"

cleanup_on_error() {
    echo "Error: the plugin was not created, removing $PLUGIN_DIR" >&2
    rm -rf "$PLUGIN_DIR"
}
trap cleanup_on_error ERR

cp -R "$TEMPLATE_DIR" "$PLUGIN_DIR"

# Rename files and directories (children first)
find "$PLUGIN_DIR" -depth -name '*__PLUGIN_*' | while IFS= read -r path; do
    dir="$(dirname "$path")"
    name="$(basename "$path")"
    name="${name//__PLUGIN_ID__/$PLUGIN_ID}"
    name="${name//__PLUGIN_CLASS__/$PLUGIN_CLASS}"
    mv "$path" "$dir/$name"
done

# Remove the settings files if there's no settings page
if [ "$HAS_SETTINGS" = 0 ]; then
    JAVA_DIR="$PLUGIN_DIR/src/main/java/com/hmdm/plugins/$PLUGIN_ID"
    rm -rf "$PLUGIN_DIR/src/main/web/projects/$PLUGIN_ID/src/app/pages/settings"
    rm -f "$JAVA_DIR/rest/${PLUGIN_CLASS}SettingsResource.java"
    rm -f "$JAVA_DIR/persistence/${PLUGIN_CLASS}SettingsDAO.java"
    rm -rf "$JAVA_DIR/persistence/domain"
fi

NO_DEVICE_ACTION=$((1 - DEVICE_ACTION))
HAS_SETTINGS_SQL="$([ "$HAS_SETTINGS" = 1 ] && echo true || echo false)"
ENABLED_FOR_DEVICE_SQL="$([ "$DEVICE_ACTION" = 1 ] && echo true || echo false)"

# Process the optional blocks and replace the placeholders in all text files
export F_SETTINGS="$HAS_SETTINGS"
export F_SETTINGS_PERMISSION="$SETTINGS_PERMISSION_REQUIRED"
export F_DEVICE_ACTION="$DEVICE_ACTION"
export F_NO_DEVICE_ACTION="$NO_DEVICE_ACTION"
export P_ID="$PLUGIN_ID"
export P_ID_UPPER="$PLUGIN_ID_UPPER"
export P_CLASS="$PLUGIN_CLASS"
export P_NAME="$PLUGIN_NAME"
export P_DESCRIPTION="$PLUGIN_DESCRIPTION"
export P_ICON="$PLUGIN_ICON"
export P_PACKAGING="$PLUGIN_PACKAGING"
export P_PORT="$DEV_PORT"
export P_DATE="$(date '+%d.%m.%Y-%H:%M')"
export P_HAS_SETTINGS="$HAS_SETTINGS_SQL"
export P_ENABLED_FOR_DEVICE="$ENABLED_FOR_DEVICE_SQL"
export P_SETTINGS_PERMISSION="$SETTINGS_PERMISSION"

find "$PLUGIN_DIR" -type f ! -name '*.ico' -print0 | xargs -0 perl -0pi -e '
    for my $block (qw(SETTINGS SETTINGS_PERMISSION DEVICE_ACTION NO_DEVICE_ACTION)) {
        if ($ENV{"F_$block"}) {
            s/^[^\n]*\@\@(?:IF|END)_\Q$block\E\@\@[^\n]*\n//mg;
        } else {
            s/^[^\n]*\@\@IF_\Q$block\E\@\@[^\n]*\n.*?^[^\n]*\@\@END_\Q$block\E\@\@[^\n]*\n//msg;
        }
    }
    s/__PLUGIN_ID_UPPER__/$ENV{P_ID_UPPER}/g;
    s/__PLUGIN_ID__/$ENV{P_ID}/g;
    s/__PLUGIN_CLASS__/$ENV{P_CLASS}/g;
    s/__PLUGIN_NAME__/$ENV{P_NAME}/g;
    s/__PLUGIN_DESCRIPTION__/$ENV{P_DESCRIPTION}/g;
    s/__PLUGIN_ICON__/$ENV{P_ICON}/g;
    s/__PLUGIN_PACKAGING__/$ENV{P_PACKAGING}/g;
    s/__DEV_PORT__/$ENV{P_PORT}/g;
    s/__CHANGESET_DATE__/$ENV{P_DATE}/g;
    s/__HAS_SETTINGS__/$ENV{P_HAS_SETTINGS}/g;
    s/__ENABLED_FOR_DEVICE__/$ENV{P_ENABLED_FOR_DEVICE}/g;
    s/__SETTINGS_PERMISSION__/$ENV{P_SETTINGS_PERMISSION}/g;
'

trap - ERR

# ---------------------------------------------------------------------------------------------------------------------
# Register the plugin in pom.xml files
# ---------------------------------------------------------------------------------------------------------------------

add_before_marker() {
    # $1 - file, $2 - marker name, $3 - line to insert
    if grep -q "@@PLUGIN-GENERATOR: $2@@" "$1"; then
        MARKER="$2" LINE="$3" perl -pi -e '
            if (/^(\s*)<!-- \@\@PLUGIN-GENERATOR: \Q$ENV{MARKER}\E\@\@ -->/) {
                print "$1$ENV{LINE}\n";
            }
        ' "$1"
        echo "Updated: $1"
    else
        echo "Warning: the marker @@PLUGIN-GENERATOR: $2@@ is not found in $1, add the following line manually:"
        echo "    $3"
    fi
}

add_before_marker "$PLUGINS_POM" "modules" "<module>$PLUGIN_ID</module>"
SERVER_DEPENDENCY="<dependency><groupId>com.hmdm.plugin</groupId><artifactId>$PLUGIN_ID</artifactId><version>0.1.0</version><scope>runtime</scope></dependency>"
# A WAR plugin is deployed separately, so its dependency is not active
if [ "$PLUGIN_PACKAGING" = war ]; then
    SERVER_DEPENDENCY="<!-- $SERVER_DEPENDENCY -->"
fi
add_before_marker "$SERVER_POM" "dependencies" "$SERVER_DEPENDENCY"

echo
echo "The plugin is created: $PLUGIN_DIR"
echo
echo "Next step: build the project"
echo "  cd .."
echo "  mvn install"

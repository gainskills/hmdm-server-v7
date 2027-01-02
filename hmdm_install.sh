#!/bin/bash
#
# Headwind MDM installer script
# Tested on Ubuntu Linux 24.04
#
REPOSITORY_BASE=https://h-mdm.com/files
CLIENT_VERSION=6.37
DEFAULT_SQL_HOST=localhost
DEFAULT_SQL_PORT=5432
DEFAULT_SQL_BASE=hmdm
DEFAULT_SQL_USER=hmdm
DEFAULT_SQL_PASS=
detect_tomcat() {
    local dirs=()
    shopt -s nullglob
    dirs=(/var/lib/tomcat11*)
    shopt -u nullglob
    if (( ${#dirs[@]} > 0 )); then
        TOMCAT_HOME=$(printf '%s\n' "${dirs[@]}" | sort -V | tail -n1)
        TOMCAT_SERVICE=$(basename "$TOMCAT_HOME")
        DEFAULT_LOCATION="$TOMCAT_HOME/work"
        if [[ -d "$TOMCAT_HOME/webapps" ]]; then
            TOMCAT_USER=$(ls -ld "$TOMCAT_HOME/webapps" | awk '{print $3}')
        fi
    else
        TOMCAT_HOME=""
        TOMCAT_SERVICE=""
        DEFAULT_LOCATION=""
        TOMCAT_USER=""
    fi
}

TOMCAT_ENGINE="Catalina"
TOMCAT_HOST="localhost"
detect_tomcat
DEFAULT_SCRIPT_LOCATION="/opt/hmdm"
DEFAULT_PROTOCOL=https
DEFAULT_BASE_DOMAIN=
DEFAULT_BASE_PATH="ROOT"
DEFAULT_PORT=""

ADMIN_EMAIL=
SMTP_HOST=
SMTP_PORT=
SMTP_SSL=0
SMTP_STARTTLS=0
SMTP_USERNAME=
SMTP_PASSWORD=
SMTP_FROM=

install_soft() {
    local package=$1
    read -e -p "Install missing $package automatically? (Y/n)? " -n 1 -r
    echo
    if [[ ! "$REPLY" =~ ^[Yy]$ ]]; then
        echo "Install $package before continuing. See the deployment instructions in README.md."
        exit 1
    fi
    apt update || exit 1
    if [[ "$package" == tomcat11 ]] && ! apt-cache show tomcat11 >/dev/null 2>&1; then
        echo "No tomcat11 package is available. Install a current Apache Tomcat 11 release and configure its systemd service. See the deployment instructions in README.md." >&2
        exit 1
    fi
    apt install -y "$package" || exit 1
    detect_tomcat
}

# Check if we are root
CURRENTUSER=$(whoami)
if [[ "$EUID" -ne 0 ]]; then
    echo "It is recommended to run the installer script as root."
    read -p "Proceed as $CURRENTUSER (Y/n)? " -n 1 -r
    echo
    if [[ ! "$REPLY" =~ ^[Yy]$ ]]; then
        exit 1
    fi
fi

# Check if there's an install folder
if [ ! -d "./install" ]; then
    echo "Cannot find installation directory (install)"
    echo "Please cd to the installation directory before running script!"
    exit 1
fi

# Check PostgreSQL installation
if ! which psql > /dev/null; then
    echo "PostgreSQL is not installed!"
    install_soft postgresql
    if ! which psql > /dev/null; then
        echo "PostgreSQL installation did not provide psql; aborting."
        exit 1
    fi
fi

if [[ -z "$TOMCAT_HOME" ]] && ! getent passwd tomcat >/dev/null; then
    install_soft tomcat11
fi

# Check if tomcat user exists
if [[ -z "$TOMCAT_USER" ]] || ! getent passwd "$TOMCAT_USER" > /dev/null; then
    # Try tomcat
    TOMCAT_USER="tomcat"
    if ! getent passwd "$TOMCAT_USER" >/dev/null; then
        echo "Tomcat is not installed! User tomcat not found."
        echo "If you're running Tomcat as different user,"
        echo "please edit this script and update the TOMCAT_USER variable."
        exit 1
    fi
fi

# Search for the WAR
SERVER_WAR=./server/target/launcher.war
if [[ ! -f "$SERVER_WAR" ]]; then
    shopt -s nullglob
    war_candidates=(hmdm*.war)
    shopt -u nullglob
    if (( ${#war_candidates[@]} > 0 )); then
        SERVER_WAR=$(printf '%s\n' "${war_candidates[@]}" | sort -V | tail -n 1)
    else
        SERVER_WAR=""
    fi
fi
if [[ -z "$SERVER_WAR" || ! -f "$SERVER_WAR" ]]; then
    echo "FAILED to find the WAR file of Headwind MDM!"
    echo "Did you compile the project?"
    exit 1
fi

# Check the Tomcat base folder
if [ ! -d "$TOMCAT_HOME" ]; then
    read -e -p "Enter the Tomcat base directory: " TOMCAT_HOME
    if [ ! -d "$TOMCAT_HOME" ]; then
        echo "The directory $TOMCAT_HOME does not exist."
        echo "Headwind MDM installer requires this directory to install the WAR file!"
        exit 1
    fi
    TOMCAT_SERVICE=$(basename "$TOMCAT_HOME")
    DEFAULT_LOCATION="$TOMCAT_HOME/work"
    if [[ -d "$TOMCAT_HOME/webapps" ]]; then
        TOMCAT_USER=$(ls -ld "$TOMCAT_HOME/webapps" | awk '{print $3}')
    fi
fi

# Check the runtime before offering to erase the database.
source ./install/check-tomcat.sh && check_tomcat || exit 1

if [ -d "./target/shared-libs" ]; then
    LIB_DIR=./target/shared-libs
else
    LIB_DIR=./lib
fi
bash ./install/check-shared-libs.sh "$LIB_DIR" "$TOMCAT_HOME/lib" || exit 1

# Validate broker settings before offering to erase the database.
tomcat_can_read() {
    [[ -f "$1" ]] || return 1
    if (( EUID == 0 )); then
        runuser -u "$TOMCAT_USER" -- test -r "$1"
    else
        [[ -r "$1" ]]
    fi
}

# Preserve an unset server URI so the domain default can be applied later.
for setting in MQTT_EXTERNAL MQTT_SERVER_URI MQTT_DEVICE_URI MQTT_BIND_HOST MQTT_CA_PATH SSL_PEM_KEY_PATH SSL_PEM_CERT_PATH SSL_PEM_CONFIG_PATH; do
    [[ -n ${!setting+x} ]] || continue
    value=${!setting}
    value=${value#"${value%%[![:space:]]*}"}
    printf -v "$setting" '%s' "${value%"${value##*[![:space:]]}"}"
done
MQTT_EXTERNAL=$(printf '%s' "${MQTT_EXTERNAL:-0}" | tr '[:upper:]' '[:lower:]')
case "$MQTT_EXTERNAL" in
    0|1|true|false) ;;
    *) echo "Invalid MQTT_EXTERNAL. Use 0, 1, true or false." >&2; exit 1 ;;
esac
tls_port=
if [[ -n "$MQTT_SERVER_URI" || -n "$MQTT_DEVICE_URI" ]]; then
    if ! command -v python3 >/dev/null; then
        echo "Install python3 to validate MQTT_SERVER_URI or MQTT_DEVICE_URI overrides." >&2
        exit 1
    fi
    tls_port=$(MQTT_SERVER_URI="$MQTT_SERVER_URI" MQTT_DEVICE_URI="$MQTT_DEVICE_URI" python3 -I ./install/check-mqtt-uri.py) || exit 1
fi
if [[ "$MQTT_ADMIN_PASSWORD" == '${mqtt.admin.password}' ||
      ( -n "$MQTT_ADMIN_PASSWORD" && ! "$MQTT_ADMIN_PASSWORD" =~ [^[:space:]] ) ]]; then
    echo "Invalid MQTT_ADMIN_PASSWORD." >&2
    exit 1
fi
if [[ "$MQTT_EXTERNAL" == 1 || "$MQTT_EXTERNAL" == true ]]; then
    if [[ -z "$MQTT_ADMIN_PASSWORD" ]]; then
        echo "Set MQTT_ADMIN_PASSWORD to the external broker admin password." >&2
        exit 1
    fi
elif [[ -n "$tls_port" ]]; then
    if ! tomcat_can_read "$SSL_PEM_KEY_PATH" || ! tomcat_can_read "$SSL_PEM_CERT_PATH"; then
        echo "Set SSL_PEM_KEY_PATH and SSL_PEM_CERT_PATH to files readable by $TOMCAT_USER for the embedded TLS broker." >&2
        exit 1
    fi
    pem_config=${SSL_PEM_CONFIG_PATH:-$TOMCAT_HOME/temp/hmdm-mqtt-$tls_port.pemcfg}
    if [[ "$pem_config" -ef "$SSL_PEM_KEY_PATH" || "$pem_config" -ef "$SSL_PEM_CERT_PATH" ]]; then
        echo "SSL_PEM_CONFIG_PATH must be separate from the key and certificate." >&2
        exit 1
    fi
fi
if [[ -n "$MQTT_CA_PATH" ]] && ! tomcat_can_read "$MQTT_CA_PATH"; then
    echo "Set MQTT_CA_PATH to a CA file readable by $TOMCAT_USER." >&2
    exit 1
fi

#read -p "Are you installing an open-source version? (Y/n)? " -n 1 -r
#echo
#if [[ $REPLY =~ ^[Yy]$ ]]; then
#    CLIENT_VARIANT="os"
#else
    CLIENT_VARIANT="master"
#fi

CLIENT_APK="hmdm-$CLIENT_VERSION-$CLIENT_VARIANT.apk"

read -e -p "Please choose the installation language (en/ru) [en]: " -i "en" LANGUAGE
case "$LANGUAGE" in
    en|ru) ;;
    *) echo "Unsupported installation language: $LANGUAGE. Use 'en' or 'ru'." >&2; exit 1 ;;
esac
echo

echo "PostgreSQL database setup"
echo "========================="
echo "Make sure you've installed PostgreSQL and created the database."
echo "If you didn't create a database yet, please click Ctrl-C to break,"
echo "then execute the following commands:"
echo "-------------------------"
echo "su postgres"
echo "psql"
echo "CREATE USER hmdm WITH PASSWORD 'topsecret';"
echo "CREATE DATABASE hmdm WITH OWNER=hmdm;"
echo "\q"
echo "exit"
echo "-------------------------"

read -e -p "PostgreSQL host [$DEFAULT_SQL_HOST]: " -i "$DEFAULT_SQL_HOST" SQL_HOST
read -e -p "PostgreSQL port [$DEFAULT_SQL_PORT]: " -i "$DEFAULT_SQL_PORT" SQL_PORT
read -e -p "PostgreSQL database [$DEFAULT_SQL_BASE]: " -i "$DEFAULT_SQL_BASE" SQL_BASE
read -e -p "PostgreSQL user [$DEFAULT_SQL_USER]: " -i "$DEFAULT_SQL_USER" SQL_USER
read -rs -p "PostgreSQL password: " SQL_PASS
echo

run_psql() {
    PGPASSWORD="$SQL_PASS" psql -X -v ON_ERROR_STOP=1 -h "$SQL_HOST" -p "$SQL_PORT" -U "$SQL_USER" -d "$SQL_BASE" "$@"
}

# Check the PostgreSQL access
if ! echo "SELECT 1" | run_psql > /dev/null 2>&1; then
    echo "Failed to connect to $SQL_HOST:$SQL_PORT/$SQL_BASE as $SQL_USER!"
    echo "Please make sure you've created the database!"
    exit 1
fi

TABLE_EXISTS=$(echo "SELECT to_regclass('public.users') IS NOT NULL" | run_psql -At) || exit 1
if [[ "$TABLE_EXISTS" == t ]]; then
    echo "The database is already setup."
    echo "To re-deploy Headwind MDM, the database needs to be cleared."
    echo "Clear the database? ALL DATA WILL BE LOST!"
    read -e -p "Type \"erase\" to clear the database and continue setup: " RESPONSE
    if [[ "$RESPONSE" != erase ]]; then
        echo "Headwind MDM installation aborted"
        exit 1
    fi
fi

sed_escape_repl() {
    local value=$1
    value=${value//\\/\\\\}
    value=${value//&/\\&}
    value=${value//|/\\|}
    printf '%s' "$value"
}

sql_escape_literal() {
    printf '%s' "${1//\'/\'\'}"
}

echo
echo "File storage setup"
echo "=================="
echo "Please choose where the files uploaded to Headwind MDM will be stored"
echo "If the directory doesn't exist, it will be created"
echo "##### IT MUST BE IN THE $TOMCAT_HOME DIRECTORY! #####"
echo

read -e -p "Headwind MDM storage directory [$DEFAULT_LOCATION]: " -i "$DEFAULT_LOCATION" LOCATION
INSTALL_FLAG_FILE="$LOCATION/hmdm_install_flag"

echo
echo "Please choose the directory where supply scripts will be located."
echo
read -e -p "Headwind MDM scripts directory [$DEFAULT_SCRIPT_LOCATION]: " -i "$DEFAULT_SCRIPT_LOCATION" SCRIPT_LOCATION

echo
echo "Web application setup"
echo "====================="
echo "Headwind MDM requires access from Internet"
echo "Please assign a public domain name to this server"
echo

read -e -p "Protocol (http|https) [$DEFAULT_PROTOCOL]: " -i "$DEFAULT_PROTOCOL" PROTOCOL
while [ -z "$BASE_DOMAIN" ]; do
    read -e -p "Domain name or public IP (e.g. example.com): " -i "$DEFAULT_BASE_DOMAIN" BASE_DOMAIN || exit 1
    if [ -z "$BASE_DOMAIN" ]; then
        echo "Please enter a non-empty domain name"
    fi
done
read -e -p "Port (e.g. 8080, leave empty for default ports 80 or 443): " -i "$DEFAULT_PORT" PORT
read -e -p "Project path on server (e.g. /hmdm) or ROOT: " -i "$DEFAULT_BASE_PATH" BASE_PATH

# Nobody changes it!
# read -e -p "Tomcat virtual host [$TOMCAT_HOST]: " -i "$TOMCAT_HOST" TOMCAT_HOST

# HTTPS via LetsEncrypt
echo
echo "To enable password recovery function, Headwind MDM must be connected to SMTP."
echo "Password recovery is an optional but recommended feature."
read -e -p "Setup SMTP credentials [Y/n]?: " -i "n" REPLY

if [[ "$REPLY" =~ ^[Yy]$ ]]; then
    read -e -p "E-mail of the admin account: " ADMIN_EMAIL
    read -e -p "SMTP host (e.g. smtp.gmail.com): " SMTP_HOST
    read -e -p "SMTP port (e.g. 25, 465, or 587): " SMTP_PORT
    read -e -p "Use SSL (1 - use, 0 - not use): " -i "0" SMTP_SSL
    read -e -p "Use STARTTLS (1 - use, 0 - not use): " -i "0" SMTP_STARTTLS
    read -e -p "SMTP username (leave empty if no auth required): " SMTP_USERNAME
    read -rs -p "SMTP password (leave empty if no auth required): " SMTP_PASSWORD
    echo
    read -e -p "Sender e-mail address: " SMTP_FROM
fi

if [[ -z "$BASE_PATH" || "$BASE_PATH" == "ROOT" || "$BASE_PATH" == "/" ]]; then
    TOMCAT_DEPLOY_PATH="ROOT"
    BASE_PATH=""
else
    BASE_PATH="${BASE_PATH%/}"
    [[ "$BASE_PATH" == /* ]] || BASE_PATH="/$BASE_PATH"
    TOMCAT_DEPLOY_PATH="${BASE_PATH#/}"
    TOMCAT_DEPLOY_PATH="${TOMCAT_DEPLOY_PATH//\//#}"
fi

case "$TOMCAT_DEPLOY_PATH" in
    ""|.|..) echo "Invalid project path" >&2; exit 1 ;;
esac

if [[ ! -z "$PORT" ]]; then
    BASE_HOST="$BASE_DOMAIN:$PORT"
else
    BASE_HOST="$BASE_DOMAIN"
fi

echo
echo "Ready to install!"
echo "Location on server: $LOCATION"
echo "URL: $PROTOCOL://$BASE_HOST$BASE_PATH"
read -p "Is this information correct [Y/n]? " -n 1 -r
echo

if [[ ! "$REPLY" =~ ^[Yy]$ ]]; then
    exit 1
fi

# Create directories and supply files only after confirmation
if [ ! -d "$LOCATION" ]; then
    mkdir -p "$LOCATION" || exit 1
    chown "$TOMCAT_USER:$TOMCAT_USER" "$LOCATION" || exit 1
fi
for sub in files plugins logs; do
    if [ ! -d "$LOCATION/$sub" ]; then
        mkdir -p "$LOCATION/$sub" || exit 1
        chown "$TOMCAT_USER:$TOMCAT_USER" "$LOCATION/$sub" || exit 1
    fi
done

# XML values need XML escaping before sed replacement escaping.
xml_escape_attr() {
    local val=$1 out="" ch i
    for (( i = 0; i < ${#val}; i++ )); do
        ch=${val:i:1}
        case "$ch" in
            '&') out+='&amp;' ;;
            '<') out+='&lt;' ;;
            '>') out+='&gt;' ;;
            '"') out+='&quot;' ;;
            *) out+="$ch" ;;
        esac
    done
    printf '%s' "$out"
}

# Logger configuration
sed "s|_BASE_DIRECTORY_|$(sed_escape_repl "$(xml_escape_attr "$LOCATION")")|g" ./install/logback_template.xml > "$LOCATION/logback-hmdm.xml" || exit 1
chown "$TOMCAT_USER:$TOMCAT_USER" "$LOCATION/logback-hmdm.xml" || exit 1

cp -r ./install/emails "$LOCATION" || exit 1
chown -R "$TOMCAT_USER:$TOMCAT_USER" "$LOCATION/emails" || exit 1

if [ ! -d "$SCRIPT_LOCATION" ]; then
    mkdir -p "$SCRIPT_LOCATION" || exit 1
fi
cp ./cpu_monitor.sh "$SCRIPT_LOCATION" || exit 1
bash ./install/install-updater.sh "$SCRIPT_LOCATION" "$TOMCAT_HOME" "$TOMCAT_SERVICE" "$LOCATION/files" "$TOMCAT_DEPLOY_PATH.war" "$INSTALL_FLAG_FILE" || exit 1

# Prepare the XML config
if [ ! -f ./install/context_template.xml ]; then
    echo "ERROR: Missing ./install/context_template.xml!"
    echo "The package seems to be corrupted!"
    exit 1
fi

# Prepare MQTT settings before undeploying the running application.
MQTT_SERVER_URI=${MQTT_SERVER_URI-$BASE_DOMAIN:31000}
if [[ -z "$MQTT_ADMIN_PASSWORD" ]]; then
    MQTT_ADMIN_PASSWORD=$(openssl rand -hex 24) || exit 1
fi

# Render all context_template.xml placeholders in a single left-to-right pass
# without exposing credentials in process arguments, without re-scanning
# substituted values, and without Bash 5.2+ patsub_replacement pitfalls.
render_context_template() {
    local line prefix rest key value escaped matched earliest_pos earliest_key token before
    local BASE_DIRECTORY="$LOCATION"
    local INSTALL_FLAG="$INSTALL_FLAG_FILE"
    local TWOFACTOR_ENCRYPTION_KEY="${TWOFACTOR_ENCRYPTION_KEY:-}"
    local keys=(
        SQL_HOST SQL_PORT SQL_BASE SQL_USER SQL_PASS
        BASE_DIRECTORY PROTOCOL BASE_HOST BASE_DOMAIN BASE_PATH INSTALL_FLAG
        SMTP_HOST SMTP_PORT SMTP_SSL SMTP_STARTTLS SMTP_USERNAME SMTP_PASSWORD SMTP_FROM
        MQTT_SERVER_URI MQTT_DEVICE_URI MQTT_ADMIN_PASSWORD MQTT_EXTERNAL MQTT_BIND_HOST MQTT_CA_PATH
        SSL_PEM_KEY_PATH SSL_PEM_CERT_PATH SSL_PEM_CONFIG_PATH
        TWOFACTOR_ENCRYPTION_KEY
    )
    while IFS= read -r line || [[ -n "$line" ]]; do
        prefix=""
        rest="$line"
        while [[ "$rest" == *_*_* ]]; do
            matched=0
            earliest_pos=${#rest}
            earliest_key=""
            for key in "${keys[@]}"; do
                token="_${key}_"
                if [[ "$rest" == *"$token"* ]]; then
                    before=${rest%%"$token"*}
                    if (( ${#before} < earliest_pos )); then
                        earliest_pos=${#before}
                        earliest_key=$key
                        matched=1
                    fi
                fi
            done
            if (( ! matched )); then
                break
            fi
            token="_${earliest_key}_"
            prefix+=${rest%%"$token"*}
            value=${!earliest_key}
            escaped=$(xml_escape_attr "$value")
            prefix+=$escaped
            rest=${rest#*"$token"}
        done
        printf '%s%s\n' "$prefix" "$rest" || return 1
    done
}

TOMCAT_CONFIG_PATH=$TOMCAT_HOME/conf/$TOMCAT_ENGINE/$TOMCAT_HOST
if [ ! -d "$TOMCAT_CONFIG_PATH" ]; then
    mkdir -p "$TOMCAT_CONFIG_PATH" || exit 1
    chown root:"$TOMCAT_USER" "$TOMCAT_CONFIG_PATH" || exit 1
    chmod 750 "$TOMCAT_CONFIG_PATH" || exit 1
fi
context_file="$TOMCAT_CONFIG_PATH/$TOMCAT_DEPLOY_PATH.xml"

# Stage files privately before touching the running deployment or database.
stage=$(mktemp -d "$TOMCAT_CONFIG_PATH/.install.XXXXXXXX") || exit 1
trap 'rm -rf -- "$stage"' EXIT
tmp_sql="$stage/init.sql"
tmp_war="$stage/launcher.war"
tmp_context="$stage/context.xml"
LOCATION="$LOCATION" CLIENT_VERSION="$CLIENT_VERSION" CLIENT_APK="$CLIENT_APK" ADMIN_EMAIL="$ADMIN_EMAIL" \
    bash ./install/render-sql.sh < "./install/sql/hmdm_init.$LANGUAGE.sql" > "$tmp_sql" || exit 1
cp -- "$SERVER_WAR" "$tmp_war" || exit 1
chmod 644 "$tmp_war" || exit 1
python3 -I ./install/check-war.py "$tmp_war" || exit 1
render_context_template < ./install/context_template.xml > "$tmp_context" || exit 1
chown root:"$TOMCAT_USER" "$tmp_context" || exit 1
chmod 640 "$tmp_context" || exit 1
cp -p "$tmp_context" "$tmp_context~" || exit 1

# Keep auto-deploy from starting Liquibase while replacing the old deployment.
service "$TOMCAT_SERVICE" stop || exit 1
cp "$LIB_DIR"/*.jar "$TOMCAT_HOME/lib/" || exit 1
rm -rf -- "$TOMCAT_HOME/webapps/$TOMCAT_DEPLOY_PATH" || exit 1
mv -fT "$tmp_context~" "$context_file~" || exit 1
mv -fT "$tmp_context" "$context_file" || exit 1
echo "Tomcat config file created: $context_file"

echo "Deploying $SERVER_WAR to Tomcat: $TOMCAT_HOME/webapps/$TOMCAT_DEPLOY_PATH.war"
rm -f -- "$INSTALL_FLAG_FILE" || exit 1
mv -fT "$tmp_war" "$TOMCAT_HOME/webapps/$TOMCAT_DEPLOY_PATH.war" || exit 1
if [[ "$TABLE_EXISTS" == t ]]; then
    if ! echo "DROP TABLE IF EXISTS alerts, applicationcategories, applicationfilestocopytemp, applications, applicationversions, applicationversionstemp, configurationapplicationparameters, configurationapplications, configurationapplicationsettings, configurationfiles, configurationfirststartapps, configurations, customers, databasechangelog, databasechangeloglock, deviceapplicationsettings, devicegroups, devices, devicestatuses, groups, icons, licenses, pendingpushes, pendingsignup, permissions, plugin_apuppet_data, plugin_apuppet_settings, plugin_audit_log, plugin_deviceinfo_deviceparams, plugin_deviceinfo_deviceparams_device, plugin_deviceinfo_deviceparams_gps, plugin_deviceinfo_deviceparams_mobile, plugin_deviceinfo_deviceparams_mobile2, plugin_deviceinfo_deviceparams_wifi, plugin_deviceinfo_settings, plugin_devicelocations_history, plugin_devicelocations_latest, plugin_devicelocations_settings, plugin_devicelog_log, plugin_devicelog_setting_rule_devices, plugin_devicelog_settings, plugin_devicelog_settings_rules, plugin_devicereset_status, plugin_knox_rules, plugin_messaging_messages, plugin_openvpn_defaults, plugin_photo_photo, plugin_photo_photo_places, plugin_photo_places, plugin_photo_settings, plugin_push_messages, plugin_push_schedule, plugin_push_settings, plugin_urlfilter_lists, plugins, pluginsdisabled, pushmessages, sessions, settings, trialkey, usagestats, uploadedfiles, userconfigurationaccess, userdevicegroupsaccess, userhints, userhinttypes, userrolepermissions, userroles, userrolesettings, wizardconfigurations, users CASCADE" | run_psql >/dev/null 2>&1; then
        echo "ERROR: failed to clear the database!" >&2
        exit 1
    fi
    echo "Database has been cleared."
fi
service "$TOMCAT_SERVICE" start || exit 1

# Waiting until the end of deployment
SUCCESSFUL_DEPLOY=0
for i in {1..120}; do
    if [ -f "$INSTALL_FLAG_FILE" ]; then
        if [[ $(< "$INSTALL_FLAG_FILE") == "OK" ]]; then
            SUCCESSFUL_DEPLOY=1
        else
            SUCCESSFUL_DEPLOY=0
        fi
        break
    fi
    echo -n "."
    sleep 1
done
echo
rm -f -- "$INSTALL_FLAG_FILE" || exit 1
if [ $SUCCESSFUL_DEPLOY -ne 1 ]; then
    echo "ERROR: failed to deploy WAR file!"
    echo "Please check $TOMCAT_HOME/logs/catalina.out for details."
    exit 1
fi
echo "Deployment successful, initializing the database..."

# Liquibase has created the schema. Apply all seed statements together.
if ! run_psql --single-transaction -f "$tmp_sql" > /dev/null 2>&1; then
    echo "ERROR: failed to execute SQL script!"
    exit 1
fi


# Restarting Tomcat to initialize plugins properly
echo "Reloading the database..."
service "$TOMCAT_SERVICE" restart || exit 1
SUCCESSFUL_DEPLOY=0
for i in {1..120}; do
    if [ -f "$INSTALL_FLAG_FILE" ]; then
        if [[ $(< "$INSTALL_FLAG_FILE") == "OK" ]]; then
            SUCCESSFUL_DEPLOY=1
        else
            SUCCESSFUL_DEPLOY=0
        fi
        break
    fi
    echo -n "."
    sleep 1
done
echo
rm -f -- "$INSTALL_FLAG_FILE" || exit 1
if [ $SUCCESSFUL_DEPLOY -ne 1 ]; then
    echo "ERROR: failed to start Headwind MDM!"
    echo "Please check $TOMCAT_HOME/logs/catalina.out for details."
    exit 1
fi

echo
echo "======================================"
echo "Minimal installation of Headwind MDM has been done!"
echo "At this step, you can open in your web browser:"
echo "http://$BASE_DOMAIN:8080$BASE_PATH"
echo "Login: admin:admin"
echo "======================================"
echo

append_crontab_line() {
    local entry=$1 tmp_cron
    tmp_cron=$(mktemp) || return 1
    trap 'rm -f "$tmp_cron"' RETURN
    (crontab -l 2>/dev/null || true) > "$tmp_cron"
    printf '%s\n' "$entry" >> "$tmp_cron"
    crontab "$tmp_cron"
}

# HTTPS via LetsEncrypt
read -e -p "Setup HTTPS via LetsEncrypt [Y/n]?: " -i "Y" REPLY

if [[ "$REPLY" =~ ^[Yy]$ ]]; then
    if ! which certbot > /dev/null; then
        apt update
        apt install -y certbot
    fi
    if [[ ! "$BASE_DOMAIN" =~ ^[a-zA-Z0-9]([a-zA-Z0-9.-]*[a-zA-Z0-9])?$ || "$BASE_DOMAIN" == *..* ]]; then
        echo "Invalid HTTPS domain" >&2
        exit 1
    fi
    # Keep the installed renewal script until the new one succeeds.
    install_renewal_script() {
        set -eu
        umask 077
        renewal=$(mktemp "$SCRIPT_LOCATION/.renew.XXXXXXXX")
        trap 'rm -f "$renewal"' EXIT
        redirect=0
        if grep -qx 'HTTP_REDIRECT=1' "$SCRIPT_LOCATION/letsencrypt-ssl.sh" 2>/dev/null; then
            redirect=1
        fi
        while IFS= read -r line || [[ -n "$line" ]]; do
            case "$line" in
                DOMAIN=*) printf 'DOMAIN=%q\n' "$BASE_DOMAIN" ;;
                TOMCAT_HOME=*) printf 'TOMCAT_HOME=%q\n' "$TOMCAT_HOME" ;;
                HTTP_REDIRECT=*) printf 'HTTP_REDIRECT=%s\n' "$redirect" ;;
                *) printf '%s\n' "$line" ;;
            esac
        done < ./letsencrypt-ssl.sh > "$renewal"
        chown root:root "$renewal"
        chmod 700 "$renewal"
        # Capture only the XML lookup result on fd 3. Keep Certbot output visible.
        "$renewal" --report-connector 3>&1 >&2
        mv -fT "$renewal" "$SCRIPT_LOCATION/letsencrypt-ssl.sh"
    }
    connector_found=$(install_renewal_script)
    if (( $? != 0 )) || [[ "$connector_found" != 0 && "$connector_found" != 1 ]]; then
        echo "HTTPS certificate setup failed." >&2
        exit 1
    fi

    server_xml=$(realpath -e "$TOMCAT_HOME/conf/server.xml") || exit 1
    if [[ "$connector_found" == 0 ]]; then
        echo
        echo "======================================"
        echo "The installer can try to update Tomcat config automatically."
        echo "Use this feature with care, ONLY IF YOU DIDN'T TOUCH server.xml"
        echo "If Tomcat won't work after update, please revert the config back:"
        echo "cp $TOMCAT_HOME/conf/server.xml~ $TOMCAT_HOME/conf/server.xml"
        echo "======================================"
        echo
        read -e -p "Update Tomcat config automatically [Y/n]?: " -i "Y" REPLY
        if [[ "$REPLY" =~ ^[Yy]$ ]]; then
            (
                set -eu
                umask 077
                connector=$'<!--\n    <Connector port="8443"'
                original=$(cat "$server_xml")
                if [[ "$original" != *"$connector"* ]]; then
                    echo "No commented 8443 connector found. Configure HTTPS manually." >&2
                    exit 1
                fi
                tmp_xml=$(mktemp "$server_xml.XXXXXXXX")
                trap 'rm -f "$tmp_xml" "$tmp_xml~"' EXIT
                {
                    printf '%s' "${original%%"$connector"*}"
                    cat <<CONNECTOR
<Connector port="8443" protocol="org.apache.coyote.http11.Http11NioProtocol" maxThreads="150" SSLEnabled="true" maxParameterCount="1000" compression="on" compressibleMimeType="text/html,text/xml,text/plain,text/css,text/javascript,application/javascript,application/json,image/svg+xml">
        <UpgradeProtocol className="org.apache.coyote.http2.Http2Protocol" />
        <SSLHostConfig>
            <Certificate certificateKeyFile="$(xml_escape_attr "$TOMCAT_HOME/ssl/$BASE_DOMAIN.key.pem")" certificateFile="$(xml_escape_attr "$TOMCAT_HOME/ssl/$BASE_DOMAIN.fullchain.pem")" />
        </SSLHostConfig>
    </Connector>

CONNECTOR
                    printf '%s%s\n' "$connector" "${original#*"$connector"}"
                } > "$tmp_xml"
                cp "$server_xml" "$tmp_xml~"
                chown root:"$TOMCAT_USER" "$tmp_xml" "$tmp_xml~"
                chmod 640 "$tmp_xml" "$tmp_xml~"
                mv -fT "$tmp_xml~" "$server_xml~"
                mv -fT "$tmp_xml" "$server_xml"
            )
            if (( $? != 0 )); then exit 1; fi
            service "$TOMCAT_SERVICE" restart || exit 1
        fi

        echo
        echo "======================================"
        echo "Secure installation of Headwind MDM has been done!"
        echo "At this step, you can open in your web browser:"
        echo "https://$BASE_DOMAIN:8443$BASE_PATH"
        echo "======================================"
        echo
    fi

    CERTBOT_RENEWAL=$(crontab -l 2>/dev/null | grep letsencrypt-ssl.sh || true)
    if [ -z "$CERTBOT_RENEWAL" ]; then
        read -e -p "Setup regular HTTPS certificate renewal [Y/n]?: " -i "Y" REPLY
        if [[ "$REPLY" =~ ^[Yy]$ ]]; then
            append_crontab_line "0 5 * * 1 $SCRIPT_LOCATION/letsencrypt-ssl.sh"
        fi
    fi
fi

# Redirect the ports
IPTABLES_HTTPS_SET=$(/sbin/iptables -t nat --list | grep 8443 || true)
if [ -z "$IPTABLES_HTTPS_SET" ]; then
    read -e -p "Use iptables to redirect port 443 to 8443 [Y/n]?: " -i "Y" REPLY
    if [[ "$REPLY" =~ ^[Yy]$ ]]; then
        cp iptables-tomcat.sh "$SCRIPT_LOCATION/iptables-tomcat.sh"
        chmod +x "$SCRIPT_LOCATION/iptables-tomcat.sh"
        "$SCRIPT_LOCATION/iptables-tomcat.sh"

        IPTABLES_RENEWAL=$(crontab -l 2>/dev/null | grep iptables-tomcat.sh || true)
        if [ -z "$IPTABLES_RENEWAL" ]; then
            append_crontab_line "@reboot $SCRIPT_LOCATION/iptables-tomcat.sh"
        fi
    fi
fi

# Download required files
read -e -p "Move required APKs from h-mdm.com to your server [Y/n]?: " -i "Y" REPLY
if [[ "$REPLY" =~ ^[Yy]$ ]]; then
    FILES=$(echo "SELECT url FROM applicationversions WHERE url IS NOT NULL" | run_psql -At) || exit 1
    CURRENT_DIR=$(pwd)
    cd "$LOCATION/files" || exit 1
    DOWNLOAD_FAILED=0
    for FILE in $FILES; do
        echo "Downloading $FILE..."
        if ! wget "$FILE"; then
            echo "WARNING: failed to download $FILE" >&2
            DOWNLOAD_FAILED=1
        fi
    done
    shopt -s nullglob
    downloaded_files=(./*)
    shopt -u nullglob
    if (( ${#downloaded_files[@]} > 0 )); then
        chown "$TOMCAT_USER:$TOMCAT_USER" "${downloaded_files[@]}"
    fi
    if (( DOWNLOAD_FAILED == 0 )); then
        ESC_URL=$(sql_escape_literal "$PROTOCOL://$BASE_HOST$BASE_PATH")
        echo "UPDATE applicationversions SET url=REPLACE(url, 'https://h-mdm.com', '$ESC_URL') WHERE url IS NOT NULL" | run_psql >/dev/null 2>&1 || exit 1
    else
        echo "WARNING: skipping applicationversions URL rewrite because one or more APK downloads failed." >&2
    fi
    cd "$CURRENT_DIR" || exit 1
fi

echo
echo "======================================"
echo "Headwind MDM installation is completed!"
echo "To access your web panel, open in the web browser:"
echo "$PROTOCOL://$BASE_HOST$BASE_PATH"
echo "Login: admin:admin"
echo "======================================"
echo




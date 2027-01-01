#!/bin/bash
set -eu

root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
mkdir -p install lib tomcat/lib server/target
touch lib/example-1.jar server/target/launcher.war
cp "$root"/install/{check-shared-libs.sh,check-mqtt-uri.py,check-tomcat.sh} install/
unset MQTT_SERVER_URI MQTT_DEVICE_URI MQTT_EXTERNAL SSL_PEM_CONFIG_PATH

# Isolate package selection from the host's apt repositories and services.
awk '/^install_soft\(\)/ { copy=1 } copy {print} copy && /^}/ {exit}' "$root/hmdm_install.sh" > packages.sh
(
    source packages.sh
    apt() { echo "$*" >> calls; }
    apt-cache() { [[ $2 == tomcat11 && $tomcat11_available == yes ]]; }
    detect_tomcat() { :; }
    : > calls
    tomcat11_available=yes
    install_soft tomcat11 <<< y
    grep -Fxq 'install -y tomcat11' calls || exit 1
    : > calls
    tomcat11_available=no
    if (install_soft tomcat11 <<< y) > output 2>&1; then exit 1; fi
    grep -Fq 'No tomcat11 package is available' output || exit 1
    if grep -q '^install ' calls; then exit 1; fi
    : > calls
    install_soft postgresql <<< y
    grep -Fxq 'install -y postgresql' calls || exit 1
) || { echo 'Unexpected automatic package selection' >&2; exit 1; }

# Exercise the real preflight without host probes, prompts or database access.
awk '
    /^# Search for the WAR/ { start=1 }
    start && /^read / { exit }
    start { print }
' "$root/hmdm_install.sh" > preflight.sh
export TOMCAT_HOME="$tmp/tomcat" TOMCAT_USER=tomcat TOMCAT_SERVICE=tomcat11 MQTT_ADMIN_PASSWORD=
export SSL_PEM_KEY_PATH="$tmp/missing.key" SSL_PEM_CERT_PATH="$tmp/missing.crt"

expect_failure() {
    if output=$("$BASH" preflight.sh 2>&1); then
        echo "Preflight accepted invalid settings for $1" >&2
        exit 1
    fi
    [[ "$output" == *"$1"* ]] || { echo "Unexpected failure: $output" >&2; exit 1; }
}

mkdir tools
touch tomcat/lib/catalina.jar
ln -s "$BASH" tools/bash
ln -s "$(command -v tr)" tools/tr
cat > tools/systemctl <<'STUB'
#!/bin/bash
[[ "$*" == 'show --property=MainPID --value tomcat11' ]] || exit 1
echo "${TEST_TOMCAT_PID-123}"
STUB
cat > tools/readlink <<'STUB'
#!/bin/bash
[[ "$*" == '-f /proc/123/exe' ]] || exit 1
echo "${0%/*}/java"
STUB
cat > tools/java <<'STUB'
#!/bin/bash
case "$*" in
    '-version') printf 'openjdk version "%s.0.1"\n' "${TEST_JAVA_MAJOR-25}" >&2 ;;
    "-cp ${TOMCAT_HOME}/lib/catalina.jar org.apache.catalina.util.ServerInfo")
        printf 'Server version: Apache Tomcat/%s.0.1\n' "${TEST_TOMCAT_MAJOR-11}" ;;
    *) exit 1 ;;
esac
STUB
cat > tools/runuser <<'STUB'
#!/bin/bash
[[ "$1 $2 $3" == "-u $TOMCAT_USER --" ]] || exit 1
shift 3
"$@"
STUB
chmod +x tools/{systemctl,readlink,java,runuser}
export PATH="$tmp/tools:$PATH"
TEST_TOMCAT_PID=0 expect_failure 'Start tomcat11 with Java 25'
TEST_JAVA_MAJOR=21 expect_failure 'Start tomcat11 with Java 25'
TEST_TOMCAT_MAJOR=10 expect_failure 'requires Apache Tomcat 11'
PATH="$tmp/tools" "$BASH" preflight.sh
PATH="$tmp/tools" MQTT_DEVICE_URI=tcp://host expect_failure "Install python3"
MQTT_SERVER_URI='tcp://[fe80::1% ]' expect_failure MQTT_SERVER_URI
MQTT_DEVICE_URI='ssl://[fe80::1%eth0]' "$BASH" preflight.sh
MQTT_EXTERNAL=TRUE expect_failure MQTT_ADMIN_PASSWORD
MQTT_EXTERNAL=0 MQTT_SERVER_URI=ssl://localhost:8883 expect_failure SSL_PEM_KEY_PATH
MQTT_EXTERNAL=1 MQTT_ADMIN_PASSWORD=test MQTT_SERVER_URI=ssl://localhost:8883 "$BASH" preflight.sh
MQTT_EXTERNAL=0 MQTT_SERVER_URI= "$BASH" preflight.sh
MQTT_SERVER_URI=' ssl://host:8883 ' expect_failure SSL_PEM_KEY_PATH
MQTT_EXTERNAL=' true ' MQTT_ADMIN_PASSWORD='   ' expect_failure MQTT_ADMIN_PASSWORD
MQTT_ADMIN_PASSWORD='${mqtt.admin.password}' expect_failure MQTT_ADMIN_PASSWORD
MQTT_DEVICE_URI=bad expect_failure MQTT_DEVICE_URI
for uri in tcp://host:70000 tcp://host:0 tcp://host: ssl://user:pass@host tcp://host/path tcp://bad_host tcp://[:::]; do
    MQTT_SERVER_URI="$uri" expect_failure MQTT_SERVER_URI
done
MQTT_SERVER_URI=localhost:31000 MQTT_DEVICE_URI='mqtts://[::1]' "$BASH" preflight.sh
touch "$tmp/key" "$tmp/cert"
ln "$tmp/key" "$tmp/alias"
export SSL_PEM_KEY_PATH="$tmp/key" SSL_PEM_CERT_PATH="$tmp/cert"
# Isolate the file identity check from root-only user switching on CI.
if (( EUID == 0 )); then export TOMCAT_USER=root; fi
MQTT_SERVER_URI=mqtts://localhost SSL_PEM_CONFIG_PATH="$tmp/alias" expect_failure SSL_PEM_CONFIG_PATH
MQTT_SERVER_URI=mqtts://localhost SSL_PEM_CONFIG_PATH="$tmp/cert" expect_failure SSL_PEM_CONFIG_PATH
MQTT_CA_PATH="$tmp/missing-ca.crt" expect_failure MQTT_CA_PATH
touch "$tmp/ca.crt"
MQTT_CA_PATH="$tmp/ca.crt" "$BASH" preflight.sh

# Exercise render_context_template with XML special characters, backslashes, and placeholder-like values
# (specifically catching Bash 5.2+ patsub_replacement '&' bugs and multi-pass re-substitution).
awk '
    /^xml_escape_attr\(\)|^render_context_template\(\)/ { start=1 }
    start { print }
    start && /^\}$/ { start=0 }
' "$root/hmdm_install.sh" > render.sh
cp "$root/install/context_template.xml" context.xml
"$BASH" -c '
set -eu
source ./render.sh
SQL_HOST="db.local" SQL_PORT="5432" SQL_BASE="hmdm" SQL_USER="u"
SQL_PASS="a&b<c>d\"e\\f_SQL_HOST_"
LOCATION="/var/lib/tomcat10/work" PROTOCOL="https" BASE_HOST="mdm.example"
BASE_DOMAIN="mdm.example" BASE_PATH="" INSTALL_FLAG_FILE="/var/lib/tomcat10/work/flag"
SMTP_HOST="" SMTP_PORT="" SMTP_SSL="0" SMTP_STARTTLS="0" SMTP_USERNAME="" SMTP_PASSWORD="p&q<r>" SMTP_FROM=""
MQTT_SERVER_URI="mdm.example:31000" MQTT_DEVICE_URI="" MQTT_ADMIN_PASSWORD="x&y\"z"
MQTT_EXTERNAL="0" MQTT_BIND_HOST="" MQTT_CA_PATH=""
SSL_PEM_KEY_PATH="" SSL_PEM_CERT_PATH="" SSL_PEM_CONFIG_PATH=""
out=$(printf "%s\n%s\n%s\n" \
    "url=\"jdbc:postgresql://_SQL_HOST_:_SQL_PORT_/_SQL_BASE_\"" \
    "pass=\"_SQL_PASS_\"" \
    "smtp=\"_SMTP_PASSWORD_\" mqtt=\"_MQTT_ADMIN_PASSWORD_\"" | render_context_template)
expected=$(printf "%s\n%s\n%s" \
    "url=\"jdbc:postgresql://db.local:5432/hmdm\"" \
    "pass=\"a&amp;b&lt;c&gt;d&quot;e\\f_SQL_HOST_\"" \
    "smtp=\"p&amp;q&lt;r&gt;\" mqtt=\"x&amp;y&quot;z\"")
[[ "$out" == "$expected" ]] || { echo "Template render mismatch:" >&2; printf "GOT:\n%s\nEXP:\n%s\n" "$out" "$expected" >&2; exit 1; }

# Render the shipped MFA parameter, including an unset key and XML/token-like input.
TWOFACTOR_ENCRYPTION_KEY="fixture&<\"_SQL_HOST_\\end"
render_context_template < context.xml > configured.xml
unset TWOFACTOR_ENCRYPTION_KEY
render_context_template < context.xml > unset.xml
'
python3 - <<'PYTHON'
import xml.etree.ElementTree as ET
for path, expected in (("configured.xml", 'fixture&<"_SQL_HOST_\\end'), ("unset.xml", "")):
    parameter = ET.parse(path).find("Parameter[@name='twofactor.encryption.key']")
    assert parameter is not None, "MFA encryption parameter must be active"
    assert parameter.get("value") == expected, "MFA encryption key changed during rendering"
PYTHON

# Verify append_crontab_line is defined before the Let's Encrypt if-block so non-HTTPS iptables installs work.
le_line=$(grep -n 'Setup HTTPS via LetsEncrypt' "$root/hmdm_install.sh" | head -n1 | cut -d: -f1)
fn_line=$(grep -n '^append_crontab_line()' "$root/hmdm_install.sh" | head -n1 | cut -d: -f1)
if [[ -z "$le_line" || -z "$fn_line" || "$fn_line" -ge "$le_line" ]]; then
    echo "append_crontab_line must be defined at top level before Let's Encrypt block" >&2
    exit 1
fi

#!/bin/bash
# Exercise the installer and migration with private directories and fake host commands.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
mkdir -p tools install/sql install/emails lib server/target tomcat/webapps tomcat/lib
cp "$root"/install/{check-shared-libs.sh,check-mqtt-uri.py,check-tomcat.sh,check-war.py,install-updater.sh,migrate-context.py,logback_template.xml,render-sql.sh} install/
rendered=$(LOCATION="a&b" CLIENT_VERSION=1 CLIENT_APK=app.apk ADMIN_EMAIL="o'b_HMDM_BASE_" \
    bash install/render-sql.sh <<< '_ADMIN_EMAIL_ _HMDM_BASE_ _HMDM_VERSION_ _HMDM_APK_')
[[ $rendered == "o''b_HMDM_BASE_ a&b 1 app.apk" ]] || exit 1
cp "$root"/{tomcat11.service,update-web-app.sh,cpu_monitor.sh} .
touch lib/example-1.jar
python3 - <<'PYTHON'
from zipfile import ZipFile
with ZipFile("server/target/launcher.war", "w") as war:
    war.writestr("WEB-INF/web.xml", """<web-app xmlns="https://jakarta.ee/xml/ns/jakartaee">
        <listener><listener-class>com.hmdm.guice.Initializer</listener-class></listener>
    </web-app>""")
    war.writestr("WEB-INF/classes/com/hmdm/guice/Initializer.class", b"fixture")
PYTHON
echo '<Context/>' > install/context_template.xml
echo 'SELECT 1; SELECT invalid_statement;' > install/sql/hmdm_init.en.sql
export PATH="$tmp/tools:$PATH" TOMCAT_HOME="$tmp/tomcat" TOMCAT_USER=tomcat TOMCAT_SERVICE=custom
export LOCATION="$tmp/data & storage" SCRIPT_LOCATION="$tmp/scripts"
cat > tools/mv <<'STUB'
#!/bin/bash
if [[ "$1" == -fT ]]; then shift; fi
exec /bin/mv "$@"
STUB
cat > tools/realpath <<'STUB'
#!/bin/bash
printf '%s\n' "$3"
STUB
cat > tools/install <<'STUB'
#!/bin/bash
cp "${@: -2:1}" "${@: -1}"
STUB
chmod +x tools/*
cat > installer <<'STUB'
TOMCAT_ENGINE=Catalina TOMCAT_HOST=localhost LANGUAGE=en LIB_DIR=lib SERVER_WAR=server/target/launcher.war
CLIENT_VERSION=1 CLIENT_APK=app.apk
MQTT_ADMIN_PASSWORD=fixture
# Ignore readline defaults on Bash 3.2 and fail immediately on missing input.
read() {
    if [[ "$1" == -e ]]; then builtin read -r "${@: -1}" || exit 99
    else builtin read "$@"; fi
}
chown() { :; }
sleep() { exit 99; }
cp() {
    if [[ "$FAIL" == copy && "$*" == *launcher.war* ]]; then echo copy-failed; return 1; fi
    command cp "$@"
}
chmod() {
    if [[ "$FAIL" == mode && "$1" == 644 ]]; then echo mode-failed; return 1; fi
    command chmod "$@"
}
service() {
    echo "$*" >> events
    if [[ "$2" == start ]]; then echo OK > "$INSTALL_FLAG_FILE"; fi
}
psql() {
    [[ "$*" == "-X -v ON_ERROR_STOP=1 "* ]] || exit 99
    if [[ "$*" == *--single-transaction* ]]; then
        grep -q invalid_statement "${@: -1}" || exit 99
        echo seed >> events
        return 3
    fi
    local sql
    sql=$(cat)
    case "$sql" in
        'SELECT 1') echo connect >> events ;;
        *to_regclass*) echo t ;;
        'DROP TABLE'*)
            for table in configurationfirststartapps applicationcategories wizardconfigurations plugin_push_settings; do
                [[ "$sql" == *" $table,"* ]] || { echo "Reset omitted $table" >> events; return 1; }
            done
            echo drop >> events; [[ "$FAIL" != drop ]] ;;
        *) exit 99 ;;
    esac
}
STUB
sed -n '/^run_psql()/,/^# Restarting Tomcat/p' "$root/hmdm_install.sh" >> installer
expect_failure() {
    : > events
    if "$BASH" "$1" > output 2>&1; then echo "Unexpected success for $2"; exit 1; fi
    grep -q "$2" output || { cat output; exit 1; }
}
for failure in cancel copy mode drop seed; do
    export FAIL=$failure
    answer=y
    case "$FAIL" in
        cancel) answer=n; message="Ready to install" ;;
        copy|mode) message="$FAIL-failed" ;;
        drop) message="failed to clear" ;;
        seed) message="failed to execute SQL" ;;
    esac
    printf 'erase\n%s\n%s\nhttp\nlocalhost\n\n/team/mdm\nn\n%s\n' "$LOCATION" "$SCRIPT_LOCATION" "$answer" > answers
    expect_failure installer "$message" < answers
    case "$FAIL" in
        cancel|copy|mode) expected=connect ;;
        drop) expected=$'connect\ncustom stop\ndrop' ;;
        seed) expected=$'connect\ncustom stop\ndrop\ncustom start\nseed' ;;
    esac
    [[ $(cat events) == "$expected" ]] || { cat events; exit 1; }
done

# The accepted ampersand storage path must remain a literal XML text value.
python3 - "$LOCATION/logback-hmdm.xml" "$LOCATION" <<'PYLOG'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
assert root.find("appender[@name='MAIN_LOG_FILE']/file").text == sys.argv[2] + '/logs/hmdm.log'
PYLOG

# Check the generated updater with no environment overrides.
manifest="$LOCATION/files/hmdm_web_update_manifest.txt"
candidate="$LOCATION/files/test.war"
live=tomcat/webapps/team#mdm.war
echo "$candidate" > "$manifest"
echo previous > "$live"
cat > tools/service <<'STUB'
#!/bin/bash
echo "$*" >> events
if [[ "$2" == start ]]; then
    if [[ "$1" == tomcat11 ]]; then
        echo OK > "$TOMCAT_DIR_NEW/temp/hmdm_install_flag"
        exit 0
    fi
    case "$FAIL" in
        startup) exit 1 ;;
        initialization) echo FAILED > "$LOCATION/hmdm_install_flag" ;;
        timeout) ;;
        *) echo OK > "$LOCATION/hmdm_install_flag" ;;
    esac
fi
STUB
cat > tools/systemctl <<'STUB'
#!/bin/bash
[[ "$*" == 'show --property=MainPID --value custom' || "$*" == 'show --property=MainPID --value tomcat11' ]] || exit 1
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
    "-cp "*"/lib/catalina.jar org.apache.catalina.util.ServerInfo")
        printf 'Server version: Apache Tomcat/%s.0.1\n' "${TEST_TOMCAT_MAJOR-11}" ;;
    *) exit 1 ;;
esac
STUB
cat > tools/runuser <<'STUB'
#!/bin/bash
[[ "$1" == -u && "$3" == -- ]] || exit 1
shift 3
"$@"
STUB
printf '#!/bin/bash\nexit 0\n' > tools/sleep
chmod +x tools/{service,systemctl,readlink,java,runuser,sleep}
unset WAR_NAME FILES_DIRECTORY INSTALL_FLAG_FILE
echo y > answers
echo truncated > "$candidate"
expect_failure scripts/update-web-app.sh 'Invalid Headwind MDM WAR' < answers
[[ ! -s events && $(cat "$live") == previous ]] || exit 1
python3 - "$candidate" <<'PYTHON'
from zipfile import ZipFile
import sys
with ZipFile(sys.argv[1], "w") as war:
    war.writestr("WEB-INF/web.xml", "<web-app/>")
PYTHON
expect_failure scripts/update-web-app.sh 'Invalid Headwind MDM WAR' < answers
[[ ! -s events && $(cat "$live") == previous ]] || exit 1
cp server/target/launcher.war "$candidate"
for host in tomcat10 java21 stopped; do
    case "$host" in
        tomcat10) TEST_TOMCAT_MAJOR=10 expect_failure scripts/update-web-app.sh 'requires Apache Tomcat 11' < answers ;;
        java21) TEST_JAVA_MAJOR=21 expect_failure scripts/update-web-app.sh 'Start custom with Java 25' < answers ;;
        stopped) TEST_TOMCAT_PID=0 expect_failure scripts/update-web-app.sh 'Start custom with Java 25' < answers ;;
    esac
    [[ ! -s events && $(cat "$live") == previous && -f "$manifest" ]] || exit 1
    cmp server/target/launcher.war "$candidate"
    [[ -z $(find tomcat -name '*.bak.*') ]] || exit 1
    echo "Updater rejected $host before stopping Tomcat or replacing the WAR"
done
for FAIL in startup initialization timeout; do
    echo OK > "$LOCATION/hmdm_install_flag"
    expect_failure scripts/update-web-app.sh 'startup failed' < answers
    [[ $(cat events) == $'custom stop\ncustom start\ncustom stop' && -f "$manifest" && -f "$candidate" ]] || exit 1
    grep -qx previous tomcat/team#mdm.war.bak.*
done
: > events
FAIL=none
"$BASH" scripts/update-web-app.sh < answers
cmp server/target/launcher.war "$live"
[[ $(cat events) == $'custom stop\ncustom start' && ! -e "$manifest" && ! -e "$candidate" ]] || exit 1

export TOMCAT_DIR_OLD="$tmp/old" CONTEXT_NAME=team#mdm
mkdir -p old/conf/Catalina/localhost old/work old/work-extra/{files,plugins} old/ssl
touch old/conf/server.xml old/ssl/key.pem
cat > old/conf/Catalina/localhost/team#mdm.xml <<XML
<Context>
<Parameter name="JDBC.password" value="tomcat9"/>
<Parameter name="base.directory" value="$tmp/old/work-extra"/>
<Parameter name="files.directory" value="$tmp/old/work-extra/files"/>
<Parameter name="plugins.files.directory" value="$tmp/old/work-extra/plugins"/>
<Parameter name="email.signup.body" value="file://$tmp/old/work-extra/email"/>
</Context>
XML
cat > migration <<'STUB'
apt() { :; }
cp() {
    if [[ "$FAIL" == work && "$1" == -a ]]; then echo "work copy failed" >&2; return 1; fi
    command cp "$@"
}
curl() { echo v11.0.1/; }
wget() { :; }
sha512sum() { :; }
tar() {
    mkdir -p "$TOMCAT_DIR_NEW"/{bin,lib,webapps,work,logs,temp,conf}
    touch "$TOMCAT_DIR_NEW/bin/startup.sh" "$TOMCAT_DIR_NEW/bin/shutdown.sh"
    touch "$TOMCAT_DIR_NEW/conf/server.xml" "$TOMCAT_DIR_NEW/conf/catalina.properties"
    chmod 700 "$TOMCAT_DIR_NEW/conf"
    chmod 600 "$TOMCAT_DIR_NEW/conf/"*
}
chown() { :; }
dpkg() { echo "$SCRIPT_DIR/tools/bin/javac"; }
systemctl() {
    case "$*" in
        'is-active --quiet tomcat11') return 1 ;;
        'start tomcat11')
            python3 - "$TOMCAT_DIR_NEW/conf" <<'PYMODES'
import pathlib, stat, sys
root = pathlib.Path(sys.argv[1])
for path in [root, *root.rglob('*')]:
    mode = stat.S_IMODE(path.stat().st_mode)
    expected = 0o750 if path.is_dir() else 0o640
    if mode != expected:
        sys.exit('Tomcat configuration permissions are not group-readable: ' + str(path))
PYMODES
            echo "$*" >> events; echo OK > "$TOMCAT_DIR_NEW/temp/hmdm_install_flag"; [[ "$FAIL" != startup ]] ;;
        'start tomcat9'|'stop tomcat9'|'disable tomcat9'|'stop tomcat11'|'enable tomcat11') echo "$*" >> events ;;
    esac
}
STUB
mkdir tools/bin
cat > tools/bin/java <<'STUB'
#!/bin/bash
[[ "$*" == '-version' ]] || exit 1
printf 'openjdk version "%s.0.1"\n' "${TEST_JAVA_MAJOR-25}" >&2
STUB
chmod +x tools/bin/java
sed 's@/etc/systemd/system/@./@g; s@unit=./tomcat11.service@unit=./generated.service@; s@/opt/hmdm@./scripts@g' "$root/migrate.sh" >> migration
unset JAVA_HOME
export FAIL=startup TOMCAT_DIR_NEW="$tmp/replacement"
TEST_JAVA_MAJOR=21 expect_failure migration 'Set JAVA_HOME to a Java 25'
[[ ! -s events && ! -d "$TOMCAT_DIR_NEW" ]] || exit 1
touch lib/activemq-1.jar
expect_failure migration 'Obsolete shared library'
[[ ! -s events && ! -d "$TOMCAT_DIR_NEW" ]] || exit 1
rm lib/activemq-1.jar
context=old/conf/Catalina/localhost/team#mdm.xml
cp "$context" original.xml
mqtt_context() {
    sed '/<\/Context>/d' original.xml > "$context"
    cat >> "$context" <<XML
<Parameter name="mqtt.external" value="$1"/>
<Parameter name="mqtt.auth" value="$2"/>
<Parameter name="mqtt.server.uri" value="$3"/>
${4-}
</Context>
XML
}
for invalid in mode missing blank placeholder uri; do
    message=mqtt.admin.password
    case "$invalid" in
        mode) mqtt_context yes 0 ''; message=mqtt.external ;;
        missing) mqtt_context ' TRUE ' 1 host:1883 ;;
        blank) mqtt_context 1 true host:1883 '<Parameter name="mqtt.admin.password" value="   "/>' ;;
        placeholder) mqtt_context 1 TRUE host:1883 '<Parameter name="mqtt.admin.password" value="${mqtt.admin.password}"/>' ;;
        uri) mqtt_context 1 0 tcp://user:secret-fixture@host; message=MQTT_SERVER_URI ;;
    esac
    expect_failure migration "$message"
    [[ ! -s events && ! -d "$TOMCAT_DIR_NEW" ]] || exit 1
    if grep -q secret-fixture output; then exit 1; fi
done
# Context preflight runs before work/ is copied to the new installation.
mkdir -p probe/webapps probe/conf/Catalina/localhost
cp server/target/launcher.war probe/webapps/team#mdm.war
touch old/work/key.pem old/work/cert.pem
ln old/work/key.pem old/work/alias.pem
mqtt_context 0 false ssl://host "<Parameter name=\"ssl.pem.key.path\" value=\"$tmp/old/work/key.pem\"/>
<Parameter name=\"ssl.pem.cert.path\" value=\"$tmp/old/work/cert.pem\"/>
<Parameter name=\"ssl.pem.config.path\" value=\"$tmp/old/work/alias.pem\"/>"
if python3 -I install/migrate-context.py "$tmp/old/" "$tmp/probe/" team#mdm > output 2>&1; then
    echo "Accepted a PEM alias in the pending work tree" >&2
    exit 1
fi
grep -q 'ssl.pem.config.path must be separate' output
for directory in '' '${files.directory}'; do
    cat > "$context" <<XML
<Context>
<Parameter name="files.directory" value="$directory"/>
<Parameter name="base.directory" value="$tmp/old/work"/>
<Parameter name="email.signup.body" value="file://$tmp/old/work/email"/>
<Parameter name="sql.init.script.path" value="$tmp/old/work/init.sql"/>
<Parameter name="email.signup.subj" value="/unchanged$tmp/old/example"/>
<Parameter name="log4j.config" value="old"/>
<Parameter name="logback.config" value="custom"/>
<Parameter name="mqtt.ca.path" value="$tmp/old/work/cert.pem"/>
</Context>
XML
    files=$(python3 -I install/migrate-context.py "$tmp/old/" "$tmp/probe/" team#mdm)
    [[ "$files" == "$tmp/probe/work/files" ]] || exit 1
    descriptor=probe/conf/Catalina/localhost/team#mdm.xml
    grep -Fq "$files" "$descriptor"
    grep -Fq "value=\"$tmp/probe/work\"" "$descriptor"
    grep -Fq "file://$tmp/probe/work/email" "$descriptor"
    grep -Fq "$tmp/probe/work/init.sql" "$descriptor"
    grep -Fq "/unchanged$tmp/old/example" "$descriptor"
    grep -Fq 'name="logback.config" value="custom"' "$descriptor"
    if grep -q log4j "$descriptor"; then exit 1; fi
done
touch key.pem cert.pem
ln cert.pem alias.pem
for config in key.pem alias.pem; do
    mqtt_context 0 false ssl://host "<Parameter name=\"ssl.pem.key.path\" value=\"$tmp/key.pem\"/>
<Parameter name=\"ssl.pem.cert.path\" value=\"$tmp/cert.pem\"/>
<Parameter name=\"ssl.pem.config.path\" value=\"$tmp/$config\"/>"
    expect_failure migration 'ssl.pem.config.path'
    [[ ! -s events && ! -d "$TOMCAT_DIR_NEW" ]] || exit 1
done
mqtt_context 1 true '${mqtt.server.uri}'
export TOMCAT_DIR_NEW="$tmp/retry" FAIL=work
expect_failure migration 'work copy failed'
[[ $(cat events) == $'stop tomcat9\nstart tomcat9' && ! -e generated.service && ! -e "$TOMCAT_DIR_NEW" ]] || exit 1
export FAIL=startup
expect_failure migration 'restore the pre-migration'
[[ $(cat events) == $'stop tomcat9\ndisable tomcat9\nstart tomcat11\nstop tomcat11' ]] || { cat events; exit 1; }
rm generated.service scripts/cpu_monitor.sh
export FAIL=none TOMCAT_DIR_NEW="$tmp/custom"
mqtt_context 1 true ssl://host "<Parameter name=\"mqtt.admin.password\" value=\"\${MySecret!}\"/>
<Parameter name=\"ssl.pem.key.path\" value=\"$tmp/old/ssl/key.pem\"/>
<Parameter name=\"twofactor.encryption.key\" value=\"fixture&amp;unchanged\"/>"
: > events
"$BASH" migration
[[ $(cat events) == $'stop tomcat9\ndisable tomcat9\nstart tomcat11\nenable tomcat11' ]] || { cat events; exit 1; }
grep -Fq "ExecStart=$tmp/custom/bin/startup.sh" generated.service
grep -Fq "JAVA_HOME=$tmp/tools" generated.service
descriptor=custom/conf/Catalina/localhost/team#mdm.xml
for path in "$tmp/old/work-extra"{,/files,/plugins} "file://$tmp/old/work-extra/email" "$tmp/custom/ssl/key.pem"; do
    grep -Fq "value=\"$path\"" "$descriptor" || { echo "Missing migrated path: $path"; exit 1; }
done
grep -Fq 'value="tomcat9"' custom/conf/Catalina/localhost/team#mdm.xml
grep -Fq 'value="${MySecret!}"' custom/conf/Catalina/localhost/team#mdm.xml
grep -Fq 'name="twofactor.encryption.key" value="fixture&amp;unchanged"' "$descriptor"

# The migrated app signals under temp, independently of its file storage.
touch custom/lib/catalina.jar
cp server/target/launcher.war old/work-extra/files/test.war
echo "$tmp/old/work-extra/files/test.war" > old/work-extra/files/hmdm_web_update_manifest.txt
: > events
"$BASH" scripts/update-web-app.sh < answers
[[ $(cat events) == $'tomcat11 stop\ntomcat11 start' && ! -e custom/temp/hmdm_install_flag ]] || exit 1

# Shared by the installer and the standalone WAR updater.
check_tomcat() {
    local tomcat_pid tomcat_java tomcat_java_version= tomcat_jar tomcat_version
    local java_command=()

    # The shell's java and JAVA_HOME may differ from those used by systemd.
    tomcat_pid=$(systemctl show --property=MainPID --value "$TOMCAT_SERVICE" 2>/dev/null) || tomcat_pid=
    if [[ "$tomcat_pid" =~ ^[1-9][0-9]*$ ]]; then
        tomcat_java=$(readlink -f "/proc/$tomcat_pid/exe" 2>/dev/null) || tomcat_java=
        if [[ ${tomcat_java##*/} == java ]]; then
            java_command=("$tomcat_java")
            if (( EUID == 0 )); then
                java_command=(runuser -u "$TOMCAT_USER" -- "$tomcat_java")
            fi
            tomcat_java_version=$("${java_command[@]}" -version 2>&1) || tomcat_java_version=
        fi
    fi
    if ! [[ "$tomcat_java_version" =~ (openjdk|java)\ version\ \"([1-9][0-9]*)([.\"+-]) ]] || (( BASH_REMATCH[2] < 25 )); then
        echo "Start $TOMCAT_SERVICE with Java 25 or later. Check the service's JVM in its startup log." >&2
        return 1
    fi

    tomcat_jar="$TOMCAT_HOME/lib/catalina.jar"
    if [[ ! -f "$tomcat_jar" ]]; then
        tomcat_jar="/usr/share/$TOMCAT_SERVICE/lib/catalina.jar"
    fi
    tomcat_version=$("${java_command[@]}" -cp "$tomcat_jar" org.apache.catalina.util.ServerInfo 2>/dev/null) || tomcat_version=
    if [[ "$tomcat_version" != 'Server version: Apache Tomcat/11.'* ]]; then
        echo "Headwind MDM requires Apache Tomcat 11. Check the service and Tomcat base directory." >&2
        return 1
    fi
}

# Source from release.sh. Keep build JDK selection independent of Tomcat's JVM.
select_build_java() {
    local candidate prefix path_home version
    local -a candidates=("${JAVA_HOME:-}")

    # Resolve the real JDK behind PATH launchers and Linux alternatives.
    path_home=$(java -XshowSettings:properties -version 2>&1 |
        sed -n 's/^[[:space:]]*java\.home = //p')
    candidates+=("$path_home")
    case "$(uname -s)" in
        Darwin)
            if command -v brew >/dev/null 2>&1 && prefix=$(brew --prefix openjdk@25 2>/dev/null); then
                candidates+=("$prefix/libexec/openjdk.jdk/Contents/Home")
            fi
            candidates+=("$(/usr/libexec/java_home -v '25+' 2>/dev/null || true)")
            ;;
        Linux)
            candidates+=(/usr/lib/jvm/default-java /usr/lib/jvm/*)
            ;;
    esac

    for candidate in "${candidates[@]}"; do
        if [[ -n "$candidate" && -x "$candidate/bin/java" && -x "$candidate/bin/javac" ]] &&
           version=$("$candidate/bin/java" -version 2>&1) &&
           [[ "$version" =~ (openjdk|java)\ version\ \"([1-9][0-9]*)([.\"+-]) ]] &&
           (( BASH_REMATCH[2] >= 25 )); then
            printf 'Using Java %s from %s\n' "${BASH_REMATCH[2]}" "$candidate"
            export JAVA_HOME="$candidate" PATH="$candidate/bin:$PATH"
            return 0
        fi
    done

    echo 'Java 25 or later is required. Set JAVA_HOME to a supported JDK and rerun release.sh.' >&2
    return 1
}

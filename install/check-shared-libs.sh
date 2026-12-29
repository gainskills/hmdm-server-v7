#!/bin/bash
# Run before changing Tomcat. Shared libraries may belong to other applications.
set -eu
if (( $# != 2 )); then
    echo "Usage: $0 STAGED_LIB_DIR TOMCAT_LIB_DIR" >&2
    exit 1
fi
if [[ ! -d "$1" ]]; then
    echo "Staged library directory does not exist: $1" >&2
    exit 1
fi
if [[ ! -d "$2" ]]; then
    echo "Tomcat library directory does not exist: $2" >&2
    exit 1
fi
shopt -s nullglob
staged=("$1"/*.jar)
if (( ${#staged[@]} == 0 )); then
    echo "No shared libraries found in $1. Build or unpack the matching release first." >&2
    exit 1
fi
files=("${staged[@]}")
if [[ ! "$1" -ef "$2" ]]; then files+=("$2"/*.jar); fi
status=0
for i in "${!files[@]}"; do
    file=${files[i]}
    name=${file##*/}
    case "$name" in
        activemq-artemis-*) ;;
        activemq-*|org.eclipse.paho.*|jjwt-[0-9]*|reload4j-*|slf4j-log4j12-*|slf4j-reload4j-*|slf4j-simple-*|slf4j-jdk14-*|log4j-1.2.*|log4j-slf4j-impl-*|log4j-slf4j2-impl-*|javax.jms-api-*|jakarta.mail-[0-9]*)
            echo "Obsolete shared library: $file" >&2
            status=1
            continue ;;
    esac
    # Split at the first numeric version, preserving qualifiers such as -alpha-2.
    artifact=${name%%-[0-9]*}
    case "$name" in log4j-1.2-api-[0-9]*) artifact=log4j-1.2-api ;; esac
    [[ "$artifact" != "$name" ]] || continue
    version=${name#"$artifact"-}
    version=${version%.jar}
    if [[ $version =~ ^(.+)-(linux|osx)-(x86_64|aarch_64|aarch64|riscv64)$ ]]; then
        version=${BASH_REMATCH[1]}
    fi
    # Only staged artifacts will be installed. Compare each pair once.
    for ((j=0; j<i && j<${#staged[@]}; j++)); do
        if [[ ${artifacts[j]-} == "$artifact" && ${versions[j]-} != "$version" ]]; then
            echo "Conflicting shared libraries: ${files[j]} and $file" >&2
            status=1
        fi
    done
    artifacts[i]=$artifact
    versions[i]=$version
done
if (( status )); then
    echo "Review shared Tomcat dependencies and move obsolete JARs out of both directories before retrying." >&2
fi
exit "$status"

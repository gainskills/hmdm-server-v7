#!/bin/bash
# Exercise the production checker against disposable staged and installed JAR lists.
set -eu
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/staged" "$tmp/tomcat"
check() { "$BASH" install/check-shared-libs.sh "$tmp/staged" "$tmp/tomcat"; }
fail() { echo "$1" >&2; exit 1; }
expect_rejection() {
    local file=$1 expected=$2 count
    if output=$(check 2>&1); then fail "Accepted $file"; fi
    [[ -f "$file" ]] || fail "Checker removed $file"
    count=$(grep -Fc "$file" <<< "$output" || true)
    [[ "$count" == "$expected" ]] || fail "Expected $expected reports for $file, got $count in $output"
}
touch "$tmp/staged"/{jjwt-api-0.13.0,activemq-artemis-native-2.0.0,logback-classic-1.6.3,jakarta.mail-api-2.1.3,angus-mail-2.0.3}.jar
touch "$tmp/tomcat"/{custom,logback-classic-1.6.3}.jar
check
rm "$tmp/tomcat/logback-classic-1.6.3.jar"
for dir in "$tmp/staged" "$tmp/tomcat"; do
    for jar in jjwt-0.9.1 slf4j-reload4j-2.0.16 reload4j-1.2.25 activemq-broker-5.18.4 org.eclipse.paho.client.mqttv3-1.2.5 jakarta.mail-2.0.1; do
        file="$dir/$jar.jar"
        touch "$file"
        expect_rejection "$file" 1
        rm "$file"
    done
done
for dir in "$tmp/staged" "$tmp/tomcat"; do
    file="$dir/logback-classic-1.5.0.jar"
    touch "$file"
    expect_rejection "$file" 1
    rm "$file"
done
for staged in "" "$tmp/missing"; do
    if output=$("$BASH" install/check-shared-libs.sh "$staged" "$tmp/tomcat" 2>&1); then
        fail "Accepted invalid staged directory '$staged'"
    fi
    [[ "$output" == *"Staged library directory"* ]] || fail "Unexpected error: $output"
done
if "$BASH" install/check-shared-libs.sh "$tmp/staged" "$tmp/missing"; then exit 1; fi
if "$BASH" install/check-shared-libs.sh "$tmp/staged"; then exit 1; fi
touch "$tmp/staged"/{foo-1.0-alpha-2,bar-1.0.0,netty-common-4.1.136.Final,log4j-2.26.0}.jar
touch "$tmp/tomcat"/{log4j-1.2-api-2.26.0,netty-common-4.1.136.Final-linux-x86_64}.jar
check
for jar in foo-1.0-alpha-3 bar-1.0.0-SNAPSHOT log4j-1.2.17 javax.jms-api-2.0.1 log4j-slf4j2-impl-2.26.0 slf4j-simple-2.0.18; do
    file="$tmp/staged/$jar.jar"
    touch "$file"
    expect_rejection "$file" 1
    rm "$file"
done
# One conflict with the staged release and one with the installed native JAR.
file="$tmp/staged/netty-common-4.1.136.CR1.jar"
touch "$file"
expect_rejection "$file" 2
for other in "$tmp/staged/netty-common-4.1.136.Final.jar" "$tmp/tomcat/netty-common-4.1.136.Final-linux-x86_64.jar"; do
    [[ "$output" == *"$other"* ]] || fail "Missing conflict with $other in $output"
done

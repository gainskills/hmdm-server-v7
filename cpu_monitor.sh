#!/bin/bash
#
# CPU monitoring for Headwind MDM
#
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
MAILS="${MAILS:-}"
STATE_DIR="/run/hmdm-cpu-monitor"
ERROR_LOG_FILE="${ERROR_LOG_FILE:-$SCRIPT_DIR/cpu_error.log}"
CRITICAL_CPU_USAGE=200

shopt -s nullglob
tomcat_dirs=(/var/lib/tomcat*)
TOMCAT_SERVICE="tomcat10"
if (( ${#tomcat_dirs[@]} > 0 )); then
    TOMCAT_HOME=$(printf '%s\n' "${tomcat_dirs[@]}" | sort -V | tail -n1)
    TOMCAT_SERVICE=$(basename "$TOMCAT_HOME")
fi
FIX_SCRIPT="/usr/sbin/service $TOMCAT_SERVICE restart"

mkdir -p -m 0700 "$STATE_DIR"
mkdir -p "$(dirname "$ERROR_LOG_FILE")"
ERROR_FLAG_FILE="$STATE_DIR/error_flag"
LAST_RESTART_FILE="$STATE_DIR/last_restart"

if ! command -v bc >/dev/null 2>&1; then
    apt-get update && apt-get install -y bc
fi

TOMCAT_PID=$(ps ax | grep java | grep -v grep | grep "var/lib/tomcat" | awk '{print $1}' | head -n1 || true)
if [[ -z "$TOMCAT_PID" ]]; then
    # Tomcat not running
    exit 1
fi

CPU_TOTAL=0
INTERVAL=5
for _ in $(seq 1 "$INTERVAL"); do
    CPU=$(LC_ALL=C top -b -n 1 -p "$TOMCAT_PID" | tail -1 | awk '{print $9}')
    if [[ ! "$CPU" =~ ^[0-9]+([.][0-9]+)?$ ]]; then
        exit 1
    fi
    CPU_TOTAL=$(echo "$CPU_TOTAL + $CPU" | bc)
    sleep 1
done

CPU_TOTAL=$(echo "$CPU_TOTAL / $INTERVAL" | bc)
CPU_EXCEEDS=$(echo "$CPU_TOTAL > $CRITICAL_CPU_USAGE" | bc)

send_mail() {
    local subject=$1 body=$2
    if [[ -z "$MAILS" ]] || ! command -v mail >/dev/null 2>&1; then
        return 0
    fi
    local tmp_body
    tmp_body=$(mktemp "$STATE_DIR/mail.XXXXXXXX")
    trap 'rm -f "$tmp_body"' RETURN
    printf '%s\n' "$body" > "$tmp_body"
    for MAIL in $MAILS; do
        mail -s "$subject" "$MAIL" < "$tmp_body" || true
    done
}

if [[ "$CPU_EXCEEDS" -eq 1 ]]; then
    DATETIME=$(date)
    echo "$DATETIME Abnormal CPU usage: $CPU_TOTAL" >> "$ERROR_LOG_FILE"
    send_mail "Problem at Headwind MDM server" "Headwind MDM CPU abnormal usage detected: $CPU_TOTAL"

    echo "1" > "$ERROR_FLAG_FILE"

    LAST_RESTART_TIME=""
    if [[ -f "$LAST_RESTART_FILE" ]]; then
        LAST_RESTART_TIME=$(cat "$LAST_RESTART_FILE")
    fi
    CURRENT_TIME=$(date +"%s")
    if [[ -z "$LAST_RESTART_TIME" ]] || (( LAST_RESTART_TIME + 3600 < CURRENT_TIME )); then
        $FIX_SCRIPT &
        echo "$CURRENT_TIME" > "$LAST_RESTART_FILE"
    fi
else
    if [[ -f "$ERROR_FLAG_FILE" ]] && [[ "$(cat "$ERROR_FLAG_FILE")" == "1" ]]; then
        DATETIME=$(date)
        echo "$DATETIME server recovered" >> "$ERROR_LOG_FILE"
        send_mail "Headwind MDM server is recovered" "Headwind MDM server is recovered, CPU usage is normal: $CPU_TOTAL"
        echo "0" > "$ERROR_FLAG_FILE"
    fi
fi

#!/bin/bash
#
# CPU monitoring for Headwind MDM
#
set -euo pipefail
export LC_ALL=C

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
MAILS="${MAILS:-}"
STATE_DIR="/run/hmdm-cpu-monitor"
ERROR_LOG_FILE="${ERROR_LOG_FILE:-$SCRIPT_DIR/cpu_error.log}"
CRITICAL_CPU_USAGE=200

shopt -s nullglob
if [[ -z "${TOMCAT_SERVICE:-}" ]]; then
    tomcat_dirs=(/var/lib/tomcat[0-9]*)
    TOMCAT_SERVICE=$(printf '%s\n' "${tomcat_dirs[@]##*/}" | grep -E '^tomcat[0-9]+$' | sort -V | tail -n1)
fi

mkdir -p -m 0700 "$STATE_DIR"
mkdir -p "$(dirname "$ERROR_LOG_FILE")"
ERROR_FLAG_FILE="$STATE_DIR/error_flag"
LAST_RESTART_FILE="$STATE_DIR/last_restart"

# Only one cron invocation may sample and restart a unit at a time.
exec 9>"$STATE_DIR/monitor.lock"
flock -n 9 || exit 0
main_pid() {
    systemctl show --property MainPID --value "$TOMCAT_SERVICE"
}
TOMCAT_PID=$(main_pid)
[[ "$TOMCAT_PID" =~ ^[1-9][0-9]*$ ]] || exit 1

# /proc/<pid>/stat fields 14, 15 and 22 after removing pid and (comm).
# Compare process start ticks as well as PID to reject recycled PIDs.
sample_cpu() {
    awk 'NR == 1 { uptime = $1; next }
         { sub(/^.*\) /, ""); print uptime, $20, $12, $13 }' /proc/uptime "/proc/$TOMCAT_PID/stat"
}

ticks=$(getconf CLK_TCK)
before=$(sample_cpu)
CPU_EXCEEDS=1
for interval in 1 2 3; do
    sleep 5
    after=$(sample_cpu)
    CPU_TOTAL=$(printf '%s\n' "$before" "$after" | awk -v ticks="$ticks" '
        NF != 4 || $1 !~ /^[0-9]+[.][0-9]+$/ || $2 !~ /^[0-9]+$/ ||
            $3 !~ /^[0-9]+$/ || $4 !~ /^[0-9]+$/ {exit 1}
        NR == 1 { t=$1; start=$2; cpu=$3+$4; next }
        NR == 2 {
            if ($2 != start || $1 <= t || $3+$4 < cpu || ticks <= 0) exit 1
            printf "%.0f", 100 * ($3+$4-cpu) / (ticks * ($1-t))
        }')
    [[ "$CPU_TOTAL" =~ ^[0-9]+$ ]] || exit 1
    if (( CPU_TOTAL <= CRITICAL_CPU_USAGE )); then
        CPU_EXCEEDS=0
        break
    fi
    before=$after
done
[[ "$(main_pid)" == "$TOMCAT_PID" ]] || exit 1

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
        [[ "$(main_pid)" == "$TOMCAT_PID" ]] || exit 1
        systemctl restart "$TOMCAT_SERVICE"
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

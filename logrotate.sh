#!/bin/bash
#
# Weekly log cleanup utility for Headwind MDM
# Note: Logback (logback-hmdm.xml) natively rotates and prunes hmdm.YYYY-MM-DD.log and audit.YYYY-MM-DD.log.
set -euo pipefail

shopt -s nullglob
tomcat_dirs=(/var/lib/tomcat*)
if (( ${#tomcat_dirs[@]} == 0 )); then
    exit 0
fi
TOMCAT_HOME=$(printf '%s\n' "${tomcat_dirs[@]}" | sort -V | tail -n1)
LOG_DIR="$TOMCAT_HOME/work/logs"

if [[ -d "$LOG_DIR" ]]; then
    find "$LOG_DIR" -maxdepth 1 -type f \( -name "hmdm.*.log" -o -name "audit.*.log" -o -name "hmdm.log.*" -o -name "audit.log.*" \) -mtime +30 -delete
fi

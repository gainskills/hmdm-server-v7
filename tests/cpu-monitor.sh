#!/bin/bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
mkdir -p proc/123 bin
export PATH="$tmp/bin:$PATH" TOMCAT_SERVICE=tomcat11
sed 's|/run/hmdm-cpu-monitor|state|g;s|/proc/|proc/|g' "$root/cpu_monitor.sh" > monitor.sh

cat > bin/systemctl <<'STUB'
#!/bin/bash
case "$1" in
    show) [[ "$5" = tomcat11 ]] || exit 2; cat pid ;;
    restart) echo "$2" >> restarts; [[ "$mode" != restart_failure ]] ;;
    *) exit 2 ;;
esac
STUB
printf '#!/bin/bash\nexit 0\n' > bin/flock
printf '#!/bin/bash\necho 100\n' > bin/getconf
cat > bin/sleep <<'STUB'
#!/bin/bash
read -r count < count
count=$((count + 1))
echo "$count" > count
echo "$((100 + 5 * count)).00 0" > proc/uptime
cpu=$((1500 * count))
case "$mode" in
    burst) cpu=1500 ;;
    malformed) if (( count > 0 )); then cpu=x; fi ;;
    replacement) if (( count > 0 )); then echo 124 > pid; fi ;;
esac
echo "123 (java worker) S 0 0 0 0 0 0 0 0 0 0 $cpu 0 0 0 0 0 0 0 1234" > proc/123/stat
STUB
chmod +x bin/*
run_monitor() {
    export mode=$1
    echo 123 > pid
    echo -1 > count
    sleep 0
    "$BASH" monitor.sh
}
run_monitor burst
[[ ! -f restarts ]] || exit 1
if run_monitor malformed || run_monitor replacement; then exit 1; fi
[[ ! -f restarts ]] || exit 1
run_monitor high
run_monitor high
[[ "$(cat restarts)" == tomcat11 ]] || exit 1
rm state/last_restart restarts
if run_monitor restart_failure; then exit 1; fi
run_monitor high
[[ "$(cat restarts)" == tomcat11 ]] || { echo 'Retried a failed restart during cooldown'; exit 1; }

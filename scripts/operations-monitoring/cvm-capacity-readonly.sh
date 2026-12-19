#!/usr/bin/env bash
# Read-only snapshot for the antv host. No log bodies, SQL rows with user data or environment dumps.
set -uo pipefail
export LC_ALL=C
mode=${1:-quick}
case "$mode" in
  quick|full) ;;
  *) echo 'usage: bash cvm-capacity-readonly.sh [quick|full]' >&2; exit 2 ;;
esac
date -Is
hostname
findmnt -rn -o TARGET,FSTYPE -t xfs,ext4,nfs,nfs4,cifs,overlay
df -B1 -T / /tmp /opt/antv /var/lib/mysql || exit 1
df -i / /tmp /opt/antv /var/lib/mysql || exit 1
[[ $mode == full ]] || exit 0
rc=0
check() {
  "$@" || { echo "UNKNOWN: $1 failed" >&2; rc=1; }
}
check readlink -e /opt/antv/current
check systemctl show antv -p MainPID -p PrivateTmp -p StandardOutput
pid=$(systemctl show antv -p MainPID --value)
if [[ $pid =~ ^[1-9][0-9]*$ ]]; then
  check readlink -e "/proc/$pid/cwd"
  check du -xsm "/proc/$pid/root/tmp/"
else
  echo 'UNKNOWN: antv PID' >&2
  rc=1
fi
check find /opt/antv/releases -mindepth 1 -maxdepth 1 -type d -printf '%i %TY-%Tm-%Td %TH:%TM %f\n'
check journalctl --disk-usage
check systemctl list-timers --all --no-pager
for unit in 1M inodes; do
  args=(-B1M)
  [[ $unit != inodes ]] || args=(--inodes)
  echo "Top directories ($unit, overlapping totals)"
  ionice -c3 nice -n 19 du -x "${args[@]}" --max-depth=3 / |
    sort -nr | sed -n '1,35p' || rc=1
done
check du -xsm /var/lib/mysql/ant_short_tv /var/log/nginx /var/cache /opt/antv/shared
echo 'Open unlinked regular files: command PID bytes inode (deduplicate before summing)'
if command -v lsof >/dev/null; then
  lsof -nP +L1 | awk '$5=="REG" {print $1,$2,$7,$9}' | sort -k3,3nr | sed -n '1,15p'
  ls_rc=${PIPESTATUS[0]}
  if (( ls_rc != 0 )); then echo 'No lsof matches or insufficient access; confirm manually'; fi
else
  echo 'lsof unavailable'
fi
if command -v docker >/dev/null && systemctl is-active --quiet docker.service; then
  check docker --host unix:///var/run/docker.sock system df
else
  echo 'Local Docker service/CLI not detected; no Docker inventory attempted'
fi
if command -v mysql >/dev/null; then
  check mysql --batch --connect-timeout=5 --protocol=socket ant_short_tv <<'SQL'
START TRANSACTION READ ONLY;
SELECT NOW(),@@version,@@binlog_expire_logs_seconds,@@binlog_expire_logs_auto_purge,@@binlog_row_image;
SHOW BINARY LOGS;
SELECT table_name,ROUND((data_length+index_length)/1048576) AS estimated_mib
FROM information_schema.tables WHERE table_schema='ant_short_tv'
ORDER BY data_length+index_length DESC LIMIT 15;
COMMIT;
SQL
else
  echo 'UNKNOWN: mysql client unavailable' >&2
  rc=1
fi
exit "$rc"

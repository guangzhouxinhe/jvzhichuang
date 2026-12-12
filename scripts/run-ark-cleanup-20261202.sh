#!/usr/bin/env bash
set -euo pipefail
umask 077
root=/opt/antv/backups/ark-inventory-20261202-n9Oujm
jar=/opt/antv/current/backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar
helper=/tmp/antv-ark-cleanup-20261202.jar
test "$(readlink -f /opt/antv/current)" = /opt/antv/releases/reparse-overwrite-20261202
test -s "$root/inventory.log"
mode=${1:-initial}
check=check
delete=delete-approved-42
log=cleanup.log
if test "$mode" = resume; then
    test -s "$root/cleanup-started"
    test -s "$root/before-cleanup.sql"
    test -s "$root/before-checksums.tsv"
    test ! -e "$root/cleanup-resume-started"
    check=check-resume
    delete=resume-approved-42
    log=cleanup-resume.log
else
    test "$mode" = initial
    test ! -e "$root/cleanup-started"
fi
printf '%s\n' 'Starting approved snapshot cleanup; original media and asset groups are excluded.'
run_helper() {
    systemd-run --quiet --pipe --wait --collect \
        --property=WorkingDirectory=/opt/antv/current/backend \
        --property=EnvironmentFile=/opt/antv/shared/env --property=RuntimeMaxSec=1800 \
        /usr/bin/java -Xmx128m -Dloader.path="$helper" -Dloader.main=ArkCleanupSnapshot \
        -cp "$jar" org.springframework.boot.loader.launch.PropertiesLauncher "$1"
}
run_helper "$check"
# The finally-style trap restores service even if validation, backup, or remote IO fails.
trap 'systemctl start antv' EXIT
systemctl stop antv
# This unit reports exit 143 as failed after SIGTERM; normalize only once no main process remains.
test "$(systemctl show antv -p MainPID --value)" = 0
if test "$(systemctl is-active antv || true)" = failed; then systemctl reset-failed antv; fi
test "$(systemctl is-active antv || true)" = inactive
run_helper "$check"
if test "$mode" = initial; then
mysqldump --defaults-extra-file=/root/.my.cnf --single-transaction --no-tablespaces \
    --set-gtid-purged=OFF ant_short_tv ark_managed_resource ark_asset_scope \
    ark_asset_consumer asset_visual_variant virtual_avatar_task > "$root/before-cleanup.sql"
test -s "$root/before-cleanup.sql"
sha256sum "$root/before-cleanup.sql"
mysql --defaults-extra-file=/root/.my.cnf --batch ant_short_tv -e \
    'CHECKSUM TABLE ai_video_task, ai_video_result, free_creation, ai_point_reservation, asset_visual_variant, media_object;' > "$root/before-checksums.tsv"
date -Is > "$root/cleanup-started"
else
    date -Is > "$root/cleanup-resume-started"
fi
run_helper "$delete" 2>&1 | tee "$root/$log"
mysql --defaults-extra-file=/root/.my.cnf --batch ant_short_tv -e \
    'CHECKSUM TABLE ai_video_task, ai_video_result, free_creation, ai_point_reservation, asset_visual_variant, media_object;' > "$root/after-checksums.tsv"
diff -u "$root/before-checksums.tsv" "$root/after-checksums.tsv"
printf '%s\n' 'BUSINESS_TABLE_CHECKSUMS_UNCHANGED'
systemctl start antv
trap - EXIT
systemctl is-active antv

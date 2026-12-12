#!/usr/bin/env bash
set -euo pipefail
umask 077
previous=/opt/antv/releases/team-project-access-20261130
candidate=/opt/antv/releases/tail2s-20261130-39d52278
backup=/opt/antv/backups/pre-tail2s-final-20261130-ym7goD
test "$(readlink -f /opt/antv/current)" = "$previous"
test "$(sha256sum "$candidate/backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar" | cut -d' ' -f1)" = 39d5227885f9f9e5ced2f62c515f7b771b8c550e7f7808245792433e56fcdd96
sha256sum -c "$backup/SHA256SUMS"
test "$(mysql -NBe "select count(*) from ant_short_tv.ai_execution_task where status in ('PENDING','RUNNING','WAITING_EXTERNAL')")" = 0
test -f "$candidate/frontend/dist/umi.e5482c4a.js"
test ! -e "$candidate/backend/application.properties"
install -d -o antv -g antv -m 700 /var/lib/antv/tail-clips
printf '%s\n' \
    'ai.video-continuation.enabled=true' \
    'ai.video-continuation.ffmpeg=/opt/antv/tools/ffmpeg-8.1-84b4e388/bin/ffmpeg' \
    'ai.video-continuation.ffprobe=/opt/antv/tools/ffmpeg-8.1-84b4e388/bin/ffprobe' \
    'ai.video-continuation.temp-directory=/var/lib/antv/tail-clips' \
    > "$candidate/backend/application.properties"
chown antv:antv "$candidate/backend/application.properties"
chmod 600 "$candidate/backend/application.properties"
rollback() {
    trap - ERR
    ln -sfn "$previous" /opt/antv/current
    systemctl restart antv
    printf '%s\n' 'TAIL_RELEASE_ROLLED_BACK; incremental tables retained'
}
trap rollback ERR
ln -sfn "$candidate" /opt/antv/current
systemctl restart antv
healthy=false
for attempt in $(seq 1 30); do
    if curl -fsS --max-time 3 http://127.0.0.1:8080/actuator/health | grep -q '"status":"UP"'; then
        healthy=true
        break
    fi
    sleep 2
done
test "$healthy" = true
test "$(mysql -NBe 'select max(cast(version as unsigned)) from ant_short_tv.flyway_schema_history where success=1')" = 186
curl -fsS --max-time 10 https://aigc.h-xz.cn/ | grep -q 'umi.e5482c4a.js'
trap - ERR
printf '%s\n' 'TAIL_RELEASE_HEALTHY'
readlink -f /opt/antv/current

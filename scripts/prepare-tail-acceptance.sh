#!/usr/bin/env bash
set -euo pipefail
umask 077
root=/opt/antv/tail-acceptance
test -d "$root/skills"
test -f "$root/launcher.jar"
test ! -e "$root/application.properties"
test "$(mysql -NBe "SELECT count(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='antv_tail_acceptance_20261130'")" = 0
test "$(mysql -NBe "SELECT count(*) FROM mysql.user WHERE user='tail_acceptance'")" = 0
password=$(openssl rand -hex 24)
printf "CREATE USER 'tail_acceptance'@'127.0.0.1' IDENTIFIED BY '%s'; GRANT ALL PRIVILEGES ON antv_tail_acceptance_20261130.* TO 'tail_acceptance'@'127.0.0.1';\n" "$password" | mysql
{
    printf '%s\n' 'spring.datasource.url=jdbc:mysql://127.0.0.1:3306/antv_tail_acceptance_20261130'
    printf '%s\n' 'spring.datasource.username=tail_acceptance'
    printf 'spring.datasource.password=%s\n' "$password"
    printf '%s\n' 'ai.workflow-agent.skill-root=/opt/antv/tail-acceptance/skills'
    printf '%s\n' 'ai.video-continuation.enabled=true'
    printf '%s\n' 'ai.video-continuation.ffmpeg=/opt/antv/tools/ffmpeg-8.1-84b4e388/bin/ffmpeg'
    printf '%s\n' 'ai.video-continuation.ffprobe=/opt/antv/tools/ffmpeg-8.1-84b4e388/bin/ffprobe'
    printf '%s\n' 'ai.video-continuation.temp-directory=/opt/antv/tail-acceptance/tmp'
    printf '%s\n' 'commercial.wechat.enabled=false' 'auth.session.cookie-secure=false'
} > "$root/application.properties"
unset password
chown antv:antv "$root/application.properties"
chmod 600 "$root/application.properties"
printf '%s\n' 'TAIL_ACCEPTANCE_CONFIG_READY'

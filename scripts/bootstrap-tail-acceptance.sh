#!/usr/bin/env bash
set -euo pipefail
umask 077
root=/opt/antv/tail-acceptance
test -f "$root/application.properties"
if ! grep -q '^TAIL_ACCEPTANCE_PASSWORD=' "$root/application.properties"; then
    printf 'TAIL_ACCEPTANCE_PASSWORD=%s\n' "$(openssl rand -hex 18)" >> "$root/application.properties"
fi
install -o antv -g antv -m 600 /opt/antv/backups/pre-tail2s-20261130-dDw4zz/tail-acceptance-launcher.jar "$root/launcher.jar"
printf 'bootstrap\nstop\n' | systemd-run --unit=antv-tail-bootstrap --pipe --wait --collect \
    --property=User=antv --property=Group=antv --property=WorkingDirectory="$root" \
    --property=EnvironmentFile=/opt/antv/shared/env --property=RuntimeMaxSec=120 \
    /usr/bin/java -Xmx512m -Dtail.acceptance.console=true \
    -Dloader.path="$root/launcher.jar" -Dloader.main=TailAcceptanceLauncher \
    -cp /opt/antv/releases/tail2s-20261130-39d52278/backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar \
    org.springframework.boot.loader.launch.PropertiesLauncher \
    --spring.config.additional-location="file:$root/application.properties"

# PNG Display Processing Release

- Date: 2026-12-07 (Asia/Shanghai).
- Host: 106.52.2.124, service: antv.
- Release: `/opt/antv/releases/png-display-20261207`.
- Previous / rollback release: `/opt/antv/releases/sand-magi2-r3-20261207`.
- Base SHA-256: `26a7be74dd546396bfbb8492cabddd0f51bfe5decb48016fe144166ed0223674`.
- Released SHA-256: `e95c44a6cdedd9ee35f1a2205b7cae270e985887febbe34a18ada19cb69d6edf`.

## Scope

PNG display renditions now use `imageMogr2/format/png` without `imageSlim`.
Other image formats converted to PNG use the same rule. JPEG/GIF display rules
and independent thumbnail rules are unchanged. Original objects, immutable display
keys, frontend, bucket configuration and database schema are unchanged.

The release was assembled from the live backend JAR, not a full source rebuild.
Only `BOOT-INF/classes/com/antshorttv/storage/ImageDisplayRenditionPlanner.class`
changed; all other entry contents and entry names were compared unchanged.
Related local test expectations were updated but not executed.

## Deployment Verification

The backend was restarted after an atomic current-link switch. Server-local
`http://127.0.0.1:8080/actuator/health` returned `UP`.
Remote receipt: `/opt/antv/png-display-stage-20261207/receipt.json`.

Per user instruction, business tests and acceptance are left to the user.
No historical cover retry, cloud processing submission or business-data repair
was performed. Existing failed covers require a user-triggered retry.

## Rollback

Application-only rollback, with no schema change in this release:

```sh
ln -sfnT /opt/antv/releases/sand-magi2-r3-20261207 /opt/antv/current
systemctl restart antv
```

Only use this rollback while the PNG release is still current; do not overwrite
a subsequent release. Rollback does not undo already generated display objects.

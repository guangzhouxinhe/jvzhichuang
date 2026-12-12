# Team Project Access Release

- Released: 2026-11-30 11:29 Asia/Shanghai.
- Host: 106.52.2.124; service: antv.
- Current: /opt/antv/releases/team-project-access-20261130.
- Previous: /opt/antv/releases/skill-0fcaa74-ui176eab06.
- Backup: /opt/antv/backups/team-project-access-20261130.
- Base JAR SHA256: 0921918862fed737e8ae8b04075a90b21999ebc2c37b97e7c675c444971142ec.
- Released JAR SHA256: bc5be51b152b582f7600846e90db9d64f130578244bf855865aacb0d9e765629.

Only six classes were replaced in the actual production JAR, compiled with
Java 17 against its own dependencies: RbacPermissionService,
ProjectAccessResolver, ProductionTaskService, ReviewProjectMapper,
ReviewReadService, VideoDecompositionService. All other archive entries
were verified unchanged. Unrelated local prompt optimization changes were
excluded from the isolated ProductionTaskService source copy.

No new migration or frontend artifact was deployed. The frontend symlink
still targets the previous frontend. Its recursive SHA256 manifest digest
before and after was 85131a80cddb1230c4df3a6cc8b199a34ae51f709d8b81bb7259ad282f4f0cfa.

Checks: systemctl active; localhost health HTTP 200 with UP; public HTTPS
HTTP 200; successful application startup; no ERROR/Exception in inspected
startup logs. Logged-in new-member browser acceptance remains pending.
Existing menu-to-operation rules are unchanged: PROJECTS includes edit/delete.

Rollback: atomically repoint /opt/antv/current to the previous release above,
restart antv, then verify health. The previous release and original JAR remain
intact. No database rollback is needed for this class-only patch.

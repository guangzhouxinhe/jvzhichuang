# Ant Short TV Deployment Runbook

This runbook deploys the frontend and backend together to the Ant Short TV
internal-test host. It uses versioned releases and an atomic `current` symlink
so the previous release remains available for rollback.

## Prerequisites

- Build from a clean checkout of the exact commit pushed to the designated GitHub release branch. Verify the branch and SHA; do not assume `master`.
- Use SSH key authentication or an interactive SSH password. Do not store host
  credentials, API keys, or database passwords in this repository.
- Confirm the server has space for a new backend JAR, frontend bundle, and at
  least one retained release.

## 防覆盖检查

本节是所有发布和回滚的统一操作要求。下方命令仅为分步示例，不能单独执行切换命令。统一部署脚本尚未覆盖这些检查时，由发布者逐项核对并记录证据；无法核实的项目必须阻止切换。

1. **构建前记录线上基线。** 用 `readlink -f /opt/antv/current` 确认前端目录，从实际 HTML 入口追踪当前 JS、CSS 及相关分包。用 `systemctl show antv -p MainPID --value` 获取后端 PID，核对 `/proc/<PID>/cwd` 与正在使用的 JAR。分别记录前后端发布目录、Git 提交、产物 SHA-256 和线上补丁。不能根据目录中仍保留的旧文件判断当前版本。
2. **核对候选版本。** 对每个要替换的组件执行 `git merge-base --is-ancestor <线上提交> <候选提交>` 并审查 `git diff <线上提交> <候选提交>`。祖先检查失败、提交未知或线上存在额外补丁时，先从发布记录和实际产物还原差异，补齐源码并建立可追溯的基线。禁止跳过缺失的修复。计划内撤销须明确记录范围和原因。
3. **从已推送提交构建。** 确认 GitHub 上的目标提交，使用干净检出，检查新增文件是否已跟踪。仅发布前端时保留实际运行的后端，反之亦然。不得用本地旧包替换未改动的组件。
4. **验证候选产物。** 运行受影响功能的自动回归检查，缺少自动化覆盖时补充可复核的人工验证。例如发布分镜或全局主题时，检查“剧本原文”悬停、聚焦及移开鼠标后的可读性，检查“选择音色”“取消”的默认、悬停、键盘聚焦和禁用状态，并确认参考音频选择和时长显示仍正常。
5. **持锁复查并切换。** 所有入口共用发布锁。兼容现有脚本时，在 `/opt/antv` 下按 `deploy.lock`、`.deployment.lock`、`deployment.lock`、`release.lock` 顺序取得全部排他锁。持锁期间重读第 1 步的前后端基线；取锁失败或基线变化立即停止，不得只更新预期版本号后重试。整合新差异、重新构建并验证后再发布。仅在独立新目录准备产物，保留上一版，原子切换 `current`。
6. **核验并记录。** 每次在发布目录记录 `release-receipt.json`：发布时间、前后端来源提交、上一版本、变更范围、产物哈希、回归结果和回滚路径。更新静态资源文件名及引用它们的 HTML，确保旧缓存校验值能取回新版入口。从公网核对入口和实际加载资源的哈希，复查关键交互。失败时先确认线上仍是本次发布，再按回滚章节处理，避免覆盖他人的后续发布。

## SSH Key Access

Use a dedicated ED25519 key for deployment rather than a personal or GitHub
key. Never commit the private key, add it to a release archive, or copy it to
the server.

Generate the key on the deployment workstation if one does not already exist:

```powershell
ssh-keygen -t ed25519 -f "$env:USERPROFILE\.ssh\antv_prod_ed25519" -C "antv-production-deploy"
```

An administrator must add the generated `.pub` file to the target deployment
user's `~/.ssh/authorized_keys`. On the server, logged in as that user:

```bash
install -d -m 700 ~/.ssh
printf '%s\n' '<public-key-from-antv_prod_ed25519.pub>' >> ~/.ssh/authorized_keys
chmod 600 ~/.ssh/authorized_keys
```

Configure a local SSH alias in `~/.ssh/config`; substitute the production host
when it changes, but keep the deploy user and dedicated key explicit:

```sshconfig
Host antv-prod
  HostName 43.138.147.3
  User ubuntu
  IdentityFile ~/.ssh/antv_prod_ed25519
  IdentitiesOnly yes
```

Verify key-only access before building or uploading any release:

```powershell
ssh -o BatchMode=yes antv-prod "hostname && whoami && readlink -f /opt/antv/current"
```

The command must succeed without a password prompt. The deployment user needs
passwordless `sudo` only for creating release directories, updating the
`current` symlink, and restarting `antv.service`.

## Build and Verify

Run the focused billing and commercial tests before deployment, then build both
artifacts:

```powershell
cd frontend
npm test -- src/pages/ai-service-management/billing/index.test.tsx src/pages/commercial/index.test.tsx src/pages/commercial-management/packages/index.test.tsx src/pages/commercial-management/packages/service.test.ts
npm run build

cd ..\backend
mvn -q -DskipTests package
```

Verify the backend artifact is an executable Spring Boot JAR before upload:

```powershell
jar tf backend/target/ant-short-tv-backend-0.1.0-SNAPSHOT.jar | Select-String 'BOOT-INF/classes'
```

The command must return `BOOT-INF/classes`; a plain JAR cannot be started by
`java -jar` and must not be deployed.

If a local backend is running from `backend/target`, package from a temporary
copy of `backend` that excludes `target`; Spring Boot otherwise cannot replace
the running JAR on Windows.

## Release Layout

The host uses this layout:

```text
/opt/antv/releases/<timestamp>-<commit>/backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar
/opt/antv/releases/<timestamp>-<commit>/backend/env -> /opt/antv/shared/env
/opt/antv/releases/<timestamp>-<commit>/frontend/dist/
/opt/antv/shared/workflow-skills/<skill-code>/SKILL.md
/opt/antv/shared/review-exports/
/opt/antv/current -> /opt/antv/releases/<timestamp>-<commit>
```

`antv.service` starts the backend JAR from `/opt/antv/current/backend`; Nginx
serves `/opt/antv/current/frontend/dist` and proxies `/api/` to `127.0.0.1:8080`.

### Persistent Workflow Skill storage

Agent 管理loads Skill 管理from a writable filesystem root. Production must set
the following absolute path in `/opt/antv/shared/env`; the application refuses
to start with a relative path under the `prod` or `production` profile and also
checks writable atomic replacement during startup.

```dotenv
AI_WORKFLOW_SKILL_ROOT=/opt/antv/shared/workflow-skills
```

Create the directory once with ownership matching `User=` in `antv.service`.
Do not place the root below `/opt/antv/releases` and do not copy release-bundled
sample Skills over it.

```bash
sudo install -d -m 750 -o <service-user> -g <service-group> /opt/antv/shared/workflow-skills
sudo -u <service-user> test -r /opt/antv/shared/workflow-skills
sudo -u <service-user> test -w /opt/antv/shared/workflow-skills
```

Review exports also need a writable path outside the immutable release tree.
Set the following value in `/opt/antv/shared/env` and create the directory once:

```dotenv
REVIEW_EXPORT_ROOT=/opt/antv/shared/review-exports
```

```bash
sudo install -d -m 750 -o <service-user> -g <service-group> /opt/antv/shared/review-exports
sudo -u <service-user> test -w /opt/antv/shared/review-exports
```

Before every release, back up the Skill root together with the database backup.
Keep both artifacts under the same timestamp so Agent associations and Skill
files can be restored consistently.

```bash
backup=/opt/antv/backups/<timestamp>
sudo install -d -m 750 "$backup"
sudo tar -C /opt/antv/shared -czf "$backup/workflow-skills.tar.gz" workflow-skills
# Create and verify the matching MySQL backup using the production database procedure.
sudo tar -tzf "$backup/workflow-skills.tar.gz" >/dev/null
```

## Deploy

Set a release name from the current pushed commit, archive the frontend, and
upload both artifacts into a release-specific temporary directory. Do not reuse
another release's temporary directory.

```powershell
$release = "$(Get-Date -Format yyyyMMddHHmm)-$(git rev-parse --short HEAD)"
$frontendArchive = ".temp\$release-frontend.tar.gz"
tar -czf $frontendArchive -C frontend dist
ssh antv-prod "mkdir -p /tmp/$release"
scp $frontendArchive backend\target\ant-short-tv-backend-0.1.0-SNAPSHOT.jar "antv-prod:/tmp/$release/"
```

Verify that local and remote SHA-256 hashes match before changing any release
link. A mismatch requires deleting only that release-specific temporary
directory and uploading again.

```powershell
Get-FileHash $frontendArchive,backend\target\ant-short-tv-backend-0.1.0-SNAPSHOT.jar -Algorithm SHA256
ssh antv-prod "sha256sum /tmp/$release/*"
```

Install the verified files, retain the existing release for rollback, link the
existing shared runtime environment, then atomically update `current` and
restart the backend. The frontend archive contains a top-level `dist`
directory, so extraction must target `frontend` rather than `frontend/dist`.

```bash
release=/opt/antv/releases/<timestamp>-<commit>
tmp=/tmp/<timestamp>-<commit>
sudo install -d -m 755 "$release/backend" "$release/frontend"
sudo install -m 644 "$tmp/ant-short-tv-backend-0.1.0-SNAPSHOT.jar" "$release/backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar"
sudo tar -xzf "$tmp/<timestamp>-<commit>-frontend.tar.gz" -C "$release/frontend"
sudo ln -s /opt/antv/shared/env "$release/backend/env"
test -f "$release/frontend/dist/index.html"
sudo ln -sfnT "$release" /opt/antv/current
sudo systemctl restart antv.service
```

## Post-Deploy Checks

On first deployment of Agent 管理/Skill 管理, keep traffic controlled while the
backend starts. Flyway must apply V70 before V71: V70 creates independent Agent,
association, run/audit, and permission structures; V71 creates episode script
versions used by `save_episode_script`. Do not manually run either migration
out of order. Confirm Flyway reaches V71 before deploying the matching frontend.

```bash
systemctl is-active antv.service
readlink -f /opt/antv/current
curl -sS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/api/currentUser
curl -k -sS -o /dev/null -w '%{http_code}\n' https://antv.aixmax.cn/
curl -k -sS -D - https://antv.aixmax.cn/api/auth/bootstrap | sed -n '1,20p'
test -d /opt/antv/shared/workflow-skills
sudo -u <service-user> test -w /opt/antv/shared/workflow-skills
```

Expected results are `active`, the new release path, `401` for the protected
current-user API without a token, and `200` for the frontend homepage. The
bootstrap response must declare `application/json;charset=UTF-8` and preserve
Chinese error text. If `/actuator/health` is not exposed, do not treat its 404
as a deployment failure; use the service state and protected API response as
the backend checks.

After signing in as a platform administrator, perform this Agent 管理 smoke
test before reopening normal traffic:

1. Confirm model management exposes Agent 管理 and Skill 管理 using their independent permissions.
2. Create a Skill with a unique code and valid complete `SKILL.md`; edit its body
   and verify the next detail read returns the new revision without a restart.
3. Create an enabled Agent using a real enabled text model, associate that Skill,
   and allow `read_project_context`, `read_episode_script`,
   `validate_screenplay_format`, and `save_episode_script` as needed.
4. Run the Agent test drawer against a dedicated smoke-test project/episode.
   Verify the step timeline contains linked model calls, allowed tools only,
   redacted inputs/results, and a final output.
5. For a save test, verify a new `script_episode_version` row becomes current,
   the prior version remains queryable, and the Agent run finishes `SUCCESS`.
6. Confirm retired Agent/Skill and aggregate workspace routes are absent; verify the current Agent analysis and Markdown review flows.

## Rollback

AI workflows and business schedulers have no rollout enable switches. Cache metrics remain available. The remove-legacy-ai-workflow-paths migration retires old definitions, candidate protocols, and compatibility columns.

After that destructive development migration, reverting only the application is unsafe. Stop writers and restore the matching pre-migration database and Skill snapshot before starting an older binary. Use the dedicated cleanup manifest for retained accounting evidence and exact data scope.

After restoring the matching database and Skill snapshot when crossing V114/V115,
point `current` back to the preceding release and restart the backend:

```bash
sudo ln -sfnT /opt/antv/releases/<previous-release> /opt/antv/current
sudo systemctl restart antv.service
```

For application-only rollback within the same compatible schema, restore snapshots
only if configuration or Skill data was corrupted. Stop writes first, restore both
from the same timestamp, verify Agent-to-Skill references, then restart. Never delete the V70
or V71 tables as part of routine application rollback, and never replace the
shared Skill root with files from an older release directory.

Do not delete the failed release until the rollback is verified. Retain the
current release and at least one prior release; remove older releases only
after checking disk capacity and confirming they are not the rollback target.

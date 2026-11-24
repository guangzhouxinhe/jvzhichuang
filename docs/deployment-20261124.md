# 2026-11-24 内测部署记录

## 发布结果

- 地址：http://106.52.2.124 ，暂用 HTTP/IP。
- 来源：`feat/internal-operation-phase-one`，构建基线 `d67a626`。
- 发布目录：`/opt/antv/releases/20261124-d67a626`，`/opt/antv/current` 指向该目录。
- Java：Tencent Kona 17.0.21；数据库：本机 MySQL 8.4.13。
- Flyway：172 个迁移成功，当前版本 178，失败记录 0。现有 Flyway 对 MySQL 8.4 有版本兼容性提示，本次首次迁移及重启校验成功。
- 独立 systemd 服务：`antv.service`，用户 antv，开启开机启动，失败自动重启。
- 独立 Nginx 文件：`/etc/nginx/conf.d/antv-ip.conf`，代理 `/api/` 和 `/materials/`；CI 回调不记录访问日志，避免记录校验参数。
- 既有 `ai.h-xz.cn` 与 `new.h-xz.cn` 配置未改动，其 HTTP 跳转分别返回 301、308。

## 配置与凭据

- 服务器配置位于 `/opt/antv/shared/env`，权限 640，root:antv；不纳入 Git。
- COS：`jvzhichuang-1300885142`，`ap-guangzhou`，直接 COS 签名模式，使用 CVM 实例角色。
- 内测模式开启；短信注册、微信和在线支付关闭；AI mock 关闭。
- 初始管理员手机号为 `13900000001`；密码仅保存在服务器 `/root/antv-initial-admin.txt` 并交付负责人，不写入本记录。
- 初始化成功后已移除运行配置中的初始密码，并验证重启后原账号仍能登录。
- MySQL root 使用随机密码，凭据仅存 `/root/.my.cnf`（600）；应用用户仅授权业务库。
- MySQL 3306/33060 和 Java 8080 均仅监听 loopback。

## 验证证据

- 本机经公网访问首页 HTTP 200，能力接口 HTTP 200，三个外部能力均为 false。
- 后端管理员登录成功，返回两枚 Cookie；带会话的团队查询成功。
- 移除初始化密码、重启后，经 Nginx 再次登录成功。
- `antv`、`nginx`、`mysqld` 均为 active，Nginx 配置校验通过。
- 首次数据库快照：`/opt/antv/backups/initial-20261124.sql.gz`，权限 600。此文件是初始快照，不代表已经建立定期备份或完成恢复演练。

## 制品 SHA256

上传前后校验一致：

| 文件 | SHA256 |
| --- | --- |
| ant-short-tv-backend-0.1.0-SNAPSHOT.jar | 3c443b71dbd74a837f0bc33f4007003f409e3945bf26bee9d23529305b059b10 |
| antv-d67a626-frontend.tar.gz | 667d32703aadc6448b901d80b6b01801372437d7809c6a9576fdc3b98dd56e7c |
| antv-d67a626-skills.tar.gz | b3d75c2a1cc7dd31fd6fd38b42f0c2133d5cd525ae34494fe3a827c59e01ef8c |

## 尚待验收

- 浏览器完整操作、认证器绑定、套餐和积分包配置/发放。
- COS 上传、跨域、签名下载、视频 Range 与续签、万象任务和真实回调。
- 真实 AI 供应商密钥、模型和计费配置，以及生成/结算流程。
- 定期数据库备份、恢复演练；正式使用前配置域名和 HTTPS。

## 运维与回退

- 状态：`systemctl status antv`；日志：`journalctl -u antv`。
- 变更配置后：`systemctl restart antv`。配置文件内含密钥，不应直接粘贴日志。
- 首次发布尚无上一版服务器制品；需撤下时停止 antv，并将 `antv-ip.conf` 移出 Nginx conf.d，执行 `nginx -t` 成功后 reload。保留数据库、共享配置和发布目录供排查。
- 后续应用回退使用独立 release 目录切换 current 并重启；数据库回退必须另外评估迁移兼容性，不能仅切换 JAR。
- 本次不修改业务源文件、CLAUDE.md 或 CODE_OF_CONDUCT.md；仅新增本记录。服务器新增配置均注明用途。

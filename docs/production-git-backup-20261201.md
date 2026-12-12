# 线上部署制品 Git 备份记录

日期：2026-12-01（Asia/Shanghai）。

## 已完成

- 实测线上发布目录：`/opt/antv/releases/tail-ref-20261201-102507`。
- 创建备份前后服务 `antv` 均为 active，current 未切换，无重启。
- 服务器归档：`/opt/antv/backups/git-artifact-20261201-2V3AiC/runtime.tar.gz`。
- 归档包含实际后端 JAR 与 frontend/dist（283 个前端文件）。
- 外置 application.properties 单独保存在同一服务器备份目录，权限 600，未下载或提交 Git。
- 独立本地 Git 仓库：`.temp/production-git-backup-20261201-2V3AiC`。
- Git 分支：`backup/production-20261201`。
- Git 提交：`4fcb73b`。
- Git 标签：`baseline/production-20261201-tail-ref`。
- 服务器 gzip 检查、本地 tar 目录检查、两端 SHA-256 对比与 `git fsck --full` 均通过；备份仓库工作区干净。

归档 SHA-256：`eee68cd44bfe5bad264d23348377e26edd3cd60d7f2e76bd94b3b127ea7b7a56`。

后端 JAR SHA-256：`bb38143bf8181df42f7fa5260da531bf2d14caa2ec5e25507a1b5f4430d344d9`。

## 边界与保管

这是部署制品 Git 快照，不是线上源码恢复点，也不证明可从本地源码重建该版本。
未备份数据库、共享环境变量、共享 Skills、用户素材和系统服务配置，不属于完整灾备。
未执行线上恢复演练。恢复时需确认配置、共享 Skills 与数据库兼容，解包至新发布目录，获授权后才切换服务。

独立仓库没有配置远程，也没有推送。JAR 内置配置与前端资源未经完整敏感信息审计，按私密制品保管，不可直接公开。
用户提供的密码未写入文件或 Git。主项目原有分支、暂存区及业务代码未因备份而修改。

**不要清理 `.temp/production-git-backup-20261201-2V3AiC`；其中包含本地备份及独立 Git 历史。**
服务器还保留独立归档，可在本地文件遗失时重新下载并验证上述摘要。

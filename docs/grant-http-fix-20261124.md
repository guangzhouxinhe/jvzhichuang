# 人工发放 HTTP 卡住修复（2026-11-24）

根因：HTTP IP 环境 crypto.randomUUID 不可用；原提交逻辑在 try/finally 之外生成编号，导致抛错后 busy/submitting 永不复位。检查时发放及积分流水0，无活动数据库事务等待。

新增 requestId.ts，使用 getRandomValues 兼容生成 UUID v4；原弹窗最小接入，并将编号生成纳入 try/finally，保留失败重试的幂等编号。新增辅助函数测试及提交前异常恢复测试。

验证：7项测试通过；Biome/TypeScript、antd检查通过（原有告警）；生产构建通过。沙箱限制导致首次antd配置目录及构建失败，授权重跑通过。

发布：仅前端，/opt/antv/releases/20261124-grant-http-frontend；原dist保留于 /opt/antv/current/frontend/dist-before-grant-http，当前dist符号链接到新目录。保留旧哈希资源以兼容已打开页面。后端仍ee9fa8a，未重启或变更数据库。公网入口引用umi.df3bca47.js，租户chunk 233cdf49返回200且包含兼容逻辑。未代替用户提交真实发放。

回退：将前端dist链接指回保留的dist-before-grant-http目录；不回滚数据库。

A: frontend/src/utils/requestId.ts、requestId.test.ts、本文件。
M: frontend/src/pages/commercial-management/tenants/GrantPackageModal.tsx、GrantPackageModal.test.tsx。
D: 无。规范文件未改。

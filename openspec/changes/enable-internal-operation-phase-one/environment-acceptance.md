# 真实环境验收前置条件核查（2026-11-23）

核查提交：e70e6f0。只检查存在性，不读取或记录密钥值。

## 当前可确认的缺口

- 项目根目录 `env` 与 `backend/env` 均不存在。
- 当前进程环境没有 MYSQL_URL、MYSQL_USERNAME、MYSQL_PASSWORD、AI_SECRET_KEY、AUTH_TOKEN_PEPPER、OBJECT_STORAGE_BUCKET、OBJECT_STORAGE_REGION、OBJECT_STORAGE_CI_CALLBACK_URL、OBJECT_STORAGE_CI_CALLBACK_SECRET。
- 本机未检测到 3306/8080/8000 的监听服务；PATH 未发现 mysql/docker。此结果不能排除远程数据库或其他端口服务，但目前未指定可用目标。
- 未提供独立测试 MySQL、附加 CAM 实例角色的测试 CVM、私有测试桶/CORS、CI 公网回调及可运行的供应商/模型/价格/套餐数据。
- 仓库旧部署手册中的生产主机与旧上线记录不作为本次默认测试目标，未连接或修改。

因此暂不能执行真实浏览器开户到媒体闭环、云端 Range/HEAD/CI、实际 AI 扣费和配置恢复运行验收。可在受保护的测试环境或 Git 忽略的 env 配置这些值；不要在聊天、提交或报告中提供明文密钥。

## 继续验收需要的环境信息

1. 确认独立测试环境的位置和访问方式，数据库可用于 Flyway 迁移及测试数据写入。
2. 在该环境配置运行手册列出的必需变量，保持桶私有，使用 CAM 实例角色。COS 当前模式不能在普通工作站仅填一组无期限信息的临时密钥就替代实例角色。
3. 提供测试应用 HTTPS 地址、CI 回调地址和允许浏览器访问的桶 CORS；配置测试供应商账号、模型价格、可赠送套餐。
4. 确认所选实际 AI 任务种类及测试额度；生成任务将消耗真实供应商额度。
5. 明确新环境还是已有数据迁移；后者另外核对在途支付、历史 URL 和旧 CI 密钥。

本记录不声称环境已配置或功能已可发布。完整步骤见 docs/internal-operation-runbook.md。

## 活跃 OpenSpec 重叠核查

基线 56152b5，实施分支 feat/internal-operation-phase-one。已浏览其他活跃提案的范围；未修改这些提案或代替其验收。

- redesign-recharge-purchase-layout：同一充值入口；内部模式通过能力和路由关闭，保留原购买 UI 与外部模式行为。
- responses-image-storage：描述历史 MinIO 图片存储；当前真实实现为 COS/CI，不重新引入 MinIO，不按旧提案替换存储架构。
- add-video-audio-extraction、redesign-seedance-multimodal-video-generation、add-seedance-avatar-recovery-and-capacity：依赖模型/浏览器媒体 URL；保留 key 与输入契约，实际异步读取窗口仍需供应商验收。
- add-production-task-center、enrich-production-task-details：消费结果媒体地址；共享授权出口保持既有数据契约，不重写任务中心。
- add-platform-operations-monitoring：共享应用配置，但本次不更改采集/告警逻辑。
- 其余资产归一、道具精简、资产提取 Skill、分镜验证/绑定、租户 Skill/统一 Skill 提案与开户/模式开关无直接实现冲突；保留它们的权限和任务流程。

上述是源码/提案范围核查，不是对所有其他变更的功能验收。

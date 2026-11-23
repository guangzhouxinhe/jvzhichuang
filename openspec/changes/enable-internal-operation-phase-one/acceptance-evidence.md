# 第一阶段验收证据索引

审计日期：2026-11-23。当前实现基准：5c107e1。此索引整理已有证据，不代表真实环境验收完成。

## 提交与文件清单

各提交正文包含实际 A/M/D、用途、检查和回滚条件；实施日志提供批次记录。按时间顺序：

| 提交 | 内容 |
|---|---|
| 7aeab8c | 内部模式短信/注册解耦 |
| 9cc3af8 | 单实例首次管理员三态 |
| 058629b | 管理员开户、可选团队、人工邀请 |
| 7d97c44 | 密码重置及会话撤销 |
| 3457fa7 | 外部交易与微信限制、保留管理员额度 |
| dcb3a6c | CI 独立密钥及旧任务重试兼容 |
| fd83e12 | COS 直连、实际期限及历史项目 URL |
| 61a1265 | 运行手册与前后端构建记录 |
| e70e6f0 | 并发开户/跨团队隔离及隔离 revert 演练 |
| 5c107e1 | 真实环境缺口与活跃提案重叠核查 |

`git show --format=full <commit>` 查看每批正文及差异；`git diff --name-status 56152b5 HEAD` 查看累计文件变更。所有停用实现保留，未改生成 API 服务目录、CLAUDE.md 或 CODE_OF_CONDUCT.md。

## 本地可证明的行为

- InternalRegistrationTest、RegistrationSmsConfigurationTest：内部无短信配置启动、直接注册/验证码拒绝、外部模式校验。
- InitialAdministratorBootstrapTest：首次三态、重复启动与失败回滚。
- AccountProvisioningControllerTest：最终 8 项，账号默认无团队、可选团队 OWNER、失败回滚、重复/并发手机号、CSRF/权限、原管理员会话、旧邀请接受和跨团队成员拒绝。
- AccountPasswordResetTest：3 项，旧密码/会话失效、新密码登录、越权/CSRF/审计失败回滚。
- 前端开户/重置/邀请/登录与原页面回归：详见实施日志，不将各轮重叠结果累加。
- InternalExternalOperationsTest：4 项，跨安全链关闭外部操作、配置冲突、保留赠送查询；端点详表单独维护。
- AuthenticatorTotpTest + AdminTenantGrantControllerTest：最近 17 项通过。覆盖绑定密码/动态码、过期、重放/锁定、权限/CSRF、幂等、并发与回滚。GrantPackageModal.test.tsx 4 项通过，包含必须先绑定、商品选择、网络重试请求标识和校验。该 UI/API 自动化不等于真实浏览器赠送验收。
- AiPointSettlementServiceTest、AiVideoBillingTest、CommercialSubscriptionGrantLoopTest、PointAccountingAccountTest：本地预扣/结算/退款/发放/并发回归通过，不等于实际供应商计费。
- COS 存储扩展测试 51 项，初始化/媒体权限 25 项，剧库/CI 41 项，封面/解析 30 项，存在重叠。固定快照真实 SDK 离线签名、返回期限、刷新、批量、重复读取和初始化均有测试。
- CosInternalStartupTest：实际 Spring Bean 图在无 CDN/SMS 凭据时启动，CI 使用测试 secret；不访问真实元数据。
- `npm run lint`、`npx antd lint ./src`、生产 `npm run build` 通过。既存 14 个 Biome warning、4 个 info 和 9 个 antd usage 提示保留。
- Maven package -DskipTests 成功，JAR 包含 BOOT-INF 应用入口。打包跳过测试与此前已运行的分项测试分别记录。
- 隔离副本逆序 revert 61a1265 至 7aeab8c，无冲突且最终文件树等于 56152b5；未修改业务数据、当前分支和部署环境。

## 仍缺失的证明

| 任务 | 剩余证据 |
|---|---|
| 0.2 | 工具、依赖和当前构建已可用；原始基线后端打包与 CDN 授权测试已在隔离副本通过；属于事后补测，原始前端未补测，不能伪称实施前已执行 |
| 0.3、0.5 | 独立 MySQL、CAM 实例、私有桶/CORS、CI 公网回调和供应商配置；真实期限/模型读取窗口 |
| 2.2 | 旧环境在途支付收尾；新环境需明确记录不适用 |
| 2.4 | 自动化 UI/API 已覆盖；真实浏览器认证器和赠送流程待运行环境 |
| 3.1 | 源码调用者/无环启动已核对；实际历史数据库 URL 盘点缺失 |
| 3.3、3.5、3.6 | 本地签名/授权/兼容已覆盖；真实 COS Range/HEAD、外部模型访问、配置切回和旧数据项待验 |
| 4.2、4.3 | 真实浏览器全链路、实际 AI 任务及账本费用 |
| 4.5 | 代码 revert 已演练，真实配置恢复后的运行检查未执行 |
| 4.6 | 批次文件和提交已汇总，最终完整验收交付仍待上述条件 |
| 4.7 | 旧交易、旧 URL 和旧 CI 任务在实际迁移环境的验证 |

环境缺口见 environment-acceptance.md，操作见 docs/internal-operation-runbook.md。真实配置未提供前，目标保持未完成；不把单元测试、H2、源码推断或旧环境记录作为真实闭环通过。

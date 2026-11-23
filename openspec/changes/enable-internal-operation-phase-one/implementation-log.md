# 实施记录

## 第一批：内部模式注册和短信解耦

- 分支：feat/internal-operation-phase-one；起点：56152b5。
- 优先新增文件，旧业务文件只做装配/路由/组件接入；不修改生成 API 文件，不删除业务文件。
- 默认 APP_INTERNAL_MODE=false。当前只实现注册能力，管理员开户、初始化、密码重置、微信/支付停用和 COS 切换未实现，不能将本批作为完整内部运营版本开启。

### A：新增业务和测试文件

- backend/src/main/java/com/antshorttv/auth/RegistrationSmsConfiguration.java：按模式创建原短信发送器或明确拒绝发送的实现；仅外部模式绑定和校验短信凭据。
- backend/src/main/java/com/antshorttv/internal/InternalRegistrationConfiguration.java：MVC 入口拦截公开注册和验证码，保留原 Controller/Service。
- backend/src/main/java/com/antshorttv/internal/RegistrationCapabilitiesController.java：匿名只读能力接口 /api/public/capabilities，目前仅返回 registrationEnabled。
- backend/src/test/java/com/antshorttv/auth/RegistrationSmsConfigurationTest.java：内部缺凭据、外部缺凭据和正常外部配置测试。
- backend/src/test/java/com/antshorttv/internal/InternalRegistrationTest.java：所有短信配置为空时的完整 Spring 上下文及真实安全链，验证 403 与能力接口。
- frontend/src/services/registration-capability.ts：局部能力查询 hook，未知状态关闭注册但不影响登录。
- frontend/src/services/registration-capability.test.tsx：后端能力、网络失败、畸形响应测试。
- frontend/src/components/RegistrationEntry/index.tsx：注册链接或管理员开户说明。
- frontend/src/wrappers/PublicRegistration.tsx：注册和注册结果页面直达保护；查询失败可返回登录或刷新重试。
- frontend/src/wrappers/PublicRegistration.test.tsx：路由保护、加载/失败状态及入口显示测试。

### M：必要的旧文件接入

- backend/src/main/java/com/antshorttv/AntShortTvApplication.java：移除无条件短信属性启用。若保留，新增配置不能阻止其非空校验。
- backend/src/main/java/com/antshorttv/auth/TencentCloudSmsSender.java：取消自动组件装配，改由新增配置创建；发送实现保持不变，原 Bean 名称保留。
- backend/src/main/resources/application.yml：映射 APP_INTERNAL_MODE，默认 false。
- env.example：说明模式配置和阶段启用限制，不添加真实凭据。
- frontend/config/routes.ts：挂载新增 wrapper，保护原注册与注册结果页面。
- frontend/src/pages/user/login/index.tsx：挂载新增注册入口组件；删除与密码登录实际行为不符的“未注册手机号将自动注册”文案。

### D：删除文件

无。

### 注释

新增配置/拦截/能力返回/hook/wrapper 均在关键行为处解释原因；旧 Application、发送器、路由和登录接入处说明条件装配或可用性边界。配置模板说明何时启用。

### 检查与环境

- Java 17.0.12 可从 PATH 使用；Maven 3.9.9 下载至已忽略的 .temp/tools。frontend npm ci 完成，无锁文件改动。
- 改动前 frontend lint/tsc 通过，14 个既有警告、4 个提示。后端最初测试缺旧 class，clean 后问题消失，无业务源码修复。
- AuthControllerTest 6 项通过，RegistrationSmsConfigurationTest 3 项通过。
- 新增前端 hook/wrapper 测试共 9 项通过；修改后 lint/tsc 通过。
- antd lint 返回成功，9 个既有告警均在未修改的 requestErrorConfig.ts。
- 内部集成测试首次运行 2 个接口正确 403、能力查询通过；断言误禁止安全链读取 Cookie，已移除该不恰当断言，最终结果见本次完成记录。
- 最终 InternalRegistrationTest 2 项通过；本批后端合计 11 项、前端 9 项通过。
- 未进行真实数据库/COS/短信联调、完整生产构建或浏览器验收；使用现有 H2 测试配置，不表示全部业务就绪。

### 回滚与下一步

本批没有数据库迁移、账号或额度写入。代码可单独 revert；保持默认外部模式时继续原注册行为。下一批新增管理员初始化和开户能力，真实部署前仍需数据库、加密密钥和对象存储配置。

## Git 清单说明

上述 A/M/D 针对业务和测试。本次同时首次纳入之前未提交的 .planning/ 与本 OpenSpec 目录文档，Git 中它们均为 A；提交正文按实际暂存路径逐一列明，不将文档的本轮修改误记成 Git 的 M。

## 第二小批：首次管理员初始化（任务 1.4）

前批提交：7aeab8c。本批从开户/邀请批次拆出初始化，不涉及前端接口契约；整体内部部署仍待后续功能和验收。

### 实际 A/M/D
- A backend/src/main/java/com/antshorttv/internal/InitialAdministratorBootstrap.java：内部模式三态初始化；复用注册校验、密码编码、Mapper、审计；run 事务覆盖账号和角色。
- A backend/src/test/java/com/antshorttv/internal/InitialAdministratorBootstrapTest.java：七项真实 H2 集成测试。
- M backend/src/main/java/com/antshorttv/platform/PlatformAdminBootstrap.java：六行内部模式守卫；必须在旧入口阻止启动/登录绕过，新增文件无法拦住原方法调用。
- M backend/src/test/java/com/antshorttv/internal/InternalRegistrationTest.java：清空初始化手机号，隔离注册测试与首次管理员初始化。
- M env.example：新增空白首次管理员手机号/密码及单实例、移除密码说明；不含真实凭据。
- M .planning/2026-11-23-phase-one-internal-operation/task_plan.md：第八阶段和下一项。
- M .planning/2026-11-23-phase-one-internal-operation/findings.md：事务、旧路径和单实例约束。
- M .planning/2026-11-23-phase-one-internal-operation/progress.md：测试、环境限制与完成记录。
- M openspec/changes/enable-internal-operation-phase-one/tasks.md：仅完成 1.4。
- M openspec/changes/enable-internal-operation-phase-one/implementation-log.md：本批清单。
- D 无。

### 注释与验证
新 bootstrap 的 run 注释说明单实例、校验复用、不签发会话及密码不覆盖；旧 bootstrap 字段旁解释内部模式禁用旧授予路径。
Maven test -Dtest=InitialAdministratorBootstrapTest,InternalRegistrationTest,PlatformAuthorizationServiceTest：11 项通过；npm run lint（Biome/tsc）通过，14 个既有 warning、4 个 info；npx antd lint ./src 通过，9 个既有 warning；git diff --check 通过。
首次沙箱运行不能访问 Maven 缓存/仓库，获准后重跑通过。未做生产数据库、浏览器或云服务验收。CLAUDE.md 与 CODE_OF_CONDUCT.md 未修改。

### 初始化与回滚边界
设置 APP_INTERNAL_MODE=true 和 PLATFORM_INITIAL_ADMIN_MOBILE；仅新账号需要 PLATFORM_INITIAL_ADMIN_PASSWORD（沿用 8–64 字符约束）。未指定手机号时跳过；指定无效手机号/新账号缺密码或已有账号非 ACTIVE 时启动失败。已有任何 PLATFORM_ADMIN 角色关联时跳过，包括禁用账号，避免通过初始化变相恢复权限。首次仅启动一个实例，完成后移除密码再启动其他实例；不承诺不同配置多实例同时初始化安全。
代码可 git revert 本批提交，依赖前批内部模式支持；回滚不会删除已创建账号/角色/审计。内部模式回退后不得依赖旧自动授予路径作为安全的首次初始化。下一项为 1.5 开户和可选团队，不在本批声明完成。

## 第三小批：管理员开户与无短信邀请

前批提交：9cc3af8。新增独立开户服务/接口、前端表单与邀请交付组件；默认仅开户，可选新用户 OWNER 团队；复用编码器、注册字段校验、团队服务、会话安全链和审计。按手机号精确查询覆盖无团队账号。没有数据库迁移和生成 API 修改。
旧文件必要接入：TenantService 共享 owner 创建逻辑并守卫管理员入口；租户页仅挂载新组件；邀请/成员页挂载复制链接和说明；登录注册入口补充未开户说明；原测试补足组件依赖模拟与取消拒绝断言。
注释：AccountProvisioningService.create/findByMobile、TenantService.createForProvisionedOwner、AccountProvisioning.submit、InvitationDelivery 说明身份/事务/手工交付/密码不落存储的原因。
验证：后端6项开户邀请、4项原团队、7项既有邀请通过，取消拒绝扩展后单项重跑通过；前端34项通过；npm run lint通过（14旧警告/4提示），antd lint通过（9旧警告）。未运行浏览器、生产构建、真实MySQL和云服务；并发开户压力验收仍待补齐，任务1.8保持未完成。任务1.11随商业功能停用审查。
回滚：依赖前两批；git revert本批不会删除已创建账号/团队/邀请/审计。回滚后内部模式无管理员开户UI，需恢复该批后继续开户；不恢复公开短信注册作为临时绕过。未触及CLAUDE.md/CODE_OF_CONDUCT.md。
### 新增 A
- backend/src/main/java/com/antshorttv/internal/AccountProvisioningController.java
- backend/src/main/java/com/antshorttv/internal/AccountProvisioningService.java
- backend/src/test/java/com/antshorttv/internal/AccountProvisioningControllerTest.java
- frontend/src/components/InvitationDelivery/index.test.tsx
- frontend/src/components/InvitationDelivery/index.tsx
- frontend/src/pages/commercial-management/tenants/AccountProvisioning.test.tsx
- frontend/src/pages/commercial-management/tenants/AccountProvisioning.tsx
- frontend/src/pages/commercial-management/tenants/accountService.ts
### 修改 M
- .planning/2026-11-23-phase-one-internal-operation/findings.md
- .planning/2026-11-23-phase-one-internal-operation/progress.md
- .planning/2026-11-23-phase-one-internal-operation/task_plan.md
- backend/src/main/java/com/antshorttv/tenant/TenantService.java
- backend/src/test/java/com/antshorttv/invitation/TenantInvitationControllerTest.java
- frontend/src/components/RegistrationEntry/index.tsx
- frontend/src/pages/commercial-management/tenants/index.test.tsx
- frontend/src/pages/commercial-management/tenants/index.tsx
- frontend/src/pages/team/invitations/index.test.tsx
- frontend/src/pages/team/invitations/index.tsx
- frontend/src/pages/team/members/index.test.tsx
- frontend/src/pages/team/members/index.tsx
- frontend/src/pages/user/login/index.test.tsx
- openspec/changes/enable-internal-operation-phase-one/tasks.md
- openspec/changes/enable-internal-operation-phase-one/implementation-log.md
### 删除 D
无。

## 第四小批：管理员密码重置（前批058629b）
目的：平台管理员可重置无团队或已有团队账号密码，并撤销目标账号所有旧会话；不改变账号启用状态、不登录目标账号、不回显密码。
注释：reset服务说明事务和凭据边界，前端说明不持久化密码；挂载处说明切换目标销毁旧表单。
验证：AccountPasswordResetTest 3项通过；前端reset/provisioning 6项通过；npm run lint/tsc与antd lint通过（14旧warning/4info及9旧antd warning）；MockMvc审计异常从500断言改为root cause后回滚检查通过。未做浏览器/生产MySQL验收。
回滚：依赖058629b开户批次；revert代码不能恢复旧密码或已撤销会话，需使用当前密码重新登录。重置自己的账号同样撤销自己会话。无schema修改。
新增 A：
backend/src/main/java/com/antshorttv/internal/AccountPasswordResetController.java — 受会话/CSRF保护的重置接口
backend/src/main/java/com/antshorttv/internal/AccountPasswordResetService.java — 管理员权限、既有校验编码、事务撤销和审计
backend/src/test/java/com/antshorttv/internal/AccountPasswordResetTest.java — 会话/登录/权限/重复请求及事务回滚
frontend/src/pages/commercial-management/tenants/AccountPasswordReset.tsx — 目标账号重置表单及反馈
frontend/src/pages/commercial-management/tenants/AccountPasswordReset.test.tsx — 校验、成功清空、失败反馈
修改 M：
frontend/src/pages/commercial-management/tenants/AccountProvisioning.tsx — 必要import和查询结果后的重置表单挂载
.planning/2026-11-23-phase-one-internal-operation/task_plan.md — 第十阶段与下一步
.planning/2026-11-23-phase-one-internal-operation/findings.md — 撤销复用与后续接口发现
.planning/2026-11-23-phase-one-internal-operation/progress.md — 测试结果和修正记录
openspec/changes/enable-internal-operation-phase-one/tasks.md — 完成1.12
openspec/changes/enable-internal-operation-phase-one/implementation-log.md — 本批实际清单
删除 D：无

## 第五小批：内部模式外部操作限制（前批7d97c44）
目的：内部模式阻断支付创建/刷新/对账/回调、微信授权/分发/小程序及旧试用发放，保留历史查询、本地剧库、管理员认证器赠送、余额与结算。WECHAT_PAY_ENABLED=true与内部模式冲突时报错。
新增职责：InternalExternalOperationsConfiguration为独立请求边界；测试验证双安全链零业务调用及赠送选项保留；external-capabilities共享可用性hook及测试；OnlinePayments直达保护及测试；endpoint-matrix列方法/路径/安全链/副作用。
旧文件必要接入：能力Controller扩字段；routes挂载wrapper；SidebarAccount保留余额禁用充值；租户页禁用旧试用按钮；剧库拆开小程序请求、分发标签和发布权限；对应测试增加能力mock与关闭场景。规划文件记录证据与未验收项。
注释：请求拦截说明双安全链与认证器赠送路径，hook/wrapper说明失败关闭，剧库说明本地权限保留，余额说明仅停购买。
验证：内部请求4、AI积分结算28、视频8、管理员赠送/订阅/账户20项后端测试通过；前端43项通过；npm run lint/tsc通过（14旧警告/4提示）；antd lint通过（9旧警告）；diff检查通过。未做浏览器/真实支付迁移/真实云验收；2.2及2.4保留后续验收。
回滚：依赖7d97c44及前序内部模式；git revert本批可恢复入口逻辑，但必须先恢复供应商配置并核对历史交易，不自动恢复支付/云凭据。保留所有原业务模块，不改schema或账本。
新增 A：
- backend/src/main/java/com/antshorttv/internal/InternalExternalOperationsConfiguration.java
- backend/src/test/java/com/antshorttv/internal/InternalExternalOperationsTest.java
- frontend/src/services/external-capabilities.test.tsx
- frontend/src/services/external-capabilities.ts
- frontend/src/wrappers/OnlinePayments.test.tsx
- frontend/src/wrappers/OnlinePayments.tsx
- openspec/changes/enable-internal-operation-phase-one/endpoint-matrix.md
修改 M：
- .planning/2026-11-23-phase-one-internal-operation/progress.md
- .planning/2026-11-23-phase-one-internal-operation/task_plan.md
- backend/src/main/java/com/antshorttv/internal/RegistrationCapabilitiesController.java
- frontend/config/routes.ts
- frontend/src/components/SidebarAccount/index.test.tsx
- frontend/src/components/SidebarAccount/index.tsx
- frontend/src/pages/commercial-management/tenants/index.test.tsx
- frontend/src/pages/commercial-management/tenants/index.tsx
- frontend/src/pages/drama-library/index.test.tsx
- frontend/src/pages/drama-library/index.tsx
- openspec/changes/enable-internal-operation-phase-one/tasks.md
- openspec/changes/enable-internal-operation-phase-one/implementation-log.md
删除 D：无

## CI callback secret prerequisite batch
Previous external operations commit: 3457fa7.
Purpose: independent CI callback secret for new jobs; legacy persisted tokens remain verifiable and retries select the matching legacy key. Missing historical key fails before provider submission. No schema or callback authorization changes.
A backend/src/main/java/com/antshorttv/storage/CiCallbackTokens.java — signing and legacy retry selection.
A backend/src/test/java/com/antshorttv/storage/CiCallbackTokensTest.java — independent secret, operation separation, retry and missing-key checks.
M backend/src/main/java/com/antshorttv/storage/CloudInfiniteProcessingService.java — delegates token signing and selects persisted retry token; necessary shared submission integration.
M backend/src/main/java/com/antshorttv/storage/ObjectStorageProperties.java — binds independent callback secret through existing properties.
M backend/src/main/resources/application.yml — environment binding and compatibility comment.
M backend/src/test/java/com/antshorttv/storage/CloudInfiniteProcessingServiceTest.java — old callback and retry migration regression.
M env.example — optional independent secret and legacy-key retention guidance.
M .planning/2026-11-23-phase-one-internal-operation/findings.md — SDK expiry and callback retry discoveries.
M .planning/2026-11-23-phase-one-internal-operation/progress.md — actual verification and remaining work.
M .planning/2026-11-23-phase-one-internal-operation/task_plan.md — storage investigation and next action.
M openspec/changes/enable-internal-operation-phase-one/implementation-log.md — this inventory.
D none.
Comments: CiCallbackTokens issue/forRetry; CloudInfiniteProcessingService submitImage; properties getter; YAML/env binding.
Validation: Maven CiCallbackTokensTest,CloudInfiniteProcessingServiceTest: 26 passed; npm run lint (Biome/tsc) passed with existing 14 warnings/4 infos; npx antd lint ./src passed with existing 9 usage warnings; git diff --check passed.
Rollback: drain jobs signed by the independent secret before reverting; retain original CDN key for legacy retries. Reverting code does not undo persisted jobs or cloud objects. Existing submitted callbacks use stored hashes. No real CI callback/cloud verification performed. Task 3.4 remains pending until COS mode requires the independent secret and live acceptance is recorded.

## Private COS delivery batch
Previous prerequisite commit: dcb3a6c.
Purpose: optional COS delivery with authoritative CAM expiry; default CDN behavior remains. Public Host chosen before signing, fixed snapshot client avoids SDK ignoring request credentials, URLs bounded by credential expiry minus 30 seconds. Stored grant expiry is application authorization; returned expiry is actual signature expiry. Separate COS renewal threshold prevents repeated writes. Known historical project URLs return through project authorization; unknown URLs remain unchanged for migration inventory.
Comments: CvmCosCredentialsProvider snapshot/metadata; CosDeliverySigner signature; MediaUrlSigner mode; MediaDeliveryGrantService renewalThreshold; ObjectStorageService initialize/deliveryUrl/modelAccessUrl; drama playback; legacy resolver and cover ownership parsers; YAML/env.
Validation: storage expanded 51 passed; initialization/media authorization 25 passed; drama+CI 41 passed; full CosInternalStartupTest 1 passed; cover/parser 30 passed (overlapping suites, do not sum). npm run lint/tsc passed (existing 14 warnings/4 infos); antd lint passed (existing 9 usage warnings). No real cloud requests. Stale Java bytecode failures resolved by full recompilation and confirmed via javap.
Rollback: restore delivery mode cdn with original domain/key and prior configuration, or revert this commit after downstream dependents. No schema changes; accounts, grants, jobs and cloud objects are not reverted. Preserve independent CI secret and legacy key for pending tasks. COS mode currently requires attached CVM CAM role metadata; no static/profile/OIDC fallback because authoritative temporary expiry is required. Asynchronous model URLs retain requested duration but actual availability is capped by credentials; validate provider queue/read windows before release.
Remaining acceptance: real metadata/COS permissions, CORS, HEAD/Range, external-model read window, CI callbacks, unknown historical URL inventory and complete user browser workflow. No release-ready claim.
新增 A：
backend/src/main/java/com/antshorttv/storage/CosDeliverySigner.java
backend/src/main/java/com/antshorttv/storage/CvmCosCredentialsProvider.java
backend/src/main/java/com/antshorttv/storage/LegacyMediaUrlResolver.java
backend/src/main/java/com/antshorttv/storage/MediaUrlSigner.java
backend/src/test/java/com/antshorttv/storage/CosDeliverySignerTest.java
backend/src/test/java/com/antshorttv/storage/CosInternalStartupTest.java
backend/src/test/java/com/antshorttv/storage/CosMediaDeliveryTest.java
backend/src/test/java/com/antshorttv/storage/CvmCosCredentialsProviderTest.java
backend/src/test/java/com/antshorttv/storage/LegacyMediaUrlResolverTest.java
修改 M：
.planning/2026-11-23-phase-one-internal-operation/findings.md
.planning/2026-11-23-phase-one-internal-operation/progress.md
backend/src/main/java/com/antshorttv/drama/DramaLibraryService.java
backend/src/main/java/com/antshorttv/material/MaterialFileAccessService.java
backend/src/main/java/com/antshorttv/material/MediaCoverDeliveryService.java
backend/src/main/java/com/antshorttv/project/ProjectCoverImageService.java
backend/src/main/java/com/antshorttv/storage/MediaDeliveryGrantService.java
backend/src/main/java/com/antshorttv/storage/ObjectStorageProperties.java
backend/src/main/java/com/antshorttv/storage/ObjectStorageService.java
backend/src/main/java/com/antshorttv/storage/TencentCosConfiguration.java
backend/src/main/resources/application.yml
backend/src/test/java/com/antshorttv/drama/DramaLibraryServiceTest.java
backend/src/test/java/com/antshorttv/drama/DramaPersistenceIntegrationTest.java
env.example
openspec/changes/enable-internal-operation-phase-one/implementation-log.md
删除 D：无
File purposes: CvmCosCredentialsProvider(.Test) reads/caches/refreshes authoritative expiry; CosDeliverySigner(.Test) signs fixed snapshots and verifies SDK behavior; MediaUrlSigner chooses delivery mode; LegacyMediaUrlResolver(.Test) restricts historical origin conversion; CosMediaDeliveryTest covers renewal, refresh and URL entry points; CosInternalStartupTest validates real no-CDN Bean wiring. ObjectStorageProperties/TencentCosConfiguration/application.yml/env.example bind and validate mode/credentials. ObjectStorageService routes URL operations and initializes by mode. MediaDeliveryGrantService preserves grants while returning actual expiry. DramaLibraryService and its two tests propagate playback expiry. MaterialFileAccessService/MediaCoverDeliveryService/ProjectCoverImageService integrate historical origins while preserving ownership. Planning findings/progress and implementation-log record evidence and limitations. No generated services or governance files changed.

## Runbook and build evidence
Storage commit: fd83e12.
docs(operations): add internal deployment and acceptance runbook

目的：记录内部模式配置、账号交付、云服务条件、生产构建证据及未验收边界。
新增 A：
- docs/internal-operation-runbook.md：首次管理员三态、人工手机号邀请、重置、认证器赠送、COS/CI、旧环境切换及回滚步骤。
修改 M：
- .planning/2026-11-23-phase-one-internal-operation/progress.md：fd83e12、前后端构建和赠送 UI 测试记录。
- .planning/2026-11-23-phase-one-internal-operation/task_plan.md：新增综合验收阶段及下一步。
- openspec/changes/enable-internal-operation-phase-one/tasks.md：按已验证证据完成 3.2/3.4/3.7/4.1/4.4，保留云端验收。
- openspec/changes/enable-internal-operation-phase-one/implementation-log.md：本批实际清单及存储提交标识。
删除 D：无。
注释：本批仅文档，无业务行为修改；手册区分步骤和已执行证据。
验证：npm run build 成功（首次沙箱目录拒绝后获准重跑）；Maven package -DskipTests 成功且 BOOT-INF/classes 应用类存在；GrantPackageModal 4 测试通过；本轮此前 npm run lint/tsc、antd lint 通过，既存告警保留；计划格式 13 阶段通过；git diff --check 通过。
回滚：可独立 revert 文档提交，不改变运行配置及业务数据。未执行真实云端/浏览器/AI 流程和回滚演练，不声称已可发布。

## Account acceptance and isolated rollback
Runbook commit: 61a1265.
test(auth): verify concurrent provisioning and tenant isolation

目的：补齐并发开户和租户隔离证据，并记录隔离代码回滚演练。
新增 A：无。
修改 M：
- backend/src/test/java/com/antshorttv/internal/AccountProvisioningControllerTest.java：两个安全 HTTP 请求同时开户只生成一个账号/团队；新 OWNER 不能读取其他团队成员或平台账号。
- docs/internal-operation-runbook.md：记录隔离 revert 精确恢复基线及真实配置恢复仍待验收。
- openspec/changes/enable-internal-operation-phase-one/tasks.md：完成本地开户集成验收 1.8。
- .planning/2026-11-23-phase-one-internal-operation/progress.md：测试、回滚与现存限制。
- openspec/changes/enable-internal-operation-phase-one/implementation-log.md：本批 A/M/D 与验证。
删除 D：无。
注释：隔离测试旁说明新 OWNER 权限仅属于自身团队；无生产行为变更。
验证：AccountProvisioningControllerTest 8 passed；npm run lint/tsc、npx antd lint ./src 通过（既存告警）；隔离副本逆序 revert 八个提交，无冲突，git diff 56152b5 HEAD 为空，状态干净；git diff --check 通过。
回滚：本提交可独立 revert，仅撤销测试和文档。隔离演练不撤销数据库/额度/云对象，真实配置恢复仍未执行。H2 测试不能替代真实 MySQL 并发验收。

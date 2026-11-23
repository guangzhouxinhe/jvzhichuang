# 第一阶段实施设计

## 1. 范围与最小改动原则

目标闭环：首次管理员初始化 → 管理员创建账号 → 用户密码登录并接受目标团队邀请（或开户时选择创建独立团队）→ 管理员向团队发放套餐额度 → 上传素材 → 真实 AI 任务 → 计费结算 → 浏览、播放、下载结果。

本次是规划，实施另行开始。统一开户由 PLATFORM_ADMIN 执行，不把开户权限扩散给普通租户管理员。默认只创建账号，“同时创建独立团队”为可选项；加入已有团队复用现有邀请/接受流程，不强制一人一个团队，不新增直接指定成员角色、批量导入或复杂用户管理。

- 默认不删除业务文件、不改表结构、不重写计费/权限/会话；不直接编辑 frontend/src/services/ant-design-pro/ 生成代码。
- 优先修改共享入口，避免逐页或逐个 AI 适配器重复增加判断。
- 实施约束：优先新增独立实现文件，旧文件只做必要的装配、路由或调用接入；每处旧文件修改记录无法通过新增文件完成的原因。不得复制旧密码、权限或计费实现来规避修改。
- 新增抽象仅用于确实重复的用户初始化、租户创建或 URL 签名逻辑；不引入通用 feature-flag 平台或新依赖。
- 所有现存历史记录保留。恢复外部功能依靠配置及原模块，不重新安装一套实现。
- 缺凭据和环境准备与业务改造分开记录，不以模拟成功替代真实验收。

## 2. 已确认的源码依据

| 位置（backend/src/main/java/com/antshorttv/ 下） | 当前行为与影响 |
|---|---|
| auth/AuthService.java 的 register | 校验短信、插入用户、签发用户会话；管理员开户不能调用该方法替换管理员会话 |
| auth/TencentSmsProperties.java、AntShortTvApplication.java | 短信属性被无条件注册且要求非空；只停用短信发送 Bean 不够 |
| member/TenantMemberService.java | 当前没有开户方法，不可假设已有完整开户功能 |
| tenant/TenantService.java 的 create | 使用当前登录者作为 OWNER；开户时要显式传新用户身份 |
| platform/PlatformAdminBootstrap.java | 仅给已存在用户授予平台角色；空库关闭注册后会无法获得管理员 |
| commercial/AdminTenantGrantService.java | 已有平台管理员检查、认证器、幂等、事务及审计，可直接复用 |
| commercial/CommercialPaymentLifecycleScheduler.java | 已按 commercial.wechat.enabled 条件启用，不需再造支付调度开关 |
| storage/MediaDeliveryGrantService.java | 直接构造 CDN 签名器，不能只改 ObjectStorageService |
| storage/ObjectStorageService.java | 已有 COS 模型访问与下载预签名逻辑，可复用公共主机签名方式 |
| storage/CloudInfiniteProcessingService.java 的 token | 万象回调 HMAC 使用 CDN 密钥，是停 CDN 的隐藏依赖 |
| config/SecurityConfig.java、drama/MiniappSecurityConfig.java | 存在不同安全链和公开回调；关闭能力需覆盖全部链 |

## 3. 实施步骤

### P0：基线与环境

1. 实施前记录 HEAD、干净/已有改动清单和当前测试结果；现有回滚基准为 56152b5，实施时重新核对。
2. 修复 Java PATH/Maven 可用性，处理 JVM 页面文件不足；安装 frontend 锁文件依赖。使用独立开发数据库和测试云资源。
3. 为变更建立分支，例如 feat/internal-operation-phase-one；不得覆盖已有同名分支或未提交改动。
4. 记录旧环境变量、旧桶/域名和数据库备份位置（只记标识，不记密钥）。首次连接会执行 Flyway，不能将生产数据库作为默认试验目标。
5. 开工前验证 COS 凭据寿命获取方式、浏览器与模型链接期限、CI 权限及公网回调可达性；先解决外部资源条件，再展开媒体改造。

### P1：内部模式与短信解耦

推荐只新增一个部署开关 APP_INTERNAL_MODE，默认 false 保持现有部署兼容；第一阶段 env 显式 true。WECHAT_PAY_ENABLED 复用现有 false；若内部模式与支付 true 冲突，启动明确报错，避免配置看似关闭而后台仍付款。

- 内部模式禁止公开注册和验证码发送，保留原代码。后端在统一请求边界拒绝调用，不只隐藏页面。
- 腾讯短信配置改为“实际启用时完整校验”。关闭时既不绑定必填凭据，也不构造腾讯客户端；给现有验证码服务提供明确拒绝发送的实现或惰性依赖。不得返回假验证码成功。
- 关闭 `/api/team-miniapps/**`、`/api/miniapp/**`、`/api/wechat/component/**` 等微信/小程序入口；覆盖 MiniappSecurityConfig 的链顺序。
- 支付入口按实际 Controller 路由逐一列出，拦截创建付费订单、发起/重试支付、微信通知等有外部副作用的入口；保留管理员赠送、历史查询、权益发放、AI 扣费/退款。
- 不整体禁用 commercial 包，也不停止订阅发放、账本对账、AI 结算任务。停用旧支付前，核对并处理在途订单，避免丢失已经发生的支付回调。
- 前端从一个轻量公开只读能力接口获取 registration/payment/miniapp 是否可用，响应不含凭据；后端仍是最终权限边界。优先复用现有可匿名调用的配置接口，若不存在再新增。
- 登录页注册入口、充值快捷入口、微信授权按钮和对应直达路由同步控制。配置加载失败时只对这些可选入口默认关闭，登录仍可用；不改动公共鉴权策略。
- 在编码前形成精确启停表：每行列出 HTTP 方法、实际路径、安全链、内部模式行为、外部副作用和对应测试；从 Controller 枚举生成待核对清单。前端只消费后端计算出的能力，不维护第二套部署开关，不新增动态开关管理平台。
- 对已有支付的环境，先禁止新订单/新付款，再处理在途交易，确认结算完成后关闭通知与查询调度；不能直接丢弃已经付款的回调。新环境没有历史订单时无需执行旧支付收尾。

### P2：管理员开户和首次启动

- 现有 platformtenant 管理 Controller/Service 扩展开户操作，复用 UserMapper、PasswordEncoder、TenantService、成员和日志实体，不新增用户表或第二套密码校验。
- 默认只创建用户，不创建团队和成员关系；选择同时创建团队时，在一个事务内创建用户、团队和成员关系，OWNER 指向新用户。仅为可选建团队路径提取 TenantService 中“为指定 owner 创建团队”的共享方法，原有入口保持兼容。校验在公开入口维持，内部方法不接受外部任意 owner 参数。
- 平台管理员鉴权、有效身份、CSRF 和审计必须保留；管理员会话不变，不自动登录新账号。
- 手机号沿用现有唯一标识，密码沿用现有强度约束，不提供共享默认密码。提交重复手机号返回明确冲突；数据库唯一约束兜底并发；失败整体回滚，不留孤立团队。
- 前端在现有平台租户页面增加开户入口，手机号、昵称、初始密码必填；仅选中“同时创建独立团队”时要求团队名称及必要的团队类型。开户成功显示账号标识并可人工交付邀请信息；未加入团队的账号不能因为不在租户列表中而无法后续维护。实施前确认现有账号查询可复用点，必要时仅补管理员按手机号精确查询，不新增完整用户管理列表。密码不进入日志、URL、本地存储或响应明文回显。
- 首次管理员：扩展已有 PlatformBootstrapProperties/PlatformAdminBootstrap，内部模式下按以下互斥状态处理：已存在平台管理员时不执行首次创建/授予；无平台管理员但指定用户存在时仅授予角色、不覆盖密码；无平台管理员且指定用户不存在时，显式提供手机号和密码才事务内创建并授予。内部模式的规则必须覆盖现有启动及登录时自动授予路径，避免旧逻辑绕过首次初始化限制；外部模式维持原行为。
- 首次初始化仅由一个实例执行，完成后再启动其余实例并移除引导密码。手机号唯一约束只能处理相同手机号重复，不能阻止不同配置实例分别创建管理员；第一阶段用单实例初始化约束避免引入分布式锁，并验收相同配置重复启动不新增用户或角色。
- 推荐新增仅初始化使用的 PLATFORM_INITIAL_ADMIN_PASSWORD；不用固定密码、不提供匿名开户 HTTP 接口。事务应同时包含用户创建和角色授予，失败不能留半成品。
- 现有邀请允许向尚未开户的手机号写入邀请记录，接受邀请才需要登录账号；不把这一行为误写为短信邀请。内部模式推荐先开户再邀请；若手机号尚未开户，页面明确提示先联系平台管理员开户，保留原邀请能力但不能显示“短信已发送”或引导自行注册。账号归属匹配不能被持有邀请链接替代。
- 现有用户自行建团队先保留；新团队不自动发放试用额度，所有额度仍走管理员路径。若初始化/试用调用链自动发额度，最小修改该调用点并补测试。
- 补齐最小密码维护：仅平台管理员可按账号标识重置密码，使用既有密码编码/强度校验、鉴权、CSRF 和审计，同时撤销目标账号已有会话；重置请求不登录目标用户、不回显明文密码。重复请求、普通用户越权及旧会话访问需要测试。第一阶段不增加强制首次改密字段、短信/邮件找回或完整密码策略；用户自行改密另行评估。

#### 手机号邀请的具体流程（不发送短信）

1. 平台管理员创建账号，手机号仅用作登录标识及邀请匹配，不标记为已通过短信验证。管理员人工确认使用者身份和联系方式。
2. 目标团队中具有现有邀请权限的操作者按手机号发出邀请，复用邀请记录、token、有效期和接受接口；不能仅因关闭短信而放宽邀请权限。
3. 管理员通过既有沟通渠道人工交付访问地址和每账号独立初始密码；邀请链接由邀请操作者交付。页面提供可复制链接并说明“邀请不会发送短信”，不新增短信、邮件或自动消息服务。
4. 用户以手机号和密码登录后接受邀请；后端核对登录账号与邀请手机号，建立目标团队 MEMBER 关系。不能将链接本身视作登录凭证，不移除原有团队关系、不提升为 OWNER。
5. 无团队账号在接受邀请前处于现有创建/加入团队引导状态，验证登录跳转不会丢失邀请目标；接受后进入目标团队。过期、取消、重复接受及手机号不匹配均按现有校验拒绝。
6. 额度属于团队，由平台管理员通过既有赠送流程发放；加入成员不再次赠送额度。未开户手机号的历史邀请可在管理员开户后接受，无需恢复短信注册。

### P3：管理员额度分配

- 复用 AdminTenantGrantController/Service 和 GrantPackageModal；采用现有已发布套餐发放额度，第一阶段不新增任意余额写入接口。
- 首次管理员需要完成现有认证器绑定（AuthenticatorBinding），不能为省步骤取消二次验证。
- 保留赠送原因、操作者、幂等键和审计；同一发放请求不得重复到账。
- 模型价格、可用套餐和供应商模型配置是运行数据准备项，不在迁移文件中填真实密钥或伪造线上配置。
- 回归赠送到账、预扣、成功结算、失败退款、余额不足和并发重复请求。此批若现有功能满足要求，仅补测试和文档，不修改账本实现。

### P4：私有 COS 访问与 CDN 可恢复

新增 OBJECT_STORAGE_DELIVERY_MODE=cos|cdn，默认 cdn 兼容原部署；内部 env 显式 cos。继续使用私有桶，不能通过 public-read 绕过签名。

- 在 ObjectStorageService 的 URL 出口分流；从已有 modelAccessUrl/downloadUrl 提取小型公共预签名帮助方法，仅在确实去重时提取，不引入 provider 插件架构。
- MediaDeliveryGrantService 调用同一出口，保留授权记录、用户/对象校验、视频续期和返回契约；确认注入不形成循环依赖，若存在则将签名职责拆为一个小型服务。
- COS 模式不构造 CDN 签名器、不要求 CDN 域名/签名密钥；CDN 模式继续严格校验。
- 浏览器和外部模型必须使用签名时一致的 COS 公网主机，保留对象 key、目录与数据库结构。盘点历史绝对 CDN URL；优先复用 key 解析并在输出时重签，无法解析的记录单独报告，不批量替换域名。
- 新增 OBJECT_STORAGE_CI_CALLBACK_SECRET 供万象回调 HMAC；CDN 模式允许兼容使用旧 CDN 密钥，COS 模式显式要求独立密钥（若调用 CI）。切换时保持旧任务 token 的验证兼容，不能取消回调校验。
- CI 图片处理仍可能需要公网回调地址、万象权限及费用。停 CDN 不等于停 CI；本地没有公网回调时必须单列验证限制，不默认宣称上传预览闭环已通过。
- COS 签名有效期与临时 CAM 凭据寿命取有效上限，返回 expiresAt 与真实 URL 到期一致；不能直接沿用 CDN 七天有效期承诺。测试凭据刷新后生成新 URL 及视频临近过期续期。
- 实施前先验证 TencentCloudCredentialsAdapter 的期限信息：当前仅转换密钥/token，尚未向业务暴露凭据到期时间。确认 SDK/凭据源能取得真实期限后再确定签名方案，不能以任意固定 TTL 冒充凭据剩余有效期；无法确定时记录阻塞及可行凭据配置方案。
- 区分图片展示、视频播放及异步模型输入链接期限；模型链接应覆盖排队和读取窗口，不能直接套用浏览器短期限。对 COS 模式设置与实际有效期匹配的续期阈值，避免沿用 CDN 两小时阈值导致每次查询都更新数据库。测试相邻重复读取不无故续期、临近到期才续期、刷新凭据后有效期限一致。
- 检查 COS CORS、GET/HEAD/Range、下载文件名、原图/缩略图、视频封面、AI 输入链接、字幕擦除与导出路径；不改每个页面的 URL 逻辑。

### P5：闭环验证与交付

1. 不填短信、微信支付、CDN 密钥，提供必须的数据库、会话、AI 加密、COS 及 CI 配置，启动成功。
2. 空库单实例首次管理员初始化 → 登录 → 认证器绑定 → 仅创建账号 → 按手机号邀请 → 新用户密码登录接受邀请 → 向目标团队发放额度；另验可选创建独立团队及密码重置后旧会话失效。
3. 上传图片和视频，验证展示/播放/拖动/下载；运行至少一个实际使用的文本/图像/视频工作流，验证扣费与失败退款，记录实际覆盖范围及调用成本。
4. 直接请求禁用接口，验证无法绕过前端；普通用户不能开户、发放额度或跨租户访问媒体。
5. 切回原模式，在隔离测试配置下验证注册/短信 wiring 和 CDN 签名回归；不通过测试恢复真实线上付款。

验收分为两条清单：新环境必须验证开户、邀请、密码维护、额度、COS、AI、权限；接旧数据或替换已有部署时额外验证在途支付、旧 CDN 地址、历史任务回调和原密钥兼容。后者不阻塞纯新环境试运行，但在接入旧环境之前必须完成，不能以新环境验收替代迁移验收。

## 4. 预计文件清单

下表是实施候选清单，路径相对仓库根目录。标记 A=新增、M=修改、D=删除；最终按每批实际 git diff --name-status 记录，不能为满足清单制造无效改动。

| 类型 | 文件/范围 | 原因 |
|---|---|---|
| A | backend/src/main/java/com/antshorttv/config/InternalOperationProperties.java | 单一内部模式配置，名称可按实际归属微调 |
| A（仅无可复用接口时） | backend/src/main/java/com/antshorttv/config/PublicCapabilitiesController.java | 匿名读取可选功能能力，无敏感信息 |
| M | backend/src/main/java/com/antshorttv/AntShortTvApplication.java | 移除短信属性的无条件启用，改条件 wiring |
| M | backend/src/main/java/com/antshorttv/auth/TencentSmsProperties.java、TencentCloudSmsSender.java、VerificationCodeService.java | 关闭时无需凭据，启用时仍完整校验 |
| A（按 wiring 需要） | backend/src/main/java/com/antshorttv/auth/SmsConfiguration.java | 集中条件创建发送器和配置，关闭时明确拒绝 |
| M | backend/src/main/java/com/antshorttv/config/SecurityConfig.java、drama/MiniappSecurityConfig.java | 覆盖禁用入口及不同安全链 |
| M（按调用链需要） | backend/src/main/java/com/antshorttv/auth/AuthController.java、AuthService.java | 注册能力校验或共享用户创建；不更改密码登录协议 |
| M | backend/src/main/java/com/antshorttv/platformtenant/PlatformTenantController.java、PlatformTenantService.java、PlatformTenantModels.java | 扩展默认仅开户、可选建团队；无团队账号的维护入口按实际职责选择，避免绕过账号查询 |
| M/A（按现有职责选择） | 管理员账号查询/重置入口、backend/src/main/java/com/antshorttv/authsession/AuthSessionService.java 及对应前端局部表单 | 最小密码重置、撤销会话；实施时列出确切路径，不为清单预建整套用户管理 |
| M（仅有缺口） | backend/src/main/java/com/antshorttv/invitation/TenantInvitationService.java 及现有邀请页面/登录跳转组件 | 复用无短信邀请；提示未开户状态、复制链接、保留邀请目标，实施前定位准确前端路径 |
| M | backend/src/main/java/com/antshorttv/tenant/TenantService.java | 共享指定 owner 的创建逻辑，保留原入口兼容 |
| M | backend/src/main/java/com/antshorttv/platform/PlatformBootstrapProperties.java、PlatformAdminBootstrap.java | 空库受控初始化 |
| M（仅确有缺口） | backend/src/main/java/com/antshorttv/commercial/CommercialOrderController.java、CommercialOrderService.java、TenantTrialService.java | 防止内部模式在线购买/自动领额度；不重写赠送及结算 |
| M | backend/src/main/java/com/antshorttv/storage/ObjectStorageProperties.java、ObjectStorageService.java、MediaDeliveryGrantService.java、CloudInfiniteProcessingService.java | COS 出口、条件校验、续期与 CI 密钥分离 |
| M | backend/src/main/resources/application.yml、env.example | 模式及初始化/CI 配置；不提交真实 env |
| A（若未存在共享能力读取） | frontend/src/services/capabilities.ts | 能力读取及类型，避免编辑生成服务 |
| M | frontend/src/app.tsx、access.ts、config/routes.ts | 共享能力加载和路由访问控制，匿名登录前也可用 |
| M | frontend/src/pages/user/login/index.tsx、components/SidebarAccount/index.tsx | 注册、充值入口关闭；保留余额显示 |
| M | frontend/src/pages/drama-library/OfficialAuthorization.tsx 及实际引用微信入口的父组件 | 只隐藏/禁用微信发布相关操作，保留本地剧库 |
| M | frontend/src/pages/commercial-management/tenants/index.tsx、service.ts | 管理员开户入口和局部 API 类型 |
| A | frontend/src/pages/commercial-management/tenants/CreateAccountModal.tsx | 复用现有表单样式，不重做页面 |
| M/A | 对应测试文件，详见 tasks.md | 权限、事务、开关、计费和媒体回归 |
| A | docs/internal-operation-runbook.md | 配置、初始化、云资源、验收、恢复步骤 |
| A | 本变更下 implementation-log.md（实施时） | 每批实际 A/M/D 清单、原因、验证和提交标识 |
| D | 无 | 本阶段保留所有停用模块 |

不预设修改所有商业化 Controller；先列清实际 HTTP 操作清单，再在共享请求边界实现精确规则。若确需数据库迁移或跨模块重构，先更新计划说明无法复用的原因，再实施该扩展。

## 5. 注释要求

用户要求改动处有注释：每个新增或改变行为的逻辑块，邻近写一条解释“为什么、适用模式、保留什么兼容性”的简短注释，按所在文件语言习惯使用。直接描述长期有效的业务原因，不统一加容易过时的阶段编号。

- 例如：`// Internal deployments provision accounts through administrators; retain the public flow for other deployments.`
- 管理员开户：说明显式 owner 是新用户，不能切换操作者会话。
- 额度：说明保留认证器、幂等和账本，不直接增加余额。
- 存储：说明签名前确定公网 Host、有效期受临时凭据限制、CI secret 独立的原因。
- YAML/env.example 添加对应配置说明和恢复方式。JSX 使用合法注释；JSON 不塞非法注释，在紧邻的调用代码及 implementation-log.md 记录。
- 纯 import、类型联动、格式不逐行注释；每个实质行为变更都有定位说明，不保留大段注释掉的旧代码、不写未来无法兑现的承诺。

## 6. Git 提交与回滚

计划拆为可验证的小批次，顺序为：

1. `feat(auth): decouple sms registration in internal mode`：模式配置、短信解耦、注册入口控制及前后端测试；默认外部模式兼容，不能将尚无开户路径的内部模式作为完整版本发布。
2. `feat(auth): provision internal accounts and support team invitations`：单实例首次管理员、默认仅开户/可选建团队、无短信邀请说明和登录目标恢复，以及对应 UI/测试。
3. `feat(auth): allow audited password reset by platform administrators`：最小重置入口、会话撤销及测试，避免与首次初始化混在一起。
4. `feat(commercial): disable external sales in internal mode`：外部购买及微信入口控制，管理员赠送回归，不改账本语义。
5. `feat(storage): support private cos delivery without cdn`：URL 出口、签名有效期、CI 密钥与回归。
6. `docs(operations): document internal deployment and acceptance`：运行手册、新环境与旧环境两套验收记录及最终变更清单。

可按真实依赖调整批次，禁止“半个前后端契约”单独作为可部署版本。每个提交正文必须包含：

```text
目的：具体问题与变化后的行为
新增 A：逐行列出真实路径及用途；没有则写“无”
修改 M：逐行列出真实路径及变化
删除 D：逐行列出真实路径及删除原因；没有则写“无”
注释：关键说明所在文件与方法
验证：实际执行的命令、结果；未执行项及原因
回滚：依赖前序提交、配置恢复要求、数据影响
```

提交前逐文件暂存，检查 git diff --cached --name-status 与 --stat，确认清单对应实际索引；不得顺带提交 env、密码、缓存、依赖和产物。按 CLAUDE.md 运行前端 lint 和 antd lint，另跑本批针对性后端/前端测试；无法运行的批次留在工作区并记录阻塞，不能标为可发布。

每批验证后记录提交 ID，implementation-log.md 可在下一批或最终文档提交补前一批 ID，避免提交自身哈希的循环。本次规划不自动提交业务改动。

回滚已提交代码使用 git revert，按依赖逆序处理，避免 reset --hard 丢失后来工作。代码回滚不会撤销创建的用户、发放的额度和云对象，不能靠删账本回退业务；误发额度需已有的受审计补偿流程或单独设计。回滚到 CDN 模式前确认旧域名/密钥和媒体路径仍有效，保留原 AI 加密密钥及会话 pepper。首阶段无 schema 变更时无需回滚表结构。

## 7. 测试与待核实边界

已有可复用测试包括 AuthControllerTest、PlatformTenantControllerTest、TenantControllerTest、AdminTenantGrantControllerTest、ObjectStoragePropertiesTest、ObjectStorageServiceCosTest、MediaDeliveryGrantServiceTest、MediaDeliveryGrantPrecisionTest、MediaDeliveryGrantBatchTest。不要只写断言代码结构的测试。

实施时重点核实：公开能力配置的匿名加载方式；其他安全链的匹配；手机号数据库唯一约束与单实例初始化事务；无团队账号查询/重置入口及邀请登录跳转；自动试用发放入口；会话撤销能否复用现有服务；临时 COS 凭据到期信息获取方式与按用途设置的续期阈值；历史绝对 URL 的兼容范围。当前源码检查未找到改密/重置业务实现，不能将密码维护当作已有能力。发现差异时更新受影响文件清单，不盲目扩展。

本机已有阻塞：frontend/node_modules 未安装，Maven 不在 PATH，JDK 未配置到 PATH且曾默认内存申请失败，env 缺失。此计划没有运行构建、集成测试或云服务调用，不能作为“功能已可用”的证明。

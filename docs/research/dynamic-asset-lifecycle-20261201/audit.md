# 动态出入库全项目审计

日期：2026-12-01。范围：当前工作区后端、前端相关入口、迁移及测试。性质：分析与规划，不是业务代码变更或线上验收。

2026-12-02二次复审：原M11对COS只覆盖原文件保留，未逐项覆盖对象复制。现由[桶复制与实施缺口补充](review-20261202.md)扩展C01-C05链路及G01-G07风险，相关要求已同步到roadmap与A40-A54，不把原审计视为复制机制完整验收。

## 1. 结论与边界

当前系统已经具备容量盘点、源图复用、账号租约、任务占用保护、未知提交保守处理、高水位回收和临时尾视频主动释放。问题不是完全没有动态管理，而是各业务入口的身份、就绪状态、项目归属、退出规则没有形成统一契约。

推荐方向：**稳定身份复用 + 任务占用保护 + 项目生命周期回收 + 高水位兜底**。不建议每次推理结束都删除角色图，也不建议只加一个归档回调就扩大删除范围。

必须区分三层：

| 层 | 例子 | 本方案是否回收 |
|---|---|---|
| 业务资产与历史 | 角色形态、首帧、截帧、语音、生成结果、素材记录 | 否，保留原有业务操作语义 |
| 持久文件 | COS 原图、正式尾片、历史视频、音频 | 否；现有 staging 清理独立运行 |
| 供应商可重建副本 | 火山 Image/Video asset、系统托管素材组 | 是，但须能证明归属且不存在占用 |

证据标签：**事实**表示代码可直接确认；**路径风险**表示给定触发条件下存在代码衔接缺口，本轮未新增故障复现；**待核验**表示需要生产只读数据或真实供应商确认。测试通过不能替代后两者。

工作区有大量并行未提交修改。本审计没有认定这些修改已经上线，没有改业务代码，没有读取生产凭据，没有调用线上生成或删除。截图中的“清理所有资产”仅作为待澄清目标，不作为物理删除授权。

## 2. 全链路地图

```text
形态图手动入库 -> VirtualAvatarService -----------+
分镜真人拒绝 -> SeedanceAvatarRecoveryService ----+-> ArkAssetPool -> ArkAssetClient -> 火山
自由创作真人拒绝 -> 同一恢复 worker --------------+
承接设置 -> 临时预留 -> ContinuationTailAssets ---+

普通分镜生成 -> 引用解析 -> 快照 -> pinVideo ---------> 任务占用
自由创作关联重试 -> 冻结快照 -> pinFreeCreation ------> 任务占用
尾片任务 -> COS正式尾片/material -> 火山临时副本 -----> 预留转任务占用

定期盘点/入库前 -> 对账 -> 安全候选 -> DELETING -> 远端确认 -> EVICTED
项目归档/删除  -X-> 当前没有与上述回收建立持久化联系
```

直接注册入口只有图片手动/恢复和承接尾视频。普通图片生成、首帧生成、视频截帧、音色、语音、素材库、合成和下载是源或消费者，不能全部套用火山资产配额与删除规则。

## 3. 逐模块分析

### M01 账号容量、素材组与控制面客户端

**现状**：`ArkAssetClient.list` 分 AIGC/LivenessFace 分页校验；`ArkAssetPool` 合并配置与历史 provider project 清单，外部资产计占用但不主动删除。代码上限素材/组各 50，高水位 45、目标 40；创建素材共享 21 秒间隔，创建/删除由数据库 scope 租约串行化。

**不足**：配额、速率是代码策略而非实时账号授权；项目清单不自动发现全部账号项目。`scope` 默认 default，若不同部署错误配置同账号不同 scope，不能保证互斥。普通回收只按状态与最近使用，不区分归档项目、活跃项目热点和任务类别。恢复准入只按缺失图片数预留，组配额在后续创建组时才检查。

**影响**：漏盘外部项目时可能被供应商拒绝；多个活跃项目互相淘汰常用图；组不足或一条恢复长时间处理会阻塞其他业务。调小水位或提高轮询频率不能解决这些问题。

**建议**：先核对账号/scope/region/provider project 配置关系，记录盘点覆盖范围；保留现有租约和整批准入，补“组是否可用”准入与阻塞原因。不要在没有测量前提高并发或改额度常量。

**验收**：外部资源不可删；漏配置清单可见；组满且无可回收组时不永久占住准备权；并发最后一个名额只允许一个创建。

证据：`backend/src/main/java/com/antshorttv/avatar/ArkAssetClient.java:42`；`backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java:81`、`:251`、`:311`、`:464`。

### M02 稳定素材身份与跨入口复用

**现状**：自动图片身份为 `tenant + project + SHA256(path或URL)`；手动为 `manual-asset:taskId:attempt`；尾视频为 `tenant + project + clipId`；数据库 unique 只约束各自 owner_key。路径哈希不是文件内容哈希。

**不足**：同一源图的手动任务和自动恢复不能按同一来源键互相发现；不同形态同源也可能重复。无路径时签名 URL 变化造成新键，路径别名也可能不同。新手动资源把 tenant/project/path 传空；已有资源的 adopt 直接返回，不补齐信息。来源只存路径不含明确版本，路径被覆盖时也缺少失效依据。

**影响**：并存副本增加容量、审核和等待；按 project_id 回收漏资源；旧资源可能被错误地当成当前图。失败后新尝试属于合法重新注册，不应把所有多条记录都视为可删除重复。

**建议**：先统一同租户同项目、同供应商账号/项目、同媒体类型和不可变源版本的身份。复用现有对象键/结果版本；不跨租户、不自动跨项目合并，不把 COS ETag 直接当内容 SHA256。任务/尝试保留为审计引用，不能继续承担素材唯一身份。手动入口须传稳定路径，重签名在发送前进行。

**验收**：手动后自动、自动后手动、并发两个形态同图只调用一次 CreateAsset；签名刷新不新建；真正换图必须新身份；失败/未知尝试不被覆盖。

证据：`backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java:109`、`:228`、`:458`、`:481`；`backend/src/main/resources/db/migration/V164__seedance_avatar_recovery_and_capacity.sql:12`。

### M03 手动虚拟人像与批量入库

**现状**：`enqueue` 锁定形态并按形态、URL、结果ID防重复；状态 Active 后下载供应商图片到 COS，保存成功才绑定 assetId。存储/查询/轮询超时重试保留原远端 ID；明确供应商失败使用新尝试编号。批量允许 1-100 项，各项独立入队。

**不足**：防重仅覆盖同形态同来源；100 项提交不代表能同时常驻代码设定的 50 容量。`poll_deadline_at` 的超时检查主要在远端 Processing 分支，持续 Waiting 容量不等于受到相同截止约束。新 worker 轮询不会重新核对项目归档状态。源图替换会停止绑定，但已创建远端副本仍等池回收。

**路径风险**：`SUBMISSION_UNKNOWN` 任务进入 FAILED且不可重试；池按名称盘点找回资源后没有回写该任务。另一个场景是 STORAGE_FAILED/QUERY_FAILED 等保留 assetId的失败任务不受手动在途保护，资源被回收后重试仍查询旧ID，可能持续失败。当前高水位下已可能出现，增加主动回收会放大。

**影响**：用户看到“失败且不可重试”但远端占额度；批量入库较早的已完成素材可能在后续批次中被淘汰；用户重试不能保证恢复。

**建议**：统一资源查询结果和任务呈现；已确认找回的唯一资源继续查询，不新提交；已确认回收则从原版本重建。批量显示排队、已就绪、已回收及阻塞原因，区分提交数量与常驻数量。

**验收**：提交超时后盘点找回只形成一个资产；零匹配/多匹配均不盲重提；保存失败后回收再重试有确定路径；归档后未提交队列停止新增注册。

证据：`backend/src/main/java/com/antshorttv/avatar/VirtualAvatarService.java:50`、`:96`、`:113`；`backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java:339`、`:423`。

### M04 角色、场景、道具形态及换图

**现状**：形态完成新图、丢弃图片等路径清除 virtual_avatar_asset_id；删除形态会处理业务引用回退。远端资源仍有独立管理记录，历史生成任务保留快照。

**不足**：换图/删形态只取消当前绑定，没有产生旧来源“可回收候选”意图；重新选回旧图也没有通用的源版本映射恢复入口。不能用“形态已换图”推断旧图无人使用。

**影响**：旧副本继续占容量；过度主动删除会损坏仍使用旧快照的排队、生成、恢复任务。若回收时按形态ID清空而非比较具体assetId，还会误清新图绑定；现有按assetId清除的行为应保留。

**建议**：源版本变化仅产生候选信号，执行删除仍查询旧版本消费者；恢复复用时校验精确来源版本，不回写已变化的形态。

**验收**：旧图生成中换图，新图可入库且旧图受保护；旧任务完成后只释放旧副本；回收不影响新绑定、原图和历史结果。

证据：`backend/src/main/java/com/antshorttv/script/AssetVisualVariantService.java:264`、`:403`、`:430`、`:459`；`backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java:441`。

### M05 普通分镜生成、批量与重新生成

**现状**：引用解析器读取形态绑定的assetId，其余图片/视频素材主要走URL；任务快照落库与pinVideo在同一创建事务。普通重新生成回到create重新解析当前分镜，不等同于自动恢复的冻结输入。批量最终复用该创建路径。

**不足**：生成前不按稳定源文件统一查池；因此曾自动入库的图片，下一次普通生成不一定直接复用。仅有本地assetId时缺少统一有效性确认；池盘点不主动对全部ACTIVE/PROCESSING的远端缺失记录作失效对账。源被外部删除时，正常请求可能带失效ID，真人拒绝恢复也不覆盖所有资产失效错误。

**影响**：重复走URL拒绝/恢复流程，即使没有重复CreateAsset也会增加时间与调用；跨批次冷热切换造成抖动。不能用“每次不再失败”作保证，入库不保证内容审核通过。

**建议**：在既有引用解析/准备阶段做只读就绪映射查询，真正缺失时由持久准备任务注册；预估和浏览不触发注册或付费生成。所有入口最终复用同一pin与删除互斥规则。

**验收**：普通生成命中自动入库结果；失效ID先核实再重建；预估无副作用；批量并发命中同图；任务持久化与pin失败原子回滚。

证据：`backend/src/main/java/com/antshorttv/video/VideoTaskReferenceResolver.java:35`；`backend/src/main/java/com/antshorttv/video/AiVideoTaskService.java:359`、`:420`、`:715`；`backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java:339`。

### M06 分镜自动真人素材恢复

**现状**：只对明确的原生Ark真人图片拒绝入队；冻结原始快照，按内容位置选择候选，普通情况下排除场景/道具。按整批缺失数准入，一次处理一张，等待Active后创建独立计费关联视频；分镜恢复子任务不再自动派生下一轮。24小时截止，已获准恢复优先推进。

**不足**：准备权在整个恢复准备期持有，某张Processing/UNKNOWN可阻塞其他恢复、手动与尾视频；恢复成功主要更新快照，不形成普通生成统一可发现的映射。权限复核主要在建关联视频时，准备前没有同样完整的归档/权限门禁。

**影响**：单任务拖慢全账号；可能先耗费控制面资源准备，后因权限/归档策略拒绝创建视频。简单提前释放准备权又会重现多任务各占半批的容量死锁。

**建议**：保留整批准入安全性，补组余量检查、明确阻塞原因和最长占权处理；先校验能否继续新准备，再作远端创建。不要把素材就绪自动等同于已获准再生成；沿用积分与权限复核。

**验收**：一条坏素材不无限阻塞全队列；未知提交不重发；禁用新恢复后已接收任务可对账；原作者权限变化和归档发生后不新增付费子任务。

证据：`backend/src/main/java/com/antshorttv/video/SeedanceAvatarRecoveryService.java:29`、`:45`、`:51`；`backend/src/main/java/com/antshorttv/video/AiVideoTaskService.java:761`。

### M07 自由创作

**现状**：复用同一Ark池但project=null；恢复链默认最多3轮、硬上限5，按原作者/租户校验。关联重试携带冻结快照并pinFreeCreation；普通手动重试/重新生成由媒体引用重建请求。取消只改变执行任务；池保护“已开始供应商调用且无持久结果”的资源，即使本地已终态。

**不足**：项目归档无法管理这部分资产；普通重试不继承准备好的映射。未知结果保护正确但缺少可观察、可审计的解除流程。现有终态reconcile处理积分冻结，并不是供应商资产生命周期对账。

**影响**：自由创作占满同账号时，项目归档也不一定释放足够容量；取消/超时后未知任务可长期锁住资源。按本地CANCELED/FAILED直接释放会有误删风险。

**建议**：将自由创作标为独立owner scope，明确它与项目资源的调度公平性；保留原作者权限和未知保护。为已知externalTaskId继续只读查询，为无ID未知提交提供人工证据核实，不用TTL强制判定不存在。

**验收**：归档项目不删除自由创作资源；租户之间不复用/泄露；用户重试命中准备映射；取消后确认远端终态才释放；自动重试次数和独立计费不变。

证据：`backend/src/main/java/com/antshorttv/freecreation/FreeCreationService.java:96`、`:185`；`backend/src/main/java/com/antshorttv/freecreation/FreeCreationExecutionHandler.java:59`、`:288`；`backend/src/main/java/com/antshorttv/freecreation/FreeCreationAvatarRecoveryService.java:46`；`backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java:426`。

### M08 单镜尾视频、预留和远端副本

**现状**：正式尾片是独立COS/material资产；保存承接设置创建30分钟预留，定时准备远端Video asset。生成时require activeTail，pinVideo把预留转为任务占用。无预留且无消费者的尾视频在低水位也可回收。staging清理与正式素材分离。

**不足**：预留过期后需要重新确认设置；就绪、预留、远端asset有效性来自不同状态。prepare的10秒next_check不是完整远端调用租约，慢调用/多实例需验证；非Waiting异常统一转失败，不能据此认定远端未创建。失效恢复依赖用户再次保存，不是使用前自动保证。

**影响**：用户停留超过预留期或取消后回来，界面可预览正式尾片但生成要求重新注册；高频操作会制造无消费者临时副本。它是体验/准备状态问题，不代表正式视频丢失。

**建议**：显式区分本地尾片READY、远端REGISTERING、可生成READY；以实际需求续期并有上限，关闭/换源只解除对应预留，已被任务接管的引用继续保护。

**验收**：30分钟边界、多用户同时引用、预留到消费者转换、换源、删除超时、使用后低水位回收，以及正式尾片始终可预览。

证据：`backend/src/main/java/com/antshorttv/video/ContinuationTailAssets.java:21`；`backend/src/main/java/com/antshorttv/video/VideoContinuationSettingsService.java:29`；`backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java:190`、`:377`；`backend/src/main/java/com/antshorttv/video/VideoTailClipCleanup.java:31`。

### M09 连续承接运行与批次协调

**现状**：run冻结请求，后镜绑定前镜结果；本地尾片未就绪先enqueue preparation，随后createFrozenContinuation；未知任务保留episode slot，取消不强行宣告在途完成。

**路径风险**：当前`reserve`调用仅在保存单镜承接设置；run提交路径只检查本地clip，未见为动态绑定前镜创建相应远端预留。若`ark-tail-enabled=true`且副本不存在，进入引用构造时require(activeTail)失败，worker捕获后暂停。关闭该开关或已有匹配副本时不一定出现。

**另一路径风险**：run预先冻结所有步骤的图片assetId，但未提交步骤不是ark_asset_consumer；池也不查询video_continuation_step。长运行/暂停期间这些图片可能被高水位回收，后镜提交仍携带旧ID，pinVideo可能拒绝，若旧providerId已被替换则还需防止查不到托管记录而绕过保护。不能只解决尾片而忽略冻结的人像图。

**影响**：本地截片已就绪仍可能整集暂停；不能用单镜成功推断连续运行全链路成功。暂停/取消也要分清未提交准备与已在途任务，不能一并清掉引用。

**建议**：单镜和run共用“确保指定尾片远端就绪”的持久准备入口；未就绪返回明确等待阶段，永久失败才暂停，未知提交保持核实。每步提交前按冻结源版本确保图片映射就绪，允许只更新远端句柄而不改变源内容；不要为整集无限pin所有素材占满配额。归档时停止run产生新步骤，仍对账已提交步骤。

**验收**：开启真实注册分支、模拟供应商、全新无预留的两镜及三镜；后镜自动准备且只注册一次；暂停后冻结图片被回收也可按原版本恢复；暂停/恢复、取消、归档不重复提交或误删在途引用。

证据：`backend/src/main/java/com/antshorttv/video/VideoContinuationRunService.java:50`、`:325`；`backend/src/main/java/com/antshorttv/video/VideoContinuationReferences.java:40`；`backend/src/main/java/com/antshorttv/video/VideoContinuationRunWorker.java:52`；`backend/src/main/java/com/antshorttv/video/VideoContinuationRunRepository.java:28`、`:158`；`backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java:423`。

### M10 项目归档、删除、恢复与权限

**现状**：状态包括COMPLETED和ARCHIVED；updateStatus保存状态与日志，delete软删除项目。未挂接池清理。ProjectPermissionGuard/ProjectAccessResolver主要管租户、可见性与菜单权限；检查到的生成/手动入库链没有统一ARCHIVED写门禁。

**不足**：归档不是全生产链的停止信号；单纯加hook可能边删边创建。内存事件丢失、重复归档、归档后立即恢复都需要明确处理。删除项目后后台已有任务如何收尾也不由项目软删除本身保证。

**影响**：未归属手动资产漏清；共享组误清；新旧归档任务交错误删重新打开项目的资源；用户误以为“已归档”等于“远端已清空”。

**建议**：同事务写项目状态和持久化清理意图，记录生命周期版本；业务新注册/新生成准入与归档共享短锁或等价版本栅栏。后台逐批回收，每次执行前重核状态/版本/占用，恢复时撤销未执行意图。已发出的删除要确认，不能假装撤回；后续按需重建。允许查询、保存已收到结果、取消和必要对账继续执行。

**验收**：归档与create并发、归档与worker并发、重复归档、重启、恢复再归档、已发出删除后恢复、项目软删除、共享组和自由创作隔离。

证据：`backend/src/main/java/com/antshorttv/project/ProjectService.java:267`、`:277`；`backend/src/main/java/com/antshorttv/project/ProjectAccessResolver.java:43`；`backend/src/main/java/com/antshorttv/rbac/ProjectPermissionGuard.java:19`；`backend/src/main/java/com/antshorttv/video/AiVideoTaskService.java:1625`。

### M11 首帧、截图、音色、业务素材库与COS

**现状**：首帧/截图/material图片作为普通引用，进入真人恢复候选时才可能注册；视频截帧保存独立ai_image_result及video_frame_capture。角色音色用URL，不注册Ark资产；可引用不同source_project_id或系统音频。素材库、预览、下载和成片依赖持久文件，而非火山控制面副本。

**不足**：不能仅靠variant绑定覆盖截图和首帧复用；归档若扩大为COS删除会破坏独立截图、历史快照及跨项目音频引用。源URL没有稳定文件时也未必具备可靠重建能力。

**影响**：错误扩大清理边界会从“容量优化”变为业务数据丢失；另一项目声音引用或旧视频制作可能失效。现有media_object虽有checksum字段，不代表所有路径均有可用内容指纹。

**建议**：复用统一引用解析器输出的稳定源版本，而非另建图库。只清远端副本；将缺原文件、无法证明归属的资源列为人工核验，不自动删除。跨项目音频不纳入本次远端资产合并。

**验收**：截帧、首帧作为人像参考可复用；源分镜变化不替换冻结图；归档清理后所有COS字节、历史结果、下载和其他项目音频引用保持不变。

证据：`backend/src/main/java/com/antshorttv/video/VideoTaskReferenceResolver.java:40`；`backend/src/main/java/com/antshorttv/video/VideoFrameCaptureService.java:106`；`backend/src/main/java/com/antshorttv/video/CharacterVoiceVideoReferences.java:44`；`backend/src/main/java/com/antshorttv/material/ProjectAudioService.java:93`；`backend/src/main/java/com/antshorttv/avatar/VirtualAvatarStorage.java:17`。

### M12 运维、状态对账、前端与测试

**现状**：任务中心展示入库阶段；形态面板根据assetId显示虚拟标签；尾片有REGISTERING/REGISTRATION_REQUIRED。池记录库存、错误、最近使用、消费者，但本次搜索未发现面向管理员的完整池状态/解除未知占用接口。

**不足**：成功入库任务与当前远端驻留状态是两个概念；回收后旧任务仍可为SUCCEEDED。未知创建仅按名称唯一匹配恢复，零/多匹配长期保守占位；ACTIVE远端缺失不统一对账。普通consumer历史行不主动清理，且inUse含逐候选扫描历史快照，长期增长后需测性能。worker错误日志偏摘要，用户难区分容量、限速、审核、源文件失败和未知态。

**影响**：无法回答“为什么等、谁占名额、是否可以安全释放”；越激进的清理越依赖正确状态与可恢复操作。盲目将超时UNKNOWN标失败释放，会破坏当前最重要的安全保证。

**建议**：先补只读库存/阻塞原因和审计，再开放受权限控制的核实操作。历史成功记录保留，另显示当前驻留状态；用户刷新状态不触发重新注册。指标至少包括复用率、新建次数、等待时长、重复源数量、UNKNOWN年龄、待清理/在用/不可重建数量、删除确认失败率。

**验收**：用户可区分历史成功和当前已回收；未知核实留证据及操作者；展示不泄露签名URL/密钥；低容量并发与长历史数据性能有量化结果。

证据：`frontend/src/pages/projects/production-workbench/VirtualAvatarPanel.tsx:17`、`:125`；`backend/src/main/java/com/antshorttv/avatar/ArkAssetPool.java:332`、`:339`、`:423`；`backend/src/main/java/com/antshorttv/avatar/ArkAvatarRecoveryWorker.java:24`。

## 4. 跨模块影响与优先顺序

| 组合场景 | 当前风险 | 上线主动清理前的前置条件 |
|---|---|---|
| 归档 + 手动队列/新生成/run | 边回收边新建 | 共用生命周期准入，停止未提交新工作 |
| 手动入库 + 自动恢复 + 普通生成 | 多种身份，复用不连续 | 稳定源版本映射，入口统一查询 |
| 未知创建 + 任务失败 + 池找回 | 池占用恢复但业务任务卡住 | 状态回写与唯一证据核实 |
| STORAGE_FAILED + 回收 + 重试 | 保留旧ID导致重复查失效资源 | 源版本重建及重试保护 |
| run + 远端尾视频开关 | 本地READY不等于远端READY | 单镜/run统一持久准备入口 |
| 自由创作取消 + 项目容量 | 本地终态仍可能占用 | 独立scope说明与远端终态对账 |
| 换图 + 历史快照 + LRU | 旧图仍被任务使用 | 版本级消费者，按具体providerId解绑 |
| 归档恢复 + 正在删除 | 旧清理意图可能影响新工作 | 版本栅栏，已发送删除确认后按需重建 |

实施优先级不是线上故障严重性认定：先做身份/门禁/未知态与尾视频接续这些正确性前提，再做归档驱动回收，最后根据命中率评估普通素材空闲TTL。不能倒序直接启用全量频繁清理。

## 5. 已覆盖与待覆盖

现有测试源码覆盖：外部资源不可删、高水位回收、运行中/未知消费者保护、删除超时继续核实、整批准入、并发最后名额、同路径重签名复用、手动保存失败续存、自动恢复次数与权限。

关键缺口：跨入口源身份、归档准入/恢复竞争、手动UNKNOWN找回后任务恢复、存储失败后远端被回收、远端开关开启时全新连续承接、自由创作未知终态核实、长期热点抖动与公平性。具体案例见`acceptance.md`。

本轮测试结果及验证边界在`verification.md`中记录。无论已有测试是否全通过，上述新增目标尚未实现，也没有生产故障注入结果。

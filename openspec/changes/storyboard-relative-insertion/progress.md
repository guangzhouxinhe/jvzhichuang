# 执行记录

## 正式上线（2026-12-02 16:21，用户明确授权）
- current 已切换到 /opt/antv/releases/storyboard-insertion-20261202，服务 active，部署脚本本机健康检查 UP。
- 后端 SHA256=67f378f3e0219b8f53303a47525e59a863502427feebba91f61ca0e9065e5084；公网 index SHA256=a0eaf562e5051d2010dab36097bb944637bbf7b587aa7bfc73721f3d80776a38，与候选一致。
- V191 迁移成功；上线后幂等表记录数 0，没有为了验收创建真实项目分镜；未触发付费任务，未撤销登录会话。
- 加密备份 /opt/antv/backups/reference-preflight-20261202T082035Z-5cb1be，含数据库/程序/配置并验证完整性；另有停止服务后的 final-database.sql.gz.gpg。
- 回滚程序目录 /opt/antv/releases/references-ui-20261202；保留 V191 表和新增业务记录，不自动恢复旧数据库。
- 候选 MySQL 验证：旧本地库因未发布 V182 历史不匹配失败；全新库因既有历史迁移缺少 initial_script_content 字段失败。使用生产 V190 仅结构及迁移记录副本（不含业务数据）后，V191 增量升级与 21 项候选测试通过。两次环境失败不隐瞒，不修改生产迁移历史。
- 公网主 JS 和分镜 JS 返回 200，部署后 systemd 错误级日志无记录。公网 actuator 路径返回 SPA，不当作后端健康证明。
- 浏览器访问生产工作台跳转登录页，缺少生产业务登录会话，未完成登录态菜单/插入现场验收。此前候选前端 188+6、候选后端 67 项回归通过不替代这一项。
- SSH 会话已退出，本机隔离 MySQL 已关闭。

## 用户要求准备上线后的候选包
- 本地目录 .temp/insertion-release；后端 insertion-candidate.jar，SHA256 67f378f3e0219b8f53303a47525e59a863502427feebba91f61ca0e9065e5084。
- 后端是已核验线上 jar 加局部 javac 输出及 V191，不是完整源码构建。9 个条目变化（含编译行号元数据），其他 jar 条目内容保留且逐项断言。
- 前端基于 failure-memory-release 源码，仅移植 5 个产品文件的插入相关改动，排除 PromptAssistant；构建成功，dist 177 文件，frontend.tar.gz 已生成。
- 测试运行在候选 jar 解包类：插入 21、编辑器查询 27、承接来源 17、快照 2，共 67 通过；不是主工作区类输出。
- 候选前端菜单/页面 188 项通过；失败预览/用户记忆 6 项通过，相关实现文件与基线字节一致。TypeScript 通过；Biome 退出 0（16 warnings/4 infos），antd lint 退出 0（9 个既有静态反馈警告）。
- 修复测试代码多余 exact 选项，主工作区与候选同步；产品实现无此改动。
- release-manifest.json 记录前端逐文件摘要、后端摘要、基线、迁移及回滚说明。组装脚本 scripts/insertion-{candidate.py,candidate-tests.py,frontend-stage.mjs,release-manifest.mjs}。
- 尚未执行候选页面冒烟、候选 MySQL 专项、正式生产备份、上传、迁移或重启。发布前重核基线，完成剩余候选验收和备份；用户当前要求为“准备上线”，本轮未切换生产。

## 发布准备目标收尾
- 线上前端 SHA256 清单保存在 .temp/storyboard-insertion-live-frontend.sha256；本地 failure-memory-release/frontend/dist 177 个文件逐一匹配，线上另有 125 个文件。此前集合摘要差异由额外文件造成，不是本地这 177 个文件内容不一致。
- ScriptWorkflowController.class 基线 SHA256=1ba527e31751f1c08e949347f2adda9d8da336c20d1219e508e98503d59634d6；SaveStoryboardRequest.class=31d68824df29d71a365824f211a33e2d7532f1f35ac7f20aff0a6aebc3636b03。tail-release-0fcaa74 编译输出与已确认线上 jar 的解包内容一致。相关源码差异只有本次新增接口/请求。
- 隔离候选范围与回滚方案已整理到 release-checklist.md。此目标仅发布前核查和范围准备，不制作/部署最终候选包；制品构建、隔离测试、正式备份和上线授权仍是后续发布门禁。
- SSH 会话均已退出，无生产写入、服务重启、数据库修复或付费生成。

## 生产只读核查（2026-12-02，后续目标）
- 密码交互认证成功，未保存凭据；SSH 已退出。未部署、未重启、未修改生产数据库。
- current=/opt/antv/releases/references-ui-20261202，antv active。
- 后端 SHA256=43538b3682c62bbebd212404747ff1cc0ac9ec18660a1182fc2952fea0fdf0de，与本地 reference candidate-02 一致。
- 前端 index.html SHA256=5b12d56fd39e5a75a3e0e695093f02e12f6d9ff1a97a760fe07d1b0e4f7f3524，尚待核对本地前端制品。
- Flyway 最新 V190，成功；V191 尚未占用。
- 按项目/集数统计有 21 组重复序号，非法序号 0、空 episode_id 0。异常集中 tenant=1/project=7。
- 项目 7 的旧 episode 209/210/211 均 RETIRED，分别仍有 9/12/13 条未软删除分镜；有效 episode 212/213 分别有 13/17 条分镜。
- 有效 ACTIVE 且未 retired 的 episode 内重复 shot_no 组数为 0。不能将历史剧集分镜当作当前有效剧集重复数据直接修复。
- 待修复的候选逻辑缺陷：insertStoryboard 目前以 episode_no 选择排序行，会混入同集数 retired episode 的历史分镜。需沿用编辑器查询的有效 episode 身份范围，并新增旧/新 episode 同集数回归；不改生产历史记录。
- 实际唯一索引 uk_storyboard_project_episode_shot 包含 nullable deleted_at，不能保证活动序号唯一；保留事务锁及显式校验。
- 15:38：新增历史 episode/其他 script 同集数回归，修复前明确报重复序号；修复后 H2 与 MySQL 全量 21 项通过。插入范围与编辑器一致按当前 script_id 和 episode_id 筛选，兼容 episode_id 为空的同集旧记录；旧 episode/其他 script 不变，历史锚点拒绝。
- 本地 failure-memory-release/frontend/dist/index.html 摘要与线上入口一致；完整静态资源尚未逐项核对。
- 检出 StoryboardCard 和 storyboard-card-context 混有未发布 PromptAssistant 改动，发布必须按片段隔离。storyboard.tsx/service.ts 与该前端基线的差异集中于本次插入。
- candidate-02 的 sources 保存了 ScriptWorkflowService，但没有 ScriptWorkflowController/Requests，需继续查证更早基线与线上 class 的对应关系，不得假称完整源码可重建。已找到多个本地旧版本路径，可继续比对。
- 本轮隔离 MySQL 已关闭，生产只读会话已退出；目标仍 active，尚未生成最终候选发布包。

2026-12-02：用户开启目标模式，授权实现与本地验收；生产部署仍需另行授权。

## 已实现
- 新增 POST /api/projects/{projectId}/storyboards/insert，旧创建接口保持原合同。
- 锚点 ID、BEFORE/AFTER、现有内容 payload；返回新 ID、episodeNo、shotNo、零基 position。
- V191 storyboard_insertion_request：按租户/项目/用户/请求标识持久化摘要及结果。暂不清理记录，随业务历史保留，避免旧请求重放重新创建。迁移只新增表，旧版本可忽略该表；不在回滚时删除已有分镜。
- 当前实现先资产锁，再项目锁（串行化同项目请求及无剧集的旧数据），再剧集和分镜锁；已有创建入口未改变锁协议。仍需进一步评估整集生成竞争与幂等重放遇到已删除引用的情况。
- 只调整 shot_no；storyboard_no 和旧任务、视频绑定不改写。承接上一镜查询已确认按 shot_no,id 查找。
- 前端新增两行 Dropdown，主题继承；只读时禁用；共用提交锁；复制读取 editor.drafts；超时重试复用键；新 ID 用于跨页定位。

## 最终复验（14:56）
- 最新后端：本机隔离 MySQL 8.4，11 tests，0 failures/errors/skipped；含并发、回滚、权限、旧创建兼容、生成中冲突。
- 最新前端：3 个相关测试文件，197 tests 通过；npm run build、npm run lint（Biome + TypeScript）退出 0。现存 23 个 Biome warning 与 5 个 info 未做无关修改。
- npx antd lint ./src 退出 0，现存 requestErrorConfig 静态反馈 API 的 9 个 usage warning。
- 真实离线工作台：登录测试账户，原 ID 1 前新增得到 9002，原 ID 1 后复制得到 9003，刷新后顺序 9002 / 1 / 9003，两个插入 HTTP 均 200。不调用付费任务。
- 桌面与 375px 窄屏浮层截图位于 .temp/storyboard-insertion-preview/full-desktop.png、full-mobile.png。窄屏菜单 x=86,y=495,width=144,height=72，未超出视口。独立实际组件另验 Escape、外部关闭及键盘打开。
- 新增成功后的刷新传 storyboardId，由后端定位当前页，避免幂等重放原 position 已过时。
- 曾因本机 native memory 不足导致 JVM/构建退出，限制 JVM 内存并串行构建后通过；不是测试断言失败。

## 早期验证记录（下列数量已由最终复验覆盖）
- 初始后端测试先因缺少新 API 编译失败，随后实现通过。
- 本机隔离 MySQL 8.4.0：全量迁移至 V191，StoryboardInsertionTest 7 项通过，包括双请求并发和同键并发重放。库 insertion_test，只监听 127.0.0.1:13317，非生产。
- 前端页面与菜单 181 项通过；后续追加的草稿复制/超时重试 2 项通过。新增只读禁用后需重新全量跑本次相关测试。
- TypeScript 通过；6 个修改实现文件的 Biome lint 通过（后续改动需复验）。

## 发布前未验证边界
- 未检查生产实际索引、历史重复序号及整集重建的真实竞争时序；已有生成准入冲突测试不等于穷尽线上竞争。
- 未对每种媒体/冻结承接绑定做全组合端到端验收。排序 SQL 仅修改 shot_no/updated_at；ID、storyboard_no 和绑定不改写。
- 请求重试键保存在当前挂载页面；刷新/离开页面后不承诺复用旧键。请求不确定时应在当前页面重试。
- OpenSpec CLI 不可用，未执行其规范校验；发布任务仍未授权，未改动生产。
- 任务清单中完整矩阵与生产核查继续保留未勾选，不把局部证据当成全部通过。

## 第二轮目标执行（15:10）
- 新增回归：插入后首帧、选用视频、素材引用、承接设置和冻结步骤快照不变；新行不继承媒体选择；锚点删除后的同键重放不重复创建。
- 最新 MySQL StoryboardInsertionTest：13 tests，0 failures/errors/skipped。
- 相关回归：StoryboardEditorQueryServiceTest 27、VideoContinuationSourceServiceTest 17、VideoContinuationSnapshotTest 2，全部通过。
- 已记录排序消费者和生成准入锁顺序，见 release-checklist.md；普通更新先资产再剧集再分镜，删除通过单行 UPDATE 串行化，仍未穷尽全部竞争时序。
- 已关闭本轮隔离 MySQL。仅添加测试与发布文档，未更改产品实现、未触碰生产。
- 尚未完成：完整新增/复制边界矩阵、真实双用户上下文的并发验证、结构化引用复制的专项集成验证、生产索引/历史数据及 OpenSpec CLI 校验。继续保持目标 active，不据此宣告全部验收完成。
- 15:12 补充：共享插入接口六种锚点位置（首/中/尾各 BEFORE/AFTER）参数化测试通过；最新 H2 共 19 项，0 failures/errors/skipped。MySQL 13 项的记录不包含随后新增六种参数化用例，不能混报。

## 最终本地验收（15:23，覆盖以上待验状态）
- MySQL 全量插入测试 20 项通过：含六位置边界、两个不同用户上下文同键并发及各自重放、结构化引用落库、视频任务记录和冻结步骤不变。
- 用户上下文通过测试线程独立注入，权限解析器为测试替身；此为服务/真实数据库并发验证，不冒充双浏览器真实登录验收。
- 结构化引用保存按现有规则添加 manuallyEdited=true；测试确认节点保持不变，新分镜强制 DRAFT。
- 前端三文件最终 199 tests 通过；含图片/视频/音频引用复制以及切集后插入迟到响应。TypeScript 通过；产品代码自上一轮成功构建后未再修改。
- npx --yes @fission-ai/openspec validate storyboard-relative-insertion --strict 退出 0，Change valid；已补齐原 CLI 校验缺口。
- 分页/承接相关回归仍为本轮 46 项通过。新增发布清单记载源码范围、排序消费者、锁顺序和回滚步骤。
- 本轮目标的本地验收与发布清单已完成。1.2 中生产实际索引/历史数据及第 5 节实际发布仍留作发布门禁，不作为已执行项目；未连接或修改生产，未触发付费任务。

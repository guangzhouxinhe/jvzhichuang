# 发布检查清单

本文件是发布准备，不是上线授权。工作区存在其他变更，禁止直接将当前完整 dist / jar 覆盖生产。

## 变更范围
- 已核实当前生产后端与 .temp/reference-release-20261202/candidate-02/reference-candidate.jar 的 SHA256 一致；本地 .temp/failure-memory-release/frontend/dist 的 177 个文件均在线上存在且逐文件 SHA256 一致。线上额外 125 个文件须保留，不使用删除式同步。
- 后端补充基线：.temp/tail-release-0fcaa74/backend 的 ScriptWorkflowController.class 和 SaveStoryboardRequest.class 分别与已核验线上 jar 中的对应 class 字节一致；对应源码与当前源码差异仅插入入口/请求类型。ScriptWorkflowService 使用 candidate-02 的 sources 基线。
- 禁止直接复制当前 StoryboardCard.tsx / storyboard-card-context.tsx：其中混有 PromptAssistant、CommentOutlined、assistantTarget 和 PromptAssistantProvider 改动。候选仅移植 StoryboardInsertActions 导入/按钮替换、位置参数和回调签名，保留失败预览按用户记忆的线上代码。
- 前端：StoryboardInsertActions、StoryboardCard、storyboard-card-context、storyboard、service。
- 后端：ScriptWorkflowRequests、ScriptWorkflowController、ScriptWorkflowService。
- 新增迁移：V191__storyboard_insertion_requests.sql。需核查线上 Flyway 是否已占用 V191，冲突时不可改写已执行迁移。
- 测试与预览脚本不进入生产发布包。

## 已核查的排序消费者
- StoryboardEditorQueryService：导航与分页按 shot_no,id；storyboardId 可纠正过时页码。
- ScriptWorkflowService：列表按 shot_no,id；插入只顺延 shot_no，不重写 storyboard_no。
- DownloadSourceResolver、StoryboardVideoDownloadService：新下载请求按 shot_no,id。
- ShotProductionService.storyboardsByEpisode：新整集拼接项按 shot_no,id 创建；不重写既有拼接项。
- VideoContinuationSequenceService：新序列按 shot_no,id。
- VideoContinuationSourceService：上一镜按 shot_no desc,id desc 查找。
- video_continuation_step 保存 position_no、predecessor_storyboard_id、source_result_id、snapshot_json；插入不修改已有步骤。

## 锁协议和限制
- 插入：内容资产锁 → 项目锁 → 当前剧集锁 → 生成准入/任务锁 → 分镜锁。
- StoryboardGenerationAdmissionRepository.admit 先锁剧集再操作准入；StoryboardToolDataService.saveEpisodeStoryboards 也先锁剧集。
- 插入持有剧集锁后检查 PENDING/RUNNING 准入任务，存在时拒绝；已有生成完成提交与插入由剧集锁串行。
- 以上是源码核查与局部并发测试，不代表已经穷尽旧入口、删除、所有任务终态转换的竞争组合。
- 旧创建入口继续保持原合同；重复序号不自动修复，插入时拒绝不合法的排序。
- 生产项目 7 保留退役 episode 的历史分镜：候选排序范围必须按当前 script_id 与有效 episode_id（兼容该剧本 episode_id 为空的同集分镜）筛选，不能只按 episode_no；不得通过删除历史分镜绕过此问题。
- 幂等表不自动过期。客户端仅在当前挂载页面保留不确定请求键；刷新页面后先核实是否已创建。

## 发布门禁
- [x] 获取当时线上 release、候选涉及的基线材料、制品摘要、Flyway 历史及实际索引；不宣称整站完整源码可重建。
- [x] 只读检查活动分镜同集重复 shot_no、非法序号与 episode_id 归属；历史记录混入候选查询的问题已本地修复并通过 H2/MySQL 21 项，未修生产数据。
- [ ] 在线上源码基线应用上述最小范围改动，保留已经上线的失败预览功能。
- [ ] 隔离候选包执行相关测试、构建，并核对差异及依赖。
- [ ] 备份数据库、当前制品和配置，记录回滚路径；不可将含密钥配置写入文档。
- [ ] 获得上线授权，先部署兼容后端/迁移，再部署前端；禁止点击付费生成验收。
- [ ] 实测前插/后插、复制、刷新、分页定位及已有视频和承接来源。

## 回滚
回退前后端到备份制品。新增幂等表可保留供旧版本忽略，不删除已创建的业务分镜，也不逆向重排用户数据。数据库回滚需另行评估上线后的写入，不能直接用旧备份覆盖新业务数据。

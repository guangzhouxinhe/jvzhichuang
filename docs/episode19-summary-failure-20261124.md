# 第19集概要失败排查（2026-11-24）

只读核查时间：2026-11-24 17:57:30（服务器数据库时间）。

- antv 服务为 active。
- 分析任务 2，执行 6；概要快照 3，角色场景识别快照 4。
- 第19集《附件里的担保人》，episode_id=20，概要单元 id=21，attempt_no=1。
- 开始 17:38:40，失败 17:38:43。错误码 AI_PROVIDER_ERROR。
- AI 调用记录 id=48，模型 gpt-6.1-sol，耗时 3163ms，transport_outcome=FAILED，business_outcome=NOT_REACHED。
- 上游 /chat/completions 返回 HTTP 502，JSON：{"error":{"message":"Upstream service temporarily unavailable","type":"upstream_error"}}。
- 因而此次失败发生于上游调用环节，未到概要内容校验；当前证据不支持归因于 TXT 分集格式、内容违规、token 超限或请求超时。无法仅据这条响应进一步判定上游内部故障原因。
- 概要共60集，59成功、1失败。第19集角色场景识别已成功。
- 最后核查时角色场景识别53/60成功、无失败，父任务仍 RUNNING，进度80%。
- 前端分集表格通过单元格 title 展示 summaryError，错误未直接展开。
- 源码 retryStage 禁止在排队、执行或结算期间重试；JdbcEpisodeFanoutStore.runnableUnits 选择 PENDING/FAILED/STALE 单元，不选择已成功单元。实际重试的阶段恢复及计费仍需以运行时预估和结果核验。

本次未修改数据库、业务源码或服务器配置，未重启服务、未重试生成、未产生诊断性模型调用。仅读取现有日志和任务记录。

# COS 上传存储类型修正（2026-11-24）

资产图片任务1/执行3上传失败：ITNotSupportOnNonITBucket。env未指定OBJECT_STORAGE_CLASS，应用默认INTELLIGENT_TIERING，桶不支持。

备份env至 /opt/antv/backups/env-before-standard-storage-20261124，权限600；添加用途注释与OBJECT_STORAGE_CLASS=STANDARD，重启antv后active且health UP。未改源码。

原执行失败且已结算378积分（上游产出、存储失败），图片业务状态仍RUNNING。通过现有 /api/tenants/1/ai-executions/3/retry 恢复，响应成功PENDING；没有直接改余额或伪造成功。后续状态需继续验证。

16:50复核执行3仍RUNNING，心跳更新、error_message为空；当前不能认定图片已恢复。

16:51:32 重试终止：执行3与图片任务1均FAILED，上游错误 chunked transfer encoding, state: READING_DATA，属于响应传输中断。此次未到COS入库验证；未自动继续重试以避免重复供应商费用。

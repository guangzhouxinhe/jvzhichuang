# 标准存储元数据校验修复（2026-11-24）

新项目2的图片执行21/37/47均因原始对象元数据校验失败而重复生成，最终失败。COS实查 original.png 存在，HEAD不返回x-cos-storage-class，LIST返回STANDARD。metadata()原样返回null，verifyOriginal将其与配置STANDARD比较导致误报。

最小修复：ObjectStorageService.metadata 将缺省/空存储类型归一为STANDARD，保留大小/MIME/非标准类型验证。新增StandardStorageMetadataTest。21项存储测试通过，mvn package通过。初次新测试缺PutObjectResult mock已修正。

修复包已上传 /opt/antv/standard-metadata-fix.jar，尚未切换。检查时仍有2个SCRIPT_AI_OPERATION运行和27个排队，避免中断用户长剧分镜任务。上线前需确认运行任务结束、备份旧JAR，切换并验证真实媒体登记/CI展示链路。已有上传原图可作为恢复依据，避免再次生成。当前代码未自动恢复已有失败任务。

A: backend/src/test/java/com/antshorttv/storage/StandardStorageMetadataTest.java、本文件。
M: backend/src/main/java/com/antshorttv/storage/ObjectStorageService.java。
D: 无。未修改规范文件。

用户授权上线。发布前临时推迟PENDING/RETRY_WAIT的next_run_at并保存恢复SQL于 /opt/antv/backups/standard-metadata-20261124/resume-queue.sql；等待RUNNING自然结束。旧JAR备份backend.jar。新JAR SHA256 f78f979def54da635eeaa960fbfa3e37834ffe97c735cf84cfe1c918cc2ec513。

上线完成：RUNNING清零后停止服务，替换当前backend JAR并启动。health UP、服务active、公网200；恢复队列后临时暂停记录0。失败任务未自动重试；已有原图恢复及CI全链路尚未验收。回退使用备份backend.jar，先安全排空运行任务再停服替换，不覆盖数据库。

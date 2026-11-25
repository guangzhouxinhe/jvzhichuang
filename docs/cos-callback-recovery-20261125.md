# COS 权限生效验证与标准存储回调修复

## 实测

- 使用 CVM 当前角色临时凭据，图片队列查询成功，队列 Active。
- DescribePicProcessBucket 仍 AccessDenied，但创建、查询图片任务及读写输出主链路成功。
- 使用已有 task-8 原图生成独立 maintenance/cos-check-20261125/task8-thumb.png；CI job c76f12e6ae8a011f19368012a3e372772 成功，下载解码 320×213、84498 字节。未调用模型，未覆盖业务图。

## 修复

万象回调校验直接读取 COS storage-class 响应头，STANDARD 对象缺省头被视为不匹配，重复复制后仍报错。归一化缺省/空白为 STANDARD，保留 ETag、大小、MIME 及非标准存储转换校验。

- M: backend/src/main/java/com/antshorttv/storage/CloudInfiniteProcessingService.java
- A: backend/src/test/java/com/antshorttv/storage/StandardStorageCallbackTest.java
- A: 本文。
- D: 无。规范文件、前端和数据库结构未修改。
- 新测试先复现 3 个缺省/空白失败，修复后存储测试 28 项通过；后端 package 通过。前端 lint/tsc、antd 检查通过（原有告警）。

## 线上数据与部署

- 备份 /opt/antv/backups/cos-state-20261125.sql 后，在事务中以任务 ID、执行关联、执行 FAILED、当前形态 owner 为约束，同步任务 2/3/8 与形态 1/2/30 为 FAILED，各 3 行；未改积分或原图。
- 确认无 RUNNING/PENDING/RETRY_WAIT 执行后替换当前后端包，保留前端提示词润色版本。
- 新 JAR SHA256 b70c9a704b208f6fd55a4c269e9e1e1059dd2675392f635b792d12a38160099a。
- 旧 JAR /opt/antv/backups/before-cos-callback-20261125.jar；回退前同样排空任务，停服恢复该包后启动并检查健康。

## 尚未完成

- 历史结果 19–24 的 ai_image_result 已被旧失败清理路径删除，media_object 已 RETIRED、处理任务 CANCELED，不能简单改成成功。原图保留，恢复需独立、受控重建结果关联并实际完成回调与展示验证。
- 通用运行异常导致执行失败但图片业务状态未同步的代码根因仍需修复；本次仅纠正已确认历史状态。
- SDK 实测成功不等于应用真实回调端到端已验收；本次尚未代用户生成新图。

部署后确认：antv active、health UP、启动日志无 ERROR；执行 FAILED 但图片任务 RUNNING 的记录数为 0。

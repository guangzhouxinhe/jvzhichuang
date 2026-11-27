# 视频结果上传冲突修复（2026-11-25）

## 原因

任务 3（项目 2、分镜 26、执行 82）的供应商视频已生成，且第一次已上传 COS。第一次发布失败发生在封面截帧，COS 返回 FunctionNotEnabled：媒体处理服务未开通。后续重试重新写同一不可覆盖原始视频，返回 409 FileAlreadyExists。

## 修复

- ObjectStorageService.uploadFile 保留原图/原视频防覆盖；遇到 COS 409 后，核对同一 key 的 MIME、长度，并流式逐字节比较本次文件与已存对象。完全一致才复用；不一致或无法验证仍报错。
- 普通 PUT 与 TransferManager 均覆盖，并正确关闭读取流。
- 用户已开通腾讯云媒体处理。
- 仅替换线上 ObjectStorageService.class，保留线上其他修改。类 SHA256：eef0ff388722ba7919abac46458da81b4eafc22cc255b06116b454035594a731。

## 恢复与验证

- 原任务 3 重新进入查询和结果处理流程，external_task_id 保持不变，没有重新提交生成。临时延长处理窗口后恢复原 submitted_at。
- 任务 3 / 执行 82 均 SUCCEEDED，执行进度 100。
- 视频结果 1 ACTIVE，文件大小 10,078,269 字节。
- 封面 30 ACTIVE；ORIGINAL READY（102,148 字节），DISPLAY_IMAGE_SLIM READY（79,653 字节）。
- 结算与恢复前一致：SETTLED 2512.566 积分，释放 2395.02312 积分。
- 应用健康检查 HTTP 200。
- 30 项存储及封面回归测试通过（本机内存受限，使用已编译测试单进程运行 surefire:test）。

## 备份

服务器 /opt/antv/maintenance-video-replay-20261125 保存 backend-before.jar、backend-patched.jar、task-before.sql、execution-before.sql 和校验日志。恢复过程中没有删除或覆盖 COS 原视频，没有调整积分账本。

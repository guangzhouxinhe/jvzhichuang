# HappyWan 标准版接入

## 官方接口

- [创建任务](https://platform.qianwenai.com/docs/api-reference/video-generation/happywan-video/create-task)：北京区使用 `https://maas.qianwenaiapi.com/api/v1`，模型 ID 为 `happywan`。将工作空间 API Key 放在 `Authorization: Bearer …`，提交时加 `X-DashScope-Async: enable`。
- [查询结果](https://platform.qianwenai.com/docs/api-reference/video-generation/happywan-video/query-result)：提交后保存 `output.task_id`，后台每隔至少 15 秒查询。HTTP 200 只表示查询成功，终态取 `output.task_status`。成片链接有效期为 24 小时，成功后转存到项目或自由创作的对象存储。
- [模型计费](https://platform.qianwenai.com/docs/models/happywan#hwh-04)：480P、720P、1080P 的输入和输出视频同档同价，分别为 ¥0.30、¥0.60、¥1.20/秒。按上游 `usage.duration` 结算总秒数，按 `usage.output_video_duration` 展示成片时长；无法确认用量时保留积分待核对。

分镜和自由创作共用适配器。本次接入文生视频、首尾帧请求和多模态参考生视频。首尾帧和参考素材不能混用，分镜已有正式参考素材时优先使用参考模式。上游视频编辑、延长是独立工作流，本次未开放。提交开始后站内继续轮询，避免取消本地记录后漏掉上游结果。

## 生产启用

1. 随后端发布执行 `V235__happywan_video_model.sql`。它注册供应商、视频模型和价格，模型默认停用，不切换项目默认模型。
2. 在北京区工作空间开通 `happywan`，通过平台管理给 `QIANWEN_HAPPYWAN` 配置 API Key。供应商的“测试连接”只读异步任务列表，不会创建视频。
3. 确认积分费率（初始值 63、126、252 积分/秒）后启用模型。验收时用单条短任务检查上游任务 ID、轮询状态、对象存储成片和积分流水。

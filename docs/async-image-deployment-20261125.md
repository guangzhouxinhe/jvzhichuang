# 异步生图上线验收（2026-11-25）

## 发布
- 实施提交 fcb2925；签名 URL 修复提交 8ff57af。提交正文逐项列明 A/M/D。
- 当前后端 /opt/antv/releases/20261125-8ff57af/backend/ant-short-tv-backend-0.1.0-SNAPSHOT.jar，current 指向该 release。
- SHA256 9a4cf263bfbae4ae186504232f78cad6d206d4bf0aff849db17193cd6bc074ed。
- 前端沿用原发布；域名 https://aigc.h-xz.cn；HTTPS、Cookie、CI 回调配置保留。
- V179 已迁移成功。新增异步 env 指定 provider 1、源桶 sub2api-images-1418200553、ap-guangzhou、images/；enabled=true。
- 数据库/env 备份 /opt/antv/backups/before-async-fcb2925；恢复验收任务前快照 /opt/antv/backups/async-business-fcb2925/before-recovery.sql。

## 验收证据
- 源桶两张新测试图签名 HEAD、条件服务端 CopyObject、目标校验和解码均成功。
- 业务任务：自由创作 id=1/execution=74，上游 imgtask_e78675afbada4a058bdfb79d2320bc12；工作台 task=11/execution=75，上游 imgtask_b2e63c228fbd48a3af1166de49272fa0。
- 初版遇到网关实际返回 S3 签名参数，严格 URL 校验拒绝；修复仅允许已知签名字段且持久化时剥离参数。没有重新生成。
- 只恢复上述两个任务的原查询与原预占状态；每个 execution 的 ai_call_log 均为 1。各结算 126 积分，释放 0，未重复预占/扣费。
- 自由创作 SUCCEEDED，1 个输出，原图 HTTP200 image/png 1710674 字节，缩略图 HTTP200 image/webp 2504 字节。
- 工作台原图已复制，result=25，任务处于 RENDERING（接口 RUNNING），原图 READY；积分 SETTLED。
- 两个 DISPLAY_IMAGE_SLIM 均被腾讯 CI 拒绝：InvalidArgument / You should turn on the imageSlim function switch。LIST_THUMBNAIL 成功 READY。

## 当前未完成 / 继续入口
工作台展示图仍未完成，不能宣称整体验收通过。业务桶 jvzhichuang-1300885142 需要开通独立 imageSlim 极智压缩功能；异步图片处理开关不是此开关。现有 ImageDisplayRenditionPlanner 固定使用 imageSlim，没有配置切换项。开通后应重试原展示图任务并验收 result25 ACTIVE/task11 SUCCESS，不能重新提交模型生图。自由创作原图可用，但其 DISPLAY_IMAGE_SLIM 也应补处理。
服务器验收脚本 /opt/antv/backups/async-business-fcb2925/check.py poll 只查询原任务；脚本内部读凭据，不输出凭据。不要打印 upstream-latest.json 全文（含签名 URL）。
未配置/验收 gpt-image-2.6；现有模型仍为 gpt-image-2。未做真实参考图生成。

## 本地验证
- 初版 55 项相关测试 + Maven package 成功；签名修复在隔离目录基于 fcb2925 构建，10 项针对性测试成功。
- npm run lint 成功（14既有警告/4提示）；antd lint 成功（9既有用法警告）。
- 另一个任务同期修改视频配置并构建，修复包隔离构建，未包含其未提交改动。
- CLAUDE.md/CODE_OF_CONDUCT.md 未修改。

## 回退
先停止新提交并处理在途任务，再切换旧 release。保留 V179 与上游任务号，不删除表，不重放付费生成。仅关闭 async enabled 会让新请求走旧同步接口，不应把它当成已验证可用回退路径。

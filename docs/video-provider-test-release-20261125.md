# 视频服务商测试修复上线（2026-11-25）

用户授权修复上线，目标服务器 106.52.2.124。

- 当前发布目录：/opt/antv/releases/20261125-8ff57af。
- 原后端只测试 TEXT_GENERATION。线上 Fast、Mini 模型及 VIDEO_GENERATION 均启用，归属 provider_id=5（VOLCENGINE_ARK）。
- 在现有后端 JAR 内仅更新 PlatformAiManagementService.class 和 SeedanceArkVideoProviderAdapter.class，未执行数据库迁移。
- 修复文本优先选择、取消过早 limit 1；Ark 视频连接通过带鉴权的 GET 任务列表检查，并校验 items 数组及设置 15 秒超时。
- 修正模型 ID 4 的接入点多余空格：ep-20261125153435-rdw48；修改前记录保存于服务器备份目录 mini-before.tsv。
- 后端已重启，systemctl is-active antv=active；本机及 HTTPS 公网 /api/public/capabilities 均 HTTP 200。
- 使用服务器保存的加密 Key、实际 AI_SECRET_KEY 和已部署视频适配器运行只读探针，VIDEO_CONNECTION_SUCCESS，退出码 0。临时凭据配置已删除。未调用收费生成，未登录管理 API 复测按钮。
- 本地相关测试 34 项通过。

## 备份及回退

服务器目录 /opt/antv/maintenance-video-test-20261125（700），包含 backend-before.jar、backend-patched.jar、mini-before.tsv。回退前核对 current 发布目录未变化，恢复 backend-before.jar 到后端 JAR 并保留 antv 所需权限，重启 antv 并检查健康接口。Mini 接入点空格修复无需随程序回退。

本次采用类补丁发布；后续完整构建发布必须包含对应源代码修复，避免覆盖。

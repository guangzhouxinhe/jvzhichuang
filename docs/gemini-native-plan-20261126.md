# 信计 Gemini 原生生图实施计划

依据：用户提供的 gemini-native-image-api.md，2026-11-26；用户已确认“计划并执行”。

目标：仅对 Gemini 图片请求使用原生 generateContent 协议，保留既有文本、GPT 异步生图、COS 入库及计费流程。

- [ ] 新增 GeminiNativeImageClient：x-goog-api-key 鉴权，模型编码放 URL，contents/inlineData 请求及响应转换；支持文生图和参考图，严格 Base64 校验，参考图限制 20 MiB，不跟随重定向、不携带网关凭据下载参考图。
- [ ] GeminiAdapter 两个 image 重载转交新类；保留文本适配。请求超时采用可配置 180 秒，连接 10 秒，不自动重试付费请求；核对执行器续租。
- [ ] 服务商测试允许 Gemini IMAGE_GENERATION，通过 GET /v1beta/models 检查模型可见性，不以此宣称真实生图成功。
- [ ] 新增本地 HTTP 服务测试：路径/鉴权、请求参数、参考图、混合文本图片响应、snake_case 响应、无图/非法 Base64、401/429、模型可见性。
- [ ] 隔离构建并运行相关测试；仅提交本次改动，提交列明 A/M/D。保留同期视频/存储/前端未提交修改。
- [ ] 线上读取当前配置，备份 release 与模型配置；确认模型列表后更新真实模型编码为 gemini-image，保留显示名称。独立 release 部署后端，保留当前前端链接。
- [ ] 验证连接测试及一张最小生图的完整业务链路，记录返回图片、COS 状态和结算；不重复自动提交超时任务。保留回滚脚本、原配置与发布证据。

涉及旧文件：GeminiAdapter.java、PlatformAiManagementService.java（仅测试分支）。新增协议类、测试和部署文档。无数据库迁移，无密钥写入 Git。

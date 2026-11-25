# 原始提示词编辑与 AI 润色

## 范围与交互

- 角色资产“原始提示词”编辑器默认高度 240px，最小 120px，查看和编辑状态均支持纵向拖动。
- 编辑时显示修改意见（最多 2000 字）和 AI 润色按钮。润色基于当前草稿，成功仅回填草稿，由原有保存按钮持久化。
- 失败保留草稿；请求期间更改草稿或编辑锁变化时不覆盖新内容；取消或切换资产卸载组件后忽略旧响应。
- 复用项目剧本解析的 `ProjectAiConfigService.resolveModelId(tenantId, projectId, "TEXT")`，不硬编码模型。
- 新增 POST `/api/projects/{projectId}/visual-prompts/polish`，校验项目 ELEMENT:EDIT 权限、输入长度和模型输出完整性。
- 与现有自由创作润色一样经 AiInvocationService 记录调用；未新增独立积分预占/结算工作流。真实模型调用和线上部署尚未验证。

## 文件清单

修改（M）：
- frontend/src/pages/projects/production-workbench/AssetVisualPromptEditor.tsx：挂载独立辅助组件，保留人工保存逻辑。
- frontend/src/pages/projects/production-workbench/AssetVisualPromptEditor.module.css：解除高度压缩并开放纵向缩放。

新增（A）：
- frontend/src/pages/projects/production-workbench/AssetPromptPolish.tsx
- frontend/src/pages/projects/production-workbench/AssetVisualPromptEditor.test.tsx
- backend/src/main/java/com/antshorttv/script/AssetPromptPolishController.java
- backend/src/main/java/com/antshorttv/script/AssetPromptPolishService.java
- backend/src/test/java/com/antshorttv/script/AssetPromptPolishServiceTest.java
- docs/asset-prompt-polish-20261125.md

删除（D）：无。CLAUDE.md、CODE_OF_CONDUCT.md、生成服务代码和数据库未修改。

## 验证

- 前端编辑器及 settings 回归：78 项通过。
- 后端新润色服务和自由创作润色回归：11 项通过。
- npm run lint：通过，保留原有 14 warning、4 info。
- npx antd lint ./src：完成，只有原有 requestErrorConfig.ts 的 9 项静态反馈 API 告警。
- npm run build：通过。
- 未启动真实浏览器验收拖动效果，未调用线上付费模型，未部署。

## 回滚

对此次独立提交执行 git revert 即可回滚；没有数据库迁移或线上数据变更。

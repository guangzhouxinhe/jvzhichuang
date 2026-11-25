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

## 线上发布（2026-11-25）

- 用户授权部署后，重新构建后端，发布代码版本 `0a74ba4`。
- 新发布目录：`/opt/antv/releases/20261125-0a74ba4`；`/opt/antv/current` 已切换到此目录。
- 后端 JAR SHA256：`c87b3584277a3f947ca48264a2bfb19dae683bb5b0f3b577aa80bf70404f1aa2`；上传后校验一致。
- 旧发布目录 `/opt/antv/releases/20261124-ee9fa8a` 完整保留；旧指针记录于 `/opt/antv/backups/prompt-polish-20261125/previous-release.txt`。
- 切换前再次确认 ai_execution_task 的 RUNNING/PENDING/RETRY_WAIT 合计为 0，随后停服、切换链接并启动。无数据库或环境变量改动。
- 前端保留旧哈希静态资源，支持已打开页面继续加载。
- 服务 active，health UP；启动日志未发现 ERROR/Exception；公网首页 200，引用 `umi.db6d77c8.js`，资产 settings chunk 返回 200 且含新润色接口路径。
- 验收入口：http://106.52.2.124/ 。未代用户调用真实付费润色或保存资产，交互由用户验收。
- 线上回退：确认无活动任务后停止 antv，将 current 原子切回上述旧发布目录，再启动并检查 health；无需回滚数据库。

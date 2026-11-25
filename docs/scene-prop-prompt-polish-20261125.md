# 场景与道具复用提示词编辑、AI 润色

场景与道具的“原始提示词”页复用角色已有编辑器：可调整文本框高度，点击编辑后输入修改意见，AI 结果只回填草稿，保存才持久化。沿用项目文本模型及现有后端权限和接口。保持主要形态提示词编辑语义。

保存回填按 CHARACTER/SCENE/PROP 隔离，避免各类资产中相同 ID 导致串改；组件 key 加入类型，切换资产不会接收旧润色结果。

M:
- frontend/src/pages/projects/production-workbench/settings.tsx：三类资产挂载同一编辑器、按类型回填。
- frontend/src/pages/projects/production-workbench/AssetVisualPromptEditor.tsx：区域标签随资产类型显示。
- frontend/src/pages/projects/production-workbench/settings.test.tsx：场景、道具编辑及保存回归。
A: 本文。
D: 无。后端、数据库、CLAUDE.md、CODE_OF_CONDUCT.md 无改动；未包含异步生图工作区文件。

验证：编辑器及设置页 80 项测试通过；npm run lint（Biome + TypeScript）通过，保留原有 14 warning / 4 info；antd lint 仅原有 9 项告警。构建结果见执行记录。

尚未部署、未调用真实模型；回滚此独立提交即可恢复原前端行为。

生产构建通过：umi.263264fd.js，settings.1fa34ba3.async.js。

## 部署记录

用户授权后已发布前端 eb072e5 至 /opt/antv/releases/20261125-eb072e5-frontend，当前 frontend/dist 链接指向此目录。
旧前端保留在 /opt/antv/releases/20261125-0a74ba4/frontend/dist-before-eb072e5；新目录保留旧哈希资源。回退时将 dist 链接切回该旧目录。
上传包 SHA256 cec2763bce7460a9bdb6573dd8f420ba7c70a2c4f36f6f9f7aa420ea56f82fae，本地和服务器一致。
公网首页 200 且引用 umi.263264fd.js，新 settings chunk 200 且含润色接口；后端 health UP，无重启、无数据库改动。异步生图未完成代码未包含在此次发布中。
未代用户执行付费润色或保存资产，实际交互留待用户验收。

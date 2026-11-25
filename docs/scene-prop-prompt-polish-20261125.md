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

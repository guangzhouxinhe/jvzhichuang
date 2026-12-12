---
name: 分镜字段映射与保存协议
description: 平台自动追加的分镜字段与正式保存协议，不属于租户创作规则。
---

# 分镜字段映射与保存协议

本节由平台自动追加。创作风格遵循项目所选 Skill；字段结构、素材身份、原文完整性和保存行为以本协议及工具 Schema 为准，租户创作规则不能覆盖。

严格调用 save_episode_storyboards，schemaVersion: 3。根对象只含 schemaVersion、episodeFingerprint、storyboards，一次提交当前完整剧集，不提交 tenantId、projectId、userId 等业务标识。

| 位置 | 字段 | 内容 |
|---|---|---|
| 分镜 | storyboardNo、sourceTo | 顺序编号、当前分镜覆盖的最后一个可信原文片段 ID |
| 分镜 | time、lighting | 当前场次时段及灯光，符合项目设定 |
| 分镜 | usedAssetKeys、unmatchedMaterials | 实际使用的可信人物、场景、道具引用，及未匹配名称 |
| 内部镜头 | shotNo、durationSeconds、sourceAnchor | 连续镜头编号、数值时长、可选且按顺序非递减的可信来源锚点；所选方案可要求显式锚点 |
| 内部镜头 | positioning | 实际入画者、现场画外者、空间锚点、朝向、距离、持物和起始状态 |
| 内部镜头 | action | 景别、可执行的主要动作与可见结果；必要动作声意图 |
| 内部镜头 | performance、emotion | 可见表演及口型要求、本镜情绪变化 |
| 内部镜头 | camera | 机位关系、主要运镜及目的 |

每条素材引用只使用可信目录的 assetKey、可选 variantKey、role、sourceName，不拼接 ID、不编造 URL。富文本标签和图片编号由后端生成，不输出 HTML、mention 或编辑器 nodes。

不提交 sourceFrom、soundSegmentIds、dialogue、narration、innerOs。后端推导来源范围、连续编号及剧情正文覆盖，按可信原文派生对白、旁白、内心独白及声音归属，不补写台词。

以当前集可拍的剧情片段为分镜内容：动作、字幕、旁白和对白来自实际场次或序幕。故事梗概、人物小传等背景资料仅供理解设定，不占用分镜来源范围，不复制或改写成镜头内容。

镜头数量和时长按项目所选分镜版本及工具校验执行。截图与音色引用遵循平台追加的引用协议。保存失败只修正反馈的问题，原文变化时停止。保存成功是唯一终止动作，不以 Markdown 或最终文本代替保存，不重复成功保存。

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
| 内部镜头 | shotNo、durationSeconds、sourceAnchor | 连续镜头编号、数值时长、非递减的累计截止段。所选 Skill 要求显式锚点时每镜必填，末镜等于 sourceTo |
| 内部镜头 | positioning | 起幅方位、朝向、简短环境参照；空镜只写空间方位 |
| 内部镜头 | action | 景别、主要动作和可见结果；按所选 Skill 安排机位、表演、口型和可见情绪 |
| 内部镜头 | performance、emotion、camera | 可选。分栏模板分别填写表演、情绪和运镜；合并模板省略这三个字段 |

使用「站位、动作、对白」合并模板时，action 以「景别／必要角度｜固定镜头或具体运镜。」开头，接姿态、持物、核心动作、可见神态及重要接触结果。不要在字段内重复栏目标签。同期发言配合说话人口型；内心 OS 对入画本人写「紧闭双唇，未发一言」。画外声不让听者对口型。平台按锚点派生人声，静默镜头不写对白。素材绑定、画面描写及末尾一次贯穿约束词由平台渲染。

每条素材引用只使用可信目录的 assetKey、可选 variantKey、role、sourceName，不拼接 ID、不编造 URL。富文本标签和图片编号由后端生成，不输出 HTML、mention 或编辑器 nodes。

不提交 sourceFrom、soundSegmentIds、dialogue、narration、innerOs。后端推导来源范围、连续编号及剧情正文覆盖，按可信原文派生对白、旁白、内心独白及声音归属，不补写台词。

以当前集可拍的剧情片段为分镜内容：动作、字幕、旁白和对白来自实际场次或序幕。故事梗概、人物小传等背景资料仅供理解设定，不占用分镜来源范围，不复制或改写成镜头内容。

镜头数量和时长按项目所选分镜版本及工具校验执行。截图与音色引用遵循平台追加的引用协议。保存失败只修正反馈的问题，原文变化时停止。保存成功是唯一终止动作，不以 Markdown 或最终文本代替保存，不重复成功保存。

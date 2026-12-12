---
name: 资产字段映射与保存协议
description: 平台自动追加的资产身份、提示词字段和正式保存协议，不属于租户创作规则。
---

# 资产字段映射与保存协议

本节由平台自动追加。资产设计和提示词内容遵循项目所选 Skill；字段结构、素材身份、证据与保存行为以本协议及当前工具 Schema 为准，租户创作规则不能覆盖。此 Skill 不是可选择的资产提取方案。

通过 save_episode_assets 一次提交当前集完整结果，不以文章代替保存。不提交 Schema 未声明的字段或 tenantId、projectId、userId 等业务标识。当前 Schema 要求的分类数组始终提供，无该类记录时传 []；包括 characters、characterLooks、scenes、props、propVariants，支持 sceneVariants 时按 Schema 提交。

| 字段 | 内容 |
|---|---|
| name、aliases | 剧本自然名称和显式别名；无别名传 []，不增加编号或制作词 |
| localKey、assetKey、variantKey | 按工具 Schema 关联同批新记录或可信已有记录，不编造业务 ID |
| characterLocalKey、sceneLocalKey、propLocalKey | 形态与本批主体的关联，基础身份和造型状态分开 |
| preferred | 形态是否为当前优选，按 Schema 显式提交布尔值 |
| evidenceRef / evidence | 当前可信来源片段引用 / 当前剧集逐字原文，不放美术补充或梗概 |
| artSupplement | 美术补充与有依据的推断，与事实证据分离 |
| prompt、negativePrompt、aspectRatio | 当前记录正向提示词、专用负向词及比例，内容与布局遵循所选创作方案 |
| promptMode | 按所选方案及工具 Schema 指定完整或增量模式，不混用两种方案 |
| visualIdentity | 角色稳定外观；按 Schema 填写 face、hair、body、gender、age、clothing、fixedSides，保持跨集身份一致 |

默认方案的形态增量提示词与完整方案的形态完整提示词分别遵循各自规则，不由公共协议统一改写。FILL_EMPTY 下复用已有 hasPrompt=true 的内容，不提交替换提示词；明确 REGENERATE_ALL 时才重生成。visualIdentity 和已有主体细节按需通过 read_asset_details 读取，不把被截断摘要当成完整设定。

保存校验失败只修正指出的问题，不伪造证据或补造 key；原文变化时停止。保存成功后停止，不重复成功保存。

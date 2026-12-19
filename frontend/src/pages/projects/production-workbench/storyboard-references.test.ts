import { describe, expect, it } from 'vitest';
import { hydratePromptDocument, parsePastedPrompt, parsePromptAssetMarkers, promptClipboardText, withFirstFrameReference, withPromptToolReferences, promptNodeText } from './storyboard-references';
import type { StoryboardAssetReference, StoryboardPromptDocument, StoryboardShot } from './service';

describe('storyboard prompt references', () => {
  const binding = { assetType: 'CHARACTER', assetId: 7, assetName: '方素兰', variantId: 71, variantName: '黑色西装', resolutionStatus: 'RESOLVED',
    imageUrl: '/test.png', referenceRole: 'VISIBLE', sortOrder: 0, sourceType: 'MANUAL', lockedByUser: true } satisfies StoryboardAssetReference;

  it('restores exact asset names in an action-only paste but never guesses a shape or links quoted text', () => {
    const text = '方素兰走进恒远集团办公室，把手机放在桌上。门牌写着“恒远集团办公室”。';
    const bindings: StoryboardAssetReference[] = [binding,
      { ...binding, assetType: 'SCENE', assetId: 8, assetName: '恒远集团办公室', variantId: 81, variantName: '夜景' },
      { ...binding, assetType: 'PROP', assetId: 9, assetName: '手机', variantId: 91, variantName: '黑色' },
      { ...binding, assetType: 'PROP', assetId: 9, assetName: '手机', variantId: 92, variantName: '白色' },
    ];
    const { nodes } = parsePastedPrompt(text, { bindings, characters: [], reservedDurations: new Set() });
    expect(nodes.filter(node => node.type === 'mention').map(node => node.variantId)).toEqual([71, 81]);
    expect(nodes.at(-1)).toEqual({ type: 'text', text: '，把手机放在桌上。门牌写着“恒远集团办公室”。' });
  });

  it('round-trips an exported formal marker inside the existing material section', () => {
    const bindings = [binding, { ...binding, variantId: 72, variantName: '白色西装' }];
    const original = '【人物】\n<[[角色:方素兰 / 黑色西装]]>对应[[角色:方素兰 / 黑色西装]]。';
    const nodes = parsePastedPrompt(original, { bindings, characters: [], reservedDurations: new Set() }).nodes;
    expect(nodes.filter(node => node.type === 'mention').map(node => node.variantId)).toEqual([71, 71]);
    expect(promptClipboardText({ version: 3, nodes }, bindings)).toBe(original);
  });

  it('groups ordinary dialogue and does not interpret action times, door signs, or markers inside speech', () => {
    const text = '镜头12s\n停顿3秒\n门牌：“营业中”\n“我知道了。”\n助理：“方董说的是[[角色:方素兰]]？”';
    const { nodes } = parsePastedPrompt(text, { bindings: [], characters: [], reservedDurations: new Set() });
    expect(nodes[0]).toEqual({ type: 'text', text: '镜头12s\n停顿3秒\n门牌：“营业中”\n' });
    const dialogues = nodes.filter(node => node.type === 'dialogue');
    expect(dialogues).toEqual([
      expect.objectContaining({ text: '我知道了。', speakerResolution: 'UNCONFIRMED' }),
      expect.objectContaining({ text: '方董说的是[[角色:方素兰]]？', speakerName: '助理', speakerResolution: 'UNCONFIRMED' }),
    ]);
    expect(dialogues[0].shotId).toBe(dialogues[1].shotId);
    expect(nodes.some(node => node.type === 'mention' || node.type === 'duration')).toBe(false);
  });

  it('recognizes one duration per shot heading and warns about unmatched materials', () => {
    const text = '场景：机场出口\n道具：箱子\n镜头2：2s\n镜头时长：3秒\n镜头2 (4秒)';
    const { nodes, unresolved } = parsePastedPrompt(text, { bindings: [], characters: [], reservedDurations: new Set() });
    expect(unresolved).toEqual(['机场出口', '箱子']);
    expect(nodes.filter(node => node.type === 'duration')).toEqual([expect.objectContaining({ seconds: 2 })]);
    expect(nodes.map(promptNodeText).join('')).toBe(text);
  });

  it('converts typed asset markers to bound mentions and keeps line breaks', () => {
    const result = parsePromptAssetMarkers('动作：[[角色:方素兰]]走进[[场景:机场]]。\n下一镜。', [
      { assetType: 'CHARACTER', assetId: 7, assetName: '方素兰', sourceName: '方素兰', variantId: 71,
        variantName: '默认形态', resolutionStatus: 'RESOLVED', referenceRole: 'VISIBLE', sortOrder: 0,
        sourceType: 'MANUAL', lockedByUser: true },
      { assetType: 'SCENE', assetId: 8, assetName: '机场', sourceName: '机场', variantId: 81,
        variantName: '夜景', resolutionStatus: 'RESOLVED', referenceRole: 'VISIBLE', sortOrder: 1,
        sourceType: 'MANUAL', lockedByUser: true },
    ]);

    expect(result).toEqual([
      { type: 'text', text: '动作：' },
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 71,
        assetType: 'CHARACTER', assetId: 7, variantId: 71, displayName: '方素兰 / 默认形态', bindingSource: 'FORMAL' },
      { type: 'text', text: '走进' },
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 81,
        assetType: 'SCENE', assetId: 8, variantId: 81, displayName: '机场 / 夜景', bindingSource: 'FORMAL' },
      { type: 'text', text: '。\n下一镜。' },
    ]);
  });

  it('leaves unresolved and ambiguous typed markers as text', () => {
    const result = parsePromptAssetMarkers('[[角色:未知]] [[道具:手机]]', [
      { assetType: 'PROP', assetId: 1, assetName: '手机', sourceName: '手机', variantId: 11,
        variantName: '黑色手机', resolutionStatus: 'RESOLVED', referenceRole: 'VISIBLE', sortOrder: 0,
        sourceType: 'MANUAL', lockedByUser: true },
      { assetType: 'PROP', assetId: 1, assetName: '手机', sourceName: '手机', variantId: 12,
        variantName: '白色手机', resolutionStatus: 'RESOLVED', referenceRole: 'VISIBLE', sortOrder: 1,
        sourceType: 'MANUAL', lockedByUser: true },
    ]);

    expect(result).toEqual([{ type: 'text', text: '[[角色:未知]] [[道具:手机]]' }]);
  });

  it('does not duplicate a source speaker prefix and keeps its exact text', () => {
    for (const text of ['Serena: No...', 'Serena：No...', '  Serena : No...', 'Serena (laughs): No...', 'Serena（笑）：No...']) {
      expect(promptNodeText({ type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7,
        speakerName: 'Serena', text })).toBe(`[对白] ${text}`);
    }
    expect(promptNodeText({ type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7,
      speakerName: 'Serena', text: 'No...' })).toBe('[对白] Serena：No...');
    expect(promptNodeText({ type: 'dialogue', shotId: 'a', kind: 'INNER_OS', speakerId: 7,
      speakerName: '夏青禾', text: '夏青禾OS（思索）：这织法也不一样。' }))
      .toBe('[内心 OS] 夏青禾OS（思索）：这织法也不一样。');
  });
  it('updates an existing prop mention to its approved production variant', () => {
    const document = hydratePromptDocument({ version: 2, nodes: [{ type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 11, variantId: 11, assetId: 2, assetType: 'PROP', displayName: '李明的炒勺' }] }, '', [
      { assetName: '李明的炒勺', type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 25, variantId: 25, assetId: 2, assetType: 'PROP', displayName: '普通炒勺' },
    ]);
    expect(document.nodes[0]).toMatchObject({ sourceId: 25, variantId: 25, assetId: 2, displayName: '李明的炒勺' });
  });
  it('keeps an explicit v3 variant identity when the current asset variant changes', () => {
    const document = hydratePromptDocument({ version: 3, nodes: [
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 11, variantId: 11,
        assetId: 2, assetType: 'PROP', displayName: 'Saved variant' },
    ] }, '', [
      { assetName: 'Prop', type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 25,
        variantId: 25, assetId: 2, assetType: 'PROP', displayName: 'Current variant' },
    ]);
    expect(document.nodes).toEqual([
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 11, variantId: 11,
        assetId: 2, assetType: 'PROP', displayName: 'Saved variant' },
    ]);
  });
  it('still follows formal variant changes for formal v3 mentions', () => {
    const document = hydratePromptDocument({ version: 3, nodes: [
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 11, variantId: 11,
        assetId: 2, assetType: 'PROP', displayName: 'Formal prop', bindingSource: 'FORMAL' },
    ] }, '', [
      { assetName: 'Prop', type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 25,
        variantId: 25, assetId: 2, assetType: 'PROP', displayName: 'Current variant' },
    ], [{ assetId: 2, assetType: 'PROP', variantId: 25, resolutionStatus: 'RESOLVED' }]);
    expect(document.nodes[0]).toMatchObject({ sourceId: 25, variantId: 25, bindingSource: 'FORMAL' });
  });
  it.each([2, 3] as const)('keeps exact formal variants and never chooses the first of several bindings in V%s', version => {
    const node = { type: 'mention' as const, mediaType: 'IMAGE' as const, sourceType: 'ASSET_VISUAL_VARIANT',
      sourceId: 12, variantId: 12, assetId: 2, assetType: 'PROP' as const, displayName: '白色手机', bindingSource: 'FORMAL' as const };
    const bindings = [11, 12].map(variantId => ({ assetId: 2, assetType: 'PROP' as const, variantId, resolutionStatus: 'RESOLVED' as const }));
    expect(hydratePromptDocument({ version, nodes: [node] }, '', [], bindings).nodes).toEqual([node]);
    const stale = { ...node, sourceId: 13, variantId: 13 };
    expect(hydratePromptDocument({ version, nodes: [stale] }, '', [], bindings).nodes).toEqual([{ type: 'text', text: node.displayName }]);
  });
  it('turns an unbound formal mention into text without inheriting defaults or removing explicit references', () => {
    const explicit = { type: 'mention' as const, mediaType: 'IMAGE' as const, sourceType: 'ASSET_VISUAL_VARIANT',
      sourceId: 11, variantId: 11, assetId: 2, assetType: 'PROP' as const, displayName: 'Saved prop' };
    const document = hydratePromptDocument({ version: 3, nodes: [
      { ...explicit, bindingSource: 'FORMAL' }, { type: 'text', text: ' and ' }, explicit,
    ] }, '', [
      { ...explicit, assetName: 'Prop', sourceId: 25, variantId: 25 },
    ]);
    expect(document.nodes).toEqual([{ type: 'text', text: 'Saved prop' }, { type: 'text', text: ' and ' }, explicit]);
  });
  it('keeps a still-bound pending formal mention visible instead of treating it as removed', () => {
    const node = { type: 'mention' as const, mediaType: 'IMAGE' as const, sourceType: 'ASSET_VISUAL_VARIANT',
      sourceId: 11, variantId: 11, assetId: 2, assetType: 'PROP' as const, displayName: 'Pending prop', bindingSource: 'FORMAL' as const };
    expect(hydratePromptDocument({ version: 3, nodes: [node] }, '', [], [
      { assetId: 2, assetType: 'PROP', variantId: null, resolutionStatus: 'ASSET_PENDING' },
    ]).nodes).toEqual([node]);
  });
  it('does not turn v3 literal asset names into references during hydration', () => {
    const document = hydratePromptDocument({ version: 3, nodes: [{ type: 'text', text: 'Read <Phone> aloud.' }] }, '', [
      { assetName: 'Phone', type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 25,
        variantId: 25, assetId: 2, assetType: 'PROP', displayName: 'Phone variant' },
    ]);
    expect(document.nodes).toEqual([{ type: 'text', text: 'Read <Phone> aloud.' }]);
  });
  it('binds exact legacy asset markers and leaves unresolved names as text', () => {
    const document = hydratePromptDocument(
      { version: 2, nodes: [{ type: 'text', text: '【场景】\n<走廊>参考走廊。\n【道具】\n<手机>对应手机。' }] },
      '',
      [{ assetName: '走廊', type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 12, displayName: '走廊主形象' }],
    );

    expect(document.nodes).toEqual([
      { type: 'text', text: '【场景】\n' },
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 12, displayName: '走廊主形象' },
      { type: 'text', text: '参考走廊。\n【道具】\n<手机>对应手机。' },
    ]);
  });

  it('uses a generated storyboard first frame when no image is bound', () => {
    const document = withFirstFrameReference(
      { version: 2, nodes: [{ type: 'text', text: '开头\n### 素材引用\n\n### 画面描写' }] },
      101,
      '分镜1首帧',
    );

    expect(document.nodes).toContainEqual({
      type: 'mention', mediaType: 'IMAGE', sourceType: 'STORYBOARD_FIRST_FRAME', sourceId: 101, displayName: '分镜1首帧',
    });
  });

  it('materializes existing duration and dialogue text before prompt optimization', () => {
    const document: StoryboardPromptDocument = { version: 2, nodes: [{ type: 'text', text:
      '### 镜头1\n【镜头时长】9秒。\n剧情位置：不显示“闪回”文字。\n外卖员甲（随口）：“台词一”\n'
      + '### 镜头2\n【镜头时长】5秒。\n（外卖员乙，震惊）：“台词二”' }] };
    const storyboard = { characters: '外卖员甲、外卖员乙', shotPlan: { shots: [
      { shotNo: 1, durationSeconds: 9 }, { shotNo: 2, durationSeconds: 5 },
    ] } } as StoryboardShot;

    expect(withPromptToolReferences(document, storyboard).nodes).toEqual([
      { type: 'text', text: '### 镜头1\n【镜头时长】' },
      { type: 'duration', shotId: 'legacy:0', seconds: 9 },
      { type: 'text', text: '。\n剧情位置：不显示“闪回”文字。\n' },
      { type: 'dialogue', shotId: 'legacy:0', kind: 'DIALOGUE', text: '台词一', speakerName: '外卖员甲' },
      { type: 'text', text: '\n### 镜头2\n【镜头时长】' },
      { type: 'duration', shotId: 'legacy:1', seconds: 5 },
      { type: 'text', text: '。\n' },
      { type: 'dialogue', shotId: 'legacy:1', kind: 'DIALOGUE', text: '台词二', speakerName: '外卖员乙' },
    ]);
  });

  it('recovers real tags from a previously optimized text-only prompt without a shot plan', () => {
    const mention = { type: 'mention' as const, mediaType: 'IMAGE' as const,
      sourceType: 'STORYBOARD_FIRST_FRAME', sourceId: 1, displayName: '首帧' };
    const document: StoryboardPromptDocument = { version: 2, nodes: [mention, { type: 'text', text: `
【对话引用标签：对白甲】
唯一绑定演员甲，仅在镜头1发声一次。
对白原文：“请等一下。”
镜内发声时间：0.5—8.6秒。

【对话引用标签：对白乙】
唯一绑定演员乙，仅在镜头2发声一次。
对白原文：“我知道了！”

### 镜头1｜时长引用【时长1】｜对话引用【对白甲】
【执行时长】9秒。
【对话标签引用】【对白甲】
### 镜头2｜时长引用【时长2】｜对话引用【对白乙】
【执行时长】5秒。
【对话标签引用】【对白乙】` }] };
    const storyboard = { characters: '演员甲、演员乙' } as StoryboardShot;
    const result = withPromptToolReferences(document, storyboard);
    expect(result.version).toBe(3);
    expect(result.nodes.filter(node => node.type !== 'text')).toEqual([
      mention,
      { type: 'duration', shotId: 'legacy:0', seconds: 9 },
      { type: 'dialogue', shotId: 'legacy:0', kind: 'DIALOGUE', speakerName: '演员甲', text: '请等一下。' },
      { type: 'duration', shotId: 'legacy:1', seconds: 5 },
      { type: 'dialogue', shotId: 'legacy:1', kind: 'DIALOGUE', speakerName: '演员乙', text: '我知道了！' },
    ]);
    const text = result.nodes.filter(node => node.type === 'text').map(node => node.text).join('');
    expect(text).toContain('镜内发声时间：0.5—8.6秒。');
    expect(text).not.toContain('请等一下。');
  });
});

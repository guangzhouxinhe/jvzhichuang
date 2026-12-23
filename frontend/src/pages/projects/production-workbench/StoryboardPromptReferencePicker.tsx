import { Button, Empty, Flex, Select, Spin, Tabs, Tag } from 'antd';
import { useState } from 'react';
import LazyMediaImage from '@/components/LazyMediaImage';
import { shortAudioError } from '@/utils/reference-audio';
import VideoFrameReferencePicker from './VideoFrameReferencePicker';
import usePromptVoiceLabels, { type PromptVoiceBinding } from './usePromptVoiceLabels';
import type {
  CharacterAsset, PropAsset, SceneAsset, StoryboardAssetReference,
  StoryboardPromptNode, VisualVariant,
} from './service';

type Reference = Extract<StoryboardPromptNode, { type: 'mention' }>;
type AssetType = StoryboardAssetReference['assetType'];
type ReferenceChoice = { reference: Reference; thumbnail?: string | null; disabled?: boolean; status?: string };

const variantsFor = (asset: CharacterAsset | SceneAsset | PropAsset) => [...new Map([
  asset.visual?.primaryVariant, asset.visual?.selectedVariant, ...(asset.visual?.variants || []),
].filter((variant): variant is VisualVariant => Boolean(variant))
  .map((variant) => [variant.id, variant])).values()];

export default function StoryboardPromptReferencePicker({
  projectId, storyboardId, storyboardNo, episodeNo, promptNodes = [], assetReferences,
  characters, scenes, props, references, thumbnails, onSelect, onVoice, onLoadVariants,
}: {
  projectId: number;
  storyboardId?: number;
  promptNodes?: StoryboardPromptNode[];
  assetReferences?: PromptVoiceBinding[];
  storyboardNo: number;
  episodeNo?: number;
  characters: CharacterAsset[];
  scenes: SceneAsset[];
  props: PropAsset[];
  references: Record<'IMAGE' | 'VIDEO' | 'AUDIO', Reference[]>;
  thumbnails?: ReadonlyMap<string, string>;
  onSelect: (reference: Reference) => void;
  onVoice?: (character: { id: number; name: string }) => void;
  onLoadVariants: (
    assetType: AssetType, assetId: number, selectedVariantId?: number | null,
    current?: number, pageSize?: number,
  ) => Promise<void>;
}) {
  const [assetKey, setAssetKey] = useState<string>();
  const [category, setCategory] = useState<AssetType | 'ALL'>('ALL');
  const [loadingKey, setLoadingKey] = useState<string>();
  const [activeTab, setActiveTab] = useState('IMAGE');
  const [voiceCharacterId, setVoiceCharacterId] = useState<number>();
  const voiceCharacter = characters.find(character => character.id === voiceCharacterId);
  const voiceLabels = usePromptVoiceLabels(projectId, storyboardId, activeTab === 'VOICE' && voiceCharacter ? [{
    type: 'voice', speakerId: voiceCharacter.id, speakerName: voiceCharacter.name, voiceMode: 'INHERIT',
  }, ...promptNodes.filter(node => (node.type === 'voice' || node.type === 'dialogue')
    && node.speakerId === voiceCharacter.id)] : [], assetReferences);
  const assets = [
    ...characters.map((asset) => ({ asset, type: 'CHARACTER' as const, label: '角色' })),
    ...scenes.map((asset) => ({ asset, type: 'SCENE' as const, label: '场景' })),
    ...props.map((asset) => ({ asset, type: 'PROP' as const, label: '道具' })),
  ].filter(entry => category === 'ALL' || entry.type === category)
    .map(entry => ({
      ...entry, key: `${entry.type}:${entry.asset.id}`,
      current: episodeNo !== undefined && entry.asset.visualSummary?.episodeNos?.includes(episodeNo),
    }))
    .sort((a, b) => Number(!!b.current) - Number(!!a.current));
  const selected = assets.find((entry) => entry.key === assetKey);
  const load = async (key: string, current = 1) => {
    const entry = assets.find((candidate) => candidate.key === key);
    if (!entry) return;
    setLoadingKey(key);
    try {
      await onLoadVariants(entry.type, entry.asset.id, undefined, current, 20);
    } finally {
      setLoadingKey((loading) => loading === key ? undefined : loading);
    }
  };
  const labelFor = (assetName: string, variantName: string) => `${assetName} / ${variantName}`;
  const imageChoices: ReferenceChoice[] = selected
    ? variantsFor(selected.asset).map((variant) => ({
      reference: {
        type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT',
        sourceId: variant.id, assetType: selected.type, assetId: selected.asset.id,
        variantId: variant.id, displayName: labelFor(selected.asset.name, variant.name),
      },
      thumbnail: variant.currentImageThumbnailUrl,
      disabled: !variant.usable || !variant.currentImageResultId || !variant.currentImageUrl,
      status: variant.generationStatus === 'GENERATING' ? '生成中'
        : variant.generationStatus === 'FAILED' ? '生成失败' : '暂无可用图片',
    }))
    : assets.flatMap<ReferenceChoice>(({ asset, type }) => {
      const loaded = asset.visual?.primaryVariant ?? asset.visual?.variants.find(v => v.primary);
      if (loaded && (!loaded.usable || !loaded.currentImageResultId || !loaded.currentImageUrl)) return [];
      const primary = loaded ?? asset.visualSummary?.primaryImage;
      if (!primary) return [];
      return [{
        reference: {
          type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT',
          sourceId: primary.id, assetType: type, assetId: asset.id, variantId: primary.id,
          displayName: labelFor(asset.name, primary.name),
        },
        thumbnail: loaded?.currentImageThumbnailUrl || asset.visualSummary?.primaryImage?.thumbnail
          || thumbnails?.get(`ASSET_VISUAL_VARIANT:${primary.id}`),
      }];
    });
  if (!selected && category === 'ALL') {
    for (const reference of references.IMAGE) {
      if (reference.sourceType !== 'ASSET_VISUAL_VARIANT') {
        imageChoices.push({ reference, thumbnail: thumbnails?.get(`${reference.sourceType}:${reference.sourceId}`) });
      }
    }
  }
  const visual = selected?.asset.visual;
  const hasMore = visual && (visual.current || 1) * (visual.pageSize || 20)
    < (visual.total ?? visual.variantCount);

  const choices = (items: ReferenceChoice[]) => items.length ? (
    <Flex vertical gap={4} style={{ maxHeight: 280, overflowY: 'auto' }}>
      {items.map(({ reference, thumbnail, disabled, status }) => (
        <Button
          key={`${reference.sourceType}-${reference.sourceId}`}
          type="text"
          block
          disabled={disabled}
          aria-label={`引用素材 ${reference.displayName}`}
          onClick={() => onSelect(reference)}
          style={{ justifyContent: 'flex-start', height: 'auto', padding: 6, whiteSpace: 'normal', textAlign: 'left' }}
        >
          {reference.mediaType === 'IMAGE' ? (
            <LazyMediaImage src={thumbnail || undefined} alt={`${reference.displayName}缩略图`} width={40} height={40} preview={false} style={{ flexShrink: 0 }} />
          ) : null}
          <span>{reference.displayName}</span>
          {disabled ? <Tag>{status}</Tag> : null}
        </Button>
      ))}
    </Flex>
  ) : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={selected ? '暂无形态，请先在资产设置中添加' : '暂无可用素材，可选择项目资产查看形态'} />;

  return (
    <div style={{ width: 320, maxWidth: 'calc(100vw - 48px)' }}>
      <Tabs
        size="small"
        activeKey={activeTab}
        onChange={setActiveTab}
        items={[...(['IMAGE', 'VIDEO', 'AUDIO'] as const).map((mediaType) => ({
          key: mediaType,
          label: { IMAGE: '图片', VIDEO: '视频', AUDIO: '音频' }[mediaType],
          children: mediaType === 'IMAGE' ? (
            <Flex vertical gap={8}>
              <Flex gap={6}>
              <Select<AssetType | 'ALL'> aria-label="资产分类" value={category}
                style={{ width: 84, flexShrink: 0 }}
                options={[
                  { value: 'ALL', label: '全部' }, { value: 'CHARACTER', label: '角色' },
                  { value: 'SCENE', label: '场景' }, { value: 'PROP', label: '道具' },
                ]}
                onChange={value => { setCategory(value); setAssetKey(undefined); }} />
              <Select
                aria-label={`分镜${storyboardNo}参考图项目资产`}
                placeholder="搜索资产或选择造型"
                value={assetKey}
                allowClear
                showSearch={{ optionFilterProp: 'search' }}
                options={assets.map(({ key, asset, label }) => ({
                  value: key, label: `${label} · ${asset.name}`,
                  search: [label, asset.name, ...('aliases' in asset ? asset.aliases ?? [] : [])].join(' '),
                }))}
                onChange={(key?: string) => {
                  setAssetKey(key);
                  if (key) void load(key);
                }}
                style={{ flex: 1, minWidth: 0 }}
              />
              </Flex>
              {loadingKey === assetKey && loadingKey ? <Spin size="small" /> : choices(imageChoices)}
              {selected && (hasMore || !imageChoices.length) ? (
                <Button
                  size="small"
                  loading={loadingKey === assetKey}
                  onClick={() => void load(selected.key, hasMore ? (visual?.current || 1) + 1 : 1)}
                >
                  {hasMore ? '加载更多形态' : '加载形态'}
                </Button>
              ) : null}
            </Flex>
          ) : choices(references[mediaType].map((reference: Reference & { durationSeconds?: number }) => {
            const status = mediaType === 'AUDIO' ? shortAudioError(reference.durationSeconds) : undefined;
            return { reference, disabled: !!status, status };
          })),
        })), { key: 'VIDEO_FRAME', label: '视频帧', children: activeTab === 'VIDEO_FRAME'
          ? <VideoFrameReferencePicker key={projectId} projectId={projectId} onSelect={onSelect} /> : null },
        ...(onVoice ? [{ key: 'VOICE', label: '角色音色', children: <Flex vertical gap={8}>
          <Select aria-label="音色对应角色" placeholder="选择角色" value={voiceCharacterId}
            showSearch={{ optionFilterProp: 'label' }} onChange={setVoiceCharacterId}
            options={characters.map(character => ({ value: character.id, label: character.name }))} />
          {voiceCharacter ? <>
            <span>{voiceLabels.get(voiceCharacter.id)}</span>
            <Button onClick={() => onVoice(voiceCharacter)}>引用角色音色</Button>
          </> : !characters.length ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无角色" /> : null}
        </Flex> }] : [])]}
      />
    </div>
  );
}

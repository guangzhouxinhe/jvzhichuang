import { fireEvent, render, screen } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import type { CharacterAsset, StoryboardPromptNode } from './service';
import StoryboardPromptReferencePicker from './StoryboardPromptReferencePicker';

const voices = vi.hoisted(() => ({ current: vi.fn(), storyboard: vi.fn() }));
vi.mock('@/pages/asset-library/audio-service', () => ({
  queryCharacterVoice: voices.current, queryStoryboardCharacterVoice: voices.storyboard,
}));
const character = { id: 7, name: 'Actor' } as CharacterAsset;
it('lists current episode defaults before other defaults and filters by category', async () => {
  const asset = (name: string, id: number, episodeNos: number[]) => ({
    id: 7, name, visualSummary: { episodeNos, primaryImage: { id, name: '默认' } },
  });
  render(<StoryboardPromptReferencePicker projectId={12} episodeNo={2} storyboardNo={1}
    characters={[asset('人物', 71, [1]) as CharacterAsset]}
    scenes={[asset('街道', 72, [2]) as unknown as import('./service').SceneAsset]}
    props={[]} references={{ IMAGE: [{ type: 'mention', mediaType: 'IMAGE',
      sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 73, assetType: 'CHARACTER',
      assetId: 7, variantId: 73, displayName: '换装' }], VIDEO: [], AUDIO: [] }}
    onSelect={vi.fn()} onLoadVariants={vi.fn()} />);
  expect(screen.getAllByRole('button', { name: /引用素材/ }).map(el => el.textContent))
    .toEqual(['街道 / 默认', '人物 / 默认']);
  fireEvent.mouseDown(screen.getByLabelText('资产分类'));
  fireEvent.click(await screen.findByText('场景', { selector: '.ant-select-item-option-content' }));
  expect(screen.queryByText('人物 / 默认')).toBeNull();
  expect(screen.getByText('街道 / 默认')).toBeInTheDocument();
});
beforeEach(() => {
  vi.clearAllMocks();
  voices.current.mockResolvedValue({ success: true, data: { name: 'Global default' } });
  voices.storyboard.mockResolvedValue({ success: true, data: { audio: { name: 'Shot override' }, overridden: true } });
});
const show = (nodes: StoryboardPromptNode[] = []) => {
  const onVoice = vi.fn();
  render(<StoryboardPromptReferencePicker projectId={12} storyboardId={3} storyboardNo={1}
    characters={[character]} scenes={[]} props={[]} references={{ IMAGE: [], VIDEO: [], AUDIO: [] }}
    promptNodes={nodes} assetReferences={[{ id: 91, assetType: 'CHARACTER', assetId: 7, variantId: 71 }]}
    onSelect={vi.fn()} onVoice={onVoice} onLoadVariants={vi.fn()} />);
  return onVoice;
};
const selectCharacter = async () => {
  fireEvent.click(screen.getByRole('tab', { name: '角色音色' }));
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '音色对应角色' }));
  fireEvent.click(await screen.findByText('Actor', { selector: '.ant-select-item-option-content' }));
};

it('shows the bound storyboard override before inserting a standalone role voice', async () => {
  const onVoice = show();
  await selectCharacter();
  expect(await screen.findByText('分镜音色：Shot override')).toBeInTheDocument();
  expect(voices.storyboard).toHaveBeenCalledWith(12, 7, { id: 3, variantId: 71 }, expect.any(AbortSignal));
  expect(voices.current).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '引用角色音色' }));
  expect(onVoice).toHaveBeenCalledWith(character);
});

it.each(['EXPLICIT', 'NONE'] as const)('shows existing %s document choices instead of defaults', async (voiceMode) => {
  show([{ type: 'voice', speakerId: 7, speakerName: 'Actor', voiceMode,
    ...(voiceMode === 'EXPLICIT' ? { voice: { sourceProjectId: 12, resourceType: 'SYSTEM_AUDIO_ASSET', resourceId: 50, name: 'Chosen' } } : {}) }]);
  await selectCharacter();
  expect(await screen.findByText(voiceMode === 'NONE' ? '无参考音色' : '本分镜指定音色：Chosen')).toBeInTheDocument();
  expect(voices.current).not.toHaveBeenCalled();
  expect(voices.storyboard).not.toHaveBeenCalled();
});

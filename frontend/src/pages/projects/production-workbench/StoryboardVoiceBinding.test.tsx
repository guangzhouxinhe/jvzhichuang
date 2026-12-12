import { render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import type { CharacterAsset, StoryboardAssetReference } from './service';
import StoryboardAssetReferenceEditor from './StoryboardAssetReferenceEditor';

const query = vi.hoisted(() => vi.fn());
vi.mock('@/pages/asset-library/audio-service', () => ({ queryStoryboardCharacterVoice: query }));

it('keeps new character voice configuration disabled until the binding is saved', async () => {
  query.mockResolvedValue({ success: true, data: { audio: {
    sourceProjectId: 12, sourceProjectName: 'Project', resourceType: 'SYSTEM_AUDIO_ASSET',
    resourceId: 50, name: 'Saved voice', previewUrl: '/audio/50',
  }, overridden: false } });
  const reference: StoryboardAssetReference = { assetType: 'CHARACTER', assetId: 7, assetName: 'Actor',
    referenceRole: 'VISIBLE', sortOrder: 0, resolutionStatus: 'ASSET_PENDING', sourceType: 'MANUAL', lockedByUser: true };
  const props = { projectId: 12, storyboardId: 3, storyboardNo: 1,
    characters: [{ id: 7, name: 'Actor' } as CharacterAsset], scenes: [], props: [],
    onChange: vi.fn(), onVoice: vi.fn(), onGenerateImage: vi.fn(), generatingReferenceKeys: new Set<string>() };
  const view = render(<StoryboardAssetReferenceEditor {...props} references={[reference]} />);
  expect(screen.getByRole('button', { name: '分镜1Actor配置音色' })).toBeDisabled();
  expect(query).not.toHaveBeenCalled();
  view.rerender(<StoryboardAssetReferenceEditor {...props} references={[{ ...reference, id: 91 }]} />);
  expect(await screen.findByText('Saved voice')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '分镜1Actor配置音色' })).toBeEnabled();
  expect(query).toHaveBeenCalledWith(12, 7, { id: 3, variantId: undefined }, expect.any(AbortSignal));
});

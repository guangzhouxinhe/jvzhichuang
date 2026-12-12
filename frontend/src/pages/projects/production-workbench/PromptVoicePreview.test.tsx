import { fireEvent, render, screen } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import PromptToolForm from './PromptToolForm';

const request = vi.hoisted(() => vi.fn());
vi.mock('@umijs/max', () => ({ request }));
const audio = { sourceProjectId: 12, sourceProjectName: 'Project', resourceType: 'SYSTEM_AUDIO_ASSET' as const,
  resourceId: 71, name: 'Current voice', previewUrl: '/api/system-audio/71/playback' };
const initial = { type: 'voice' as const, speakerId: 7, speakerName: 'Actor', voiceMode: 'INHERIT' as const };
const base = { type: 'voice' as const, shotId: 'unused', projectId: 12,
  characters: [{ id: 7, name: 'Actor' }, { id: 8, name: 'Other' }], initial,
  onSave: vi.fn(), onCancel: vi.fn() };
beforeEach(() => { request.mockReset(); base.onSave.mockClear(); });

it('previews the current inherited storyboard voice without changing its saved identity', async () => {
  request.mockResolvedValue({ success: true, data: { audio, overridden: true } });
  render(<PromptToolForm {...base} storyboardId={3} assetReferences={[
    { id: 91, assetType: 'CHARACTER', assetId: 7, variantId: 71 },
  ]} />);
  expect(await screen.findByText('分镜音色：Current voice')).toBeInTheDocument();
  const player = screen.getByLabelText('试听Current voice');
  expect(player).toHaveAttribute('src', '/api/system-audio/71/playback');
  expect(player).toHaveAttribute('controls');
  expect(player).not.toHaveAttribute('autoplay');
  expect(request).toHaveBeenCalledWith('/api/projects/12/storyboards/3/characters/7/voice-reference',
    expect.objectContaining({ params: { variantId: 71 } }));
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(base.onSave).toHaveBeenCalledWith(initial);
});

it.each([
  ['SYSTEM_AUDIO_ASSET', '/api/system-audio/71/playback'],
  ['PROJECT_AUDIO_ASSET', '/api/projects/12/audio-assets/71/playback'],
  ['AI_VOICE_RESULT', '/api/projects/12/ai-voice-results/71/playback'],
] as const)('previews an explicit %s by stable identity and removes playback when disabled', (resourceType, url) => {
  render(<PromptToolForm {...base} initial={{ ...initial, voiceMode: 'EXPLICIT', voice: { ...audio, resourceType } }} />);
  const player = screen.getByLabelText('试听Current voice');
  expect(player).toHaveAttribute('src', url);
  expect(request).not.toHaveBeenCalled();
  fireEvent.change(screen.getByLabelText('音色模式'), { target: { value: 'NONE' } });
  expect(screen.queryByLabelText('试听Current voice')).not.toBeInTheDocument();
  expect(screen.getByText('无参考音色')).toBeInTheDocument();
});

it('uses another node explicit choice for inheritance and reports conflicts instead of playing a wrong voice', () => {
  render(<PromptToolForm {...base} voiceNodes={[{ ...initial, voiceMode: 'EXPLICIT', voice: audio }]} />);
  expect(screen.getByLabelText('试听Current voice')).toHaveAttribute('src', '/api/system-audio/71/playback');
  expect(request).not.toHaveBeenCalled();
  fireEvent.change(screen.getByLabelText('音色模式'), { target: { value: 'NONE' } });
  expect(screen.getByText('音色设置冲突')).toBeInTheDocument();
  expect(screen.queryByLabelText('试听Current voice')).not.toBeInTheDocument();
});

it('shows playback errors and retries without submitting the form or changing its voice', () => {
  render(<PromptToolForm {...base} initial={{ ...initial, voiceMode: 'EXPLICIT', voice: audio }} />);
  const player = screen.getByLabelText('试听Current voice');
  fireEvent.error(player);
  expect(screen.getByRole('alert')).toHaveTextContent('音频播放失败');
  fireEvent.click(screen.getByRole('button', { name: '重试试听Current voice' }));
  expect(screen.getByLabelText('试听Current voice')).not.toBe(player);
  expect(screen.getByLabelText('试听Current voice')).toHaveAttribute('src', '/api/system-audio/71/playback');
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  expect(base.onSave).not.toHaveBeenCalled();
  expect(request).not.toHaveBeenCalled();
});

it('does not play the prior role voice while the newly selected role is loading', async () => {
  request.mockResolvedValueOnce({ success: true, data: audio }).mockReturnValueOnce(new Promise(() => {}));
  render(<PromptToolForm {...base} />);
  await screen.findByLabelText('试听Current voice');
  fireEvent.change(screen.getByLabelText('说话角色'), { target: { value: '8' } });
  expect(screen.queryByLabelText('试听Current voice')).not.toBeInTheDocument();
  expect(screen.getByText('音色读取中')).toBeInTheDocument();
});

it('pauses the mounted player when closing the editor', () => {
  const view = render(<PromptToolForm {...base} initial={{ ...initial, voiceMode: 'EXPLICIT', voice: audio }} />);
  const player = screen.getByLabelText('试听Current voice') as HTMLAudioElement;
  const pause = vi.spyOn(player, 'pause');
  view.unmount();
  expect(pause).toHaveBeenCalledOnce();
});

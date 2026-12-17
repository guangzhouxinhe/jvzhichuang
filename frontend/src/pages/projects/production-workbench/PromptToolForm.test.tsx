import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import PromptToolForm from './PromptToolForm';

vi.mock('./CharacterVoiceModal', () => ({ default: ({ onSaved, onClose }: {
  onSaved: (voice: object) => void; onClose: () => void;
}) => <div><button type="button" onClick={() => onSaved({ sourceProjectId: 2, resourceType: 'PROJECT_AUDIO_ASSET', resourceId: 50, name: '声音' })}>选用声音</button>
  <button type="button" onClick={onClose}>取消声音选择</button></div> }));

it('estimates dialogue at six characters per second without changing saved text', () => {
  const save = vi.fn();
  render(<PromptToolForm type="dialogue" shotId="a" characters={[]}
    initial={{ type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', text: '“那是当然！恒远发展得不错，不像某些人把公司开倒了。”' }}
    onSave={save} onCancel={vi.fn()} />);
  expect(screen.getByText('约 4.5 秒 · 27/300 字')).toBeVisible();
  const input = screen.getByLabelText('台词内容');
  fireEvent.change(input, { target: { value: ' 妈，\n您听我说' } });
  expect(screen.getByText('约 1.0 秒 · 6/300 字')).toBeVisible();
  const text = '好'.repeat(301);
  fireEvent.change(input, { target: { value: text } });
  expect(screen.getByText(/超出建议字数/)).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save).toHaveBeenCalledWith(expect.objectContaining({ text }));
});

it('selects a dialogue voice and can explicitly disable inheritance', async () => {
  const save = vi.fn();
  render(<PromptToolForm type="dialogue" shotId="a" projectId={2} characters={[{ id: 7, name: '沈念' }]}
    initial={{ type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', text: 'Hello', speakerId: 7, speakerName: '沈念' }}
    onSave={save} onCancel={vi.fn()} />);
  fireEvent.click(screen.getByRole('button', { name: '选择音色' }));
  fireEvent.click(await screen.findByRole('button', { name: '选用声音' }));
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save.mock.calls[0][0]).toMatchObject({ shotId: 'a', speakerId: 7, speakerName: '沈念', text: 'Hello',
    voiceMode: 'EXPLICIT', voice: { sourceProjectId: 2, resourceType: 'PROJECT_AUDIO_ASSET', resourceId: 50 } });
  fireEvent.change(screen.getByLabelText('音色模式'), { target: { value: 'NONE' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save.mock.calls[1][0]).toMatchObject({ voiceMode: 'NONE' });
  expect(save.mock.calls[1][0].voice).toBeUndefined();
});

it('selects an independent character voice without creating dialogue or a shot', async () => {
  const save = vi.fn();
  render(<PromptToolForm type="voice" shotId="unused" projectId={2} characters={[{ id: 7, name: '沈念' }]}
    onSave={save} onCancel={vi.fn()} />);
  expect(screen.queryByLabelText('台词内容')).not.toBeInTheDocument();
  expect(screen.queryByLabelText('声音类型')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '确定' })).toBeDisabled();
  fireEvent.change(screen.getByLabelText('说话角色'), { target: { value: '7' } });
  fireEvent.click(screen.getByRole('button', { name: '选择音色' }));
  fireEvent.click(await screen.findByRole('button', { name: '选用声音' }));
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save).toHaveBeenLastCalledWith({ type: 'voice', speakerId: 7, speakerName: '沈念', voiceMode: 'EXPLICIT',
    voice: { sourceProjectId: 2, resourceType: 'PROJECT_AUDIO_ASSET', resourceId: 50, name: '声音' } });
  fireEvent.change(screen.getByLabelText('音色模式'), { target: { value: 'NONE' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save).toHaveBeenLastCalledWith({ type: 'voice', speakerId: 7, speakerName: '沈念', voiceMode: 'NONE' });
});

it('creates decimal duration bound to its shot', () => {
  const save = vi.fn();
  render(<PromptToolForm type="duration" shotId="shot-2" characters={[]} onSave={save} onCancel={vi.fn()} />);
  fireEvent.change(screen.getByLabelText('镜头时长（秒）'), { target: { value: '2.5' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save).toHaveBeenCalledWith({ type: 'duration', shotId: 'shot-2', seconds: 2.5 });
});

it('cannot submit explicit voice mode until a resource has been selected', () => {
  const save = vi.fn();
  render(<PromptToolForm type="dialogue" shotId="a" projectId={2} characters={[{ id: 7, name: '沈念' }]}
    initial={{ type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', text: 'Hello', speakerId: 7, speakerName: '沈念' }}
    onSave={save} onCancel={vi.fn()} />);
  fireEvent.change(screen.getByLabelText('音色模式'), { target: { value: 'EXPLICIT' } });
  expect(screen.getByRole('button', { name: '确定' })).toBeDisabled();
  const form = screen.getByRole('button', { name: '确定' }).closest('form');
  if (!form) throw new Error('Expected prompt tool form');
  fireEvent.submit(form);
  expect(save).not.toHaveBeenCalled();
});

it('canceling voice selection preserves the previously selected voice', async () => {
  const save = vi.fn();
  const voice = { sourceProjectId: 3, resourceType: 'PROJECT_AUDIO_ASSET' as const, resourceId: 51, name: '旧音色' };
  render(<PromptToolForm type="dialogue" shotId="a" projectId={2} characters={[{ id: 7, name: '沈念' }]}
    initial={{ type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', text: 'Original', speakerId: 7,
      speakerName: '沈念', voiceMode: 'EXPLICIT', voice }} onSave={save} onCancel={vi.fn()} />);
  const player = screen.getByLabelText('试听旧音色') as HTMLAudioElement;
  const pause = vi.spyOn(player, 'pause');
  fireEvent.click(screen.getByRole('button', { name: '旧音色' }));
  expect(screen.queryByLabelText('试听旧音色')).not.toBeInTheDocument();
  expect(pause).toHaveBeenCalledOnce();
  fireEvent.click(await screen.findByRole('button', { name: '取消声音选择' }));
  expect(screen.getByLabelText('试听旧音色')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save).toHaveBeenCalledWith(expect.objectContaining({ voiceMode: 'EXPLICIT', voice, speakerId: 7, text: 'Original' }));
});

it('keeps dialogue speaker identity and exact spoken text', () => {
  const save = vi.fn();
  render(<PromptToolForm type="dialogue" shotId="shot-2" characters={[{ id: 7, name: '沈念' }]}
    onSave={save} onCancel={vi.fn()} />);
  fireEvent.change(screen.getByLabelText('说话角色'), { target: { value: '7' } });
  fireEvent.change(screen.getByLabelText('台词内容'), { target: { value: '这几天麻烦您了。' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save).toHaveBeenCalledWith({ type: 'dialogue', shotId: 'shot-2', kind: 'DIALOGUE',
    speakerId: 7, speakerName: '沈念', text: '这几天麻烦您了。' });
});

it('preserves source identity and unavailable speaker when editing dialogue text', () => {
  const save = vi.fn();
  render(<PromptToolForm type="dialogue" shotId="shot-2" characters={[]}
    initial={{ type: 'dialogue', shotId: 'shot-2', kind: 'DIALOGUE', text: 'Original',
      sourceSegmentId: 'S0002', speakerId: 7, speakerName: '沈念' }}
    onSave={save} onCancel={vi.fn()} />);
  fireEvent.change(screen.getByLabelText('台词内容'), { target: { value: 'Edited' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save).toHaveBeenCalledWith({ type: 'dialogue', shotId: 'shot-2', kind: 'DIALOGUE',
    text: 'Edited', sourceSegmentId: 'S0002', speakerId: 7, speakerName: '沈念' });
});

it('preserves an explicit voice while editing dialogue and clears it when changing speaker', () => {
  const save = vi.fn();
  const voice = { sourceProjectId: 2, resourceType: 'PROJECT_AUDIO_ASSET' as const, resourceId: 50, name: '声音' };
  render(<PromptToolForm type="dialogue" shotId="a" characters={[{ id: 7, name: '沈念' }, { id: 8, name: '林晚' }]}
    initial={{ type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', text: 'Original', speakerId: 7,
      speakerName: '沈念', voiceMode: 'EXPLICIT', voice }} onSave={save} onCancel={vi.fn()} />);
  fireEvent.change(screen.getByLabelText('台词内容'), { target: { value: 'Edited' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save.mock.calls[0][0]).toMatchObject({ text: 'Edited', voiceMode: 'EXPLICIT', voice });
  fireEvent.change(screen.getByLabelText('说话角色'), { target: { value: '8' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(save.mock.calls[1][0]).toMatchObject({ speakerId: 8 });
  expect(save.mock.calls[1][0].voice).toBeUndefined();
  expect(save.mock.calls[1][0].voiceMode).not.toBe('EXPLICIT');
});

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { resetStoryboardCharacterVoice, saveCharacterVoice, saveStoryboardCharacterVoice } from '@/pages/asset-library/audio-service';
import MaterialPromptEditor from './MaterialPromptEditor';
import type { StoryboardPromptDocument, StoryboardPromptNode } from './service';
import usePromptVoiceLabels from './usePromptVoiceLabels';

const request = vi.hoisted(() => vi.fn());
vi.mock('@umijs/max', () => ({ request }));
const audio = { sourceProjectId: 12, sourceProjectName: 'Project', resourceType: 'SYSTEM_AUDIO_ASSET' as const,
  resourceId: 50, name: 'Original', previewUrl: '/audio/50' };
let name = 'Original';
let overridden = false;
beforeEach(() => {
  request.mockReset();
  name = 'Original';
  overridden = false;
  request.mockImplementation(async (url: string, options?: { method?: string }) => {
    if (options?.method) {
      name = options.method === 'DELETE' ? 'Default' : 'Updated';
      overridden = url.includes('/storyboards/') && options.method !== 'DELETE';
    }
    const value = { ...audio, name };
    return { success: true, data: url.includes('/storyboards/') ? { audio: value, overridden } : value };
  });
});

function Label({ bound = false, explicit = false, pending = false, variantId = 71 }: { bound?: boolean; explicit?: boolean; pending?: boolean; variantId?: number }) {
  const nodes: StoryboardPromptNode[] = [{ type: 'voice', speakerId: 7, speakerName: 'Actor',
    voiceMode: explicit ? 'EXPLICIT' : 'INHERIT',
    ...(explicit ? { voice: { ...audio, name: 'Chosen' } } : {}) }];
  const labels = usePromptVoiceLabels(12, 3, nodes, bound ? [{ id: pending ? undefined : 91, assetType: 'CHARACTER', assetId: 7, variantId }] : []);
  return <span>{labels.get(7)}</span>;
}

it('waits for a newly added character binding to be persisted before querying its voice', async () => {
  const view = render(<Label bound pending />);
  expect(screen.getByText('音色待绑定保存')).toBeInTheDocument();
  expect(request).not.toHaveBeenCalled();
  view.rerender(<Label bound />);
  expect(await screen.findByText('继承音色：Original')).toBeInTheDocument();
  expect(request).toHaveBeenCalledTimes(1);
});

it('waits during an existing binding variant change and refreshes after persistence', async () => {
  const view = render(<Label bound />);
  await screen.findByText('继承音色：Original');
  request.mockClear();
  view.rerender(<Label bound pending variantId={72} />);
  expect(screen.getByText('音色待绑定保存')).toBeInTheDocument();
  expect(request).not.toHaveBeenCalled();
  name = 'New variant voice';
  overridden = true;
  view.rerender(<Label bound variantId={72} />);
  expect(await screen.findByText('分镜音色：New variant voice')).toBeInTheDocument();
  expect(request).toHaveBeenCalledTimes(1);
});

it.each(['default', 'override', 'reset'] as const)('refreshes mounted labels after a successful %s mutation', async (mode) => {
  render(<Label bound={mode !== 'default'} />);
  await screen.findByText('继承音色：Original');
  await act(async () => {
    if (mode === 'default') await saveCharacterVoice(12, 7, audio);
    else if (mode === 'override') await saveStoryboardCharacterVoice(12, 7, { id: 3, variantId: 71 }, audio);
    else await resetStoryboardCharacterVoice(12, 7, { id: 3, variantId: 71 });
  });
  expect(await screen.findByText(mode === 'override' ? '分镜音色：Updated' : `继承音色：${mode === 'reset' ? 'Default' : 'Updated'}`)).toBeInTheDocument();
});

it.each(['failure', 'rejection'] as const)('retains the current label after mutation %s', async (mode) => {
  render(<Label />);
  await screen.findByText('继承音色：Original');
  const reads = request.mock.calls.length;
  if (mode === 'failure') request.mockResolvedValueOnce({ success: false });
  else request.mockRejectedValueOnce(new Error('Offline'));
  await act(async () => { await saveCharacterVoice(12, 7, audio).catch(() => undefined); });
  expect(screen.getByText('继承音色：Original')).toBeInTheDocument();
  expect(request).toHaveBeenCalledTimes(reads + 1);
});

it('does not refresh for another project, character or storyboard, or replace explicit choices', async () => {
  const view = render(<Label bound />);
  await screen.findByText('继承音色：Original');
  request.mockClear();
  await act(async () => {
    await saveCharacterVoice(13, 7, audio);
    await saveCharacterVoice(12, 8, audio);
    await saveStoryboardCharacterVoice(12, 7, { id: 4, variantId: 71 }, audio);
  });
  expect(request).toHaveBeenCalledTimes(3);
  expect(screen.getByText('继承音色：Original')).toBeInTheDocument();
  view.rerender(<Label explicit />);
  await screen.findByText('本分镜指定音色：Chosen');
  request.mockClear();
  await act(async () => { await saveCharacterVoice(12, 7, audio); });
  expect(request).toHaveBeenCalledTimes(1);
  expect(screen.getByText('本分镜指定音色：Chosen')).toBeInTheDocument();
});

it('aborts an old lookup when a voice changes and ignores its late result', async () => {
  let finish: (value: unknown) => void = () => {};
  request.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  render(<Label />);
  await waitFor(() => expect(request).toHaveBeenCalledTimes(1));
  const signal = request.mock.calls[0][1].signal as AbortSignal;
  await act(async () => { await saveCharacterVoice(12, 7, audio); });
  expect(await screen.findByText('继承音色：Updated')).toBeInTheDocument();
  expect(signal.aborted).toBe(true);
  await act(async () => { finish({ success: true, data: audio }); });
  expect(screen.getByText('继承音色：Updated')).toBeInTheDocument();
});

it('refreshes an open editor label without replacing its text, caret or saved node identity', async () => {
  const document: StoryboardPromptDocument = { version: 3, nodes: [
    { type: 'text', text: 'Camera moves closer. ' },
    { type: 'voice', speakerId: 7, speakerName: 'Actor', voiceMode: 'INHERIT' },
  ] };
  const change = vi.fn();
  render(<MaterialPromptEditor projectId={12} storyboardId={3} label="Prompt" value="" document={document}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  await screen.findByRole('button', { name: /继承音色：Original/ });
  const editor = screen.getByRole('textbox');
  const text = editor.firstChild as Text;
  const range = window.document.createRange();
  range.setStart(text, 4);
  range.collapse(true);
  window.getSelection()?.removeAllRanges();
  window.getSelection()?.addRange(range);
  await act(async () => { await saveCharacterVoice(12, 7, audio); });
  await screen.findByRole('button', { name: /继承音色：Updated/ });
  expect(editor.firstChild).toBe(text);
  expect(window.getSelection()?.anchorNode).toBe(text);
  expect(window.getSelection()?.anchorOffset).toBe(4);
  fireEvent.input(editor);
  expect(change).toHaveBeenLastCalledWith('Camera moves closer. [音色] Actor', document);
});

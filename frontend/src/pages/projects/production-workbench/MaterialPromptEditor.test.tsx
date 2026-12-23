import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import MaterialPromptEditor from './MaterialPromptEditor';
import type { StoryboardPromptDocument } from './service';
import { createRef } from 'react';
import { ConfigProvider, Image } from 'antd';
import type { MaterialPromptEditorHandle } from './MaterialPromptEditor';

const voices = vi.hoisted(() => ({ current: vi.fn(), storyboard: vi.fn() }));
vi.mock('@/pages/asset-library/audio-service', () => ({
  queryCharacterVoice: voices.current,
  queryStoryboardCharacterVoice: voices.storyboard,
}));

const uploadedFrame = {
  type: 'mention', mediaType: 'IMAGE', sourceType: 'VIDEO_FRAME', sourceId: 51, displayName: '新参考帧',
} as const;

it('opens the exact image from the label or thumbnail and closes only on the backdrop', async () => {
  const onChange = vi.fn();
  const onCommit = vi.fn();
  const onBlur = vi.fn();
  render(<ConfigProvider theme={{ token: { motion: false } }}><MaterialPromptEditor projectId={12} label="提示词" value=""
    document={{ version: 3, nodes: [
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 7, displayName: '角色 / 日常' },
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 8, displayName: '角色 / 制服' },
      uploadedFrame,
    ] }}
    referenceThumbnails={new Map([['ASSET_VISUAL_VARIANT:7', '/daily-thumb.png'], ['ASSET_VISUAL_VARIANT:8', '/uniform-thumb.png']])}
    referenceOriginals={new Map([['ASSET_VISUAL_VARIANT:8', '/uniform-full.png']])}
    renderReferencePicker={() => null} onChange={onChange} onCommit={onCommit} onFocus={vi.fn()} onBlur={onBlur} /></ConfigProvider>);
  const editor = screen.getByRole('textbox');
  act(() => editor.focus());
  fireEvent.click(screen.getByText('角色 / 制服'));
  const dialog = await screen.findByRole('dialog');
  const image = dialog.querySelector('img');
  expect(image).toHaveAttribute('src', '/uniform-full.png');
  fireEvent.click(image!);
  expect(screen.getByRole('dialog')).toBe(dialog);
  fireEvent.click(dialog.querySelector('.ant-image-preview-mask')!);
  await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  fireEvent.click(screen.getByAltText('新参考帧参考图'));
  expect((await screen.findByRole('dialog')).querySelector('img')).toHaveAttribute(
    'src', '/api/projects/12/ai-image-results/51/download',
  );
  expect(onChange).not.toHaveBeenCalled();
  expect(onCommit).not.toHaveBeenCalled();
  expect(onBlur).not.toHaveBeenCalled();
});

it('counts UTF-16 text and atomic prompt tags in the selected range before focus moves', () => {
  const ref = createRef<MaterialPromptEditorHandle>();
  render(<MaterialPromptEditor ref={ref} label="提示词" value="" document={{ version: 3, nodes: [
    { type: 'text', text: '𠮷雨' }, uploadedFrame, { type: 'duration', shotId: 's1', seconds: 2 },
    { type: 'dialogue', shotId: 's1', kind: 'DIALOGUE', text: '请等一下。' }, { type: 'text', text: '\n动作' },
  ] }} referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  window.getSelection()?.setBaseAndExtent(editor.lastChild!, 2, editor.firstChild!, 2);
  expect(ref.current?.getSelection()).toEqual({ start: 2, end: 8 });
  window.getSelection()?.collapse(editor.firstChild!, 1);
  expect(ref.current?.getSelection()).toBeUndefined();
});

it('appends a late upload to the current text without replacing the selected DOM or moving the caret', () => {
  const ref = createRef<MaterialPromptEditorHandle>();
  const commit = vi.fn();
  render(<MaterialPromptEditor ref={ref} label="提示词" value="前后"
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  const text = editor.firstChild as Text;
  editor.focus();
  text.insertData(1, '新');
  window.getSelection()?.collapse(text, 2);
  act(() => ref.current?.appendReference(uploadedFrame));
  expect(editor).toHaveFocus();
  expect(editor.firstChild).toBe(text);
  expect(window.getSelection()?.anchorNode).toBe(text);
  expect(window.getSelection()?.anchorOffset).toBe(2);
  expect(commit).toHaveBeenCalledExactlyOnceWith('前新后 新参考帧', expect.objectContaining({
    nodes: [{ type: 'text', text: '前新后 ' }, expect.objectContaining(uploadedFrame)],
  }));
});

it.each(['replace', 'switch'])('discards an open tool on document %s', async (change) => {
  const ref = createRef<MaterialPromptEditorHandle>();
  const commit = vi.fn();
  const bounds = vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ left: 10, bottom: 20 } as DOMRect);
  const renderEditor = (storyboardId: number, value: string) => <MaterialPromptEditor ref={ref}
    storyboardId={storyboardId} label="提示词" value={value} referenceThumbnails={new Map()}
    renderReferencePicker={() => null} onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} />;
  const view = render(renderEditor(1, '原文'));
  act(() => ref.current?.openReferences());
  fireEvent.click(await screen.findByRole('tab', { name: '工具' }));
  fireEvent.click(screen.getByRole('button', { name: '添加镜头时长' }));
  const staleButton = screen.getByRole('button', { name: '确定' });
  view.rerender(change === 'replace' ? renderEditor(1, '新文') : renderEditor(2, '原文'));
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  fireEvent.click(staleButton);
  expect(commit).not.toHaveBeenCalled();
  expect(screen.getByRole('textbox')).toHaveTextContent(change === 'replace' ? '新文' : '原文');
  bounds.mockRestore();
});

it('does not rebuild the editing DOM for same content echoes or read only changes', () => {
  const renderEditor = (readOnly: boolean) => <MaterialPromptEditor label="提示词" value="" readOnly={readOnly}
    document={{ version: 3, nodes: [{ type: 'text', text: '前' }, { type: 'duration', shotId: 'a', seconds: 2 }] }}
    referenceThumbnails={new Map()} renderReferencePicker={() => null} onChange={vi.fn()} onCommit={vi.fn()}
    onFocus={vi.fn()} onBlur={vi.fn()} />;
  const view = render(renderEditor(false));
  const editor = screen.getByRole('textbox');
  const node = editor.firstChild;
  const tag = screen.getByRole('button', { name: '编辑时长 2s' });
  view.rerender(renderEditor(true));
  expect(editor.firstChild).toBe(node);
  expect(editor.lastChild).toBe(tag);
  expect(tag).not.toHaveAttribute('tabindex');
  view.rerender(renderEditor(false));
  expect(screen.getByRole('button', { name: '编辑时长 2s' })).toBe(tag);
});

it.each(['Escape', 'cancel'])('dismisses the floating tool with %s and restores the insertion caret', async action => {
  const ref = createRef<MaterialPromptEditorHandle>();
  const commit = vi.fn();
  const bounds = vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ left: 10, bottom: 20 } as DOMRect);
  const { container } = render(<><button type="button" onClick={() => ref.current?.openReferences()}>引用入口</button>
    <MaterialPromptEditor ref={ref} label="提示词" value="前后" referenceThumbnails={new Map()}
      renderReferencePicker={() => null} onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} /></>);
  const editor = screen.getByRole('textbox');
  const text = editor.firstChild;
  if (!text) throw new Error('Expected editor text');
  const range = window.document.createRange(); range.setStart(text, 1); range.collapse(true);
  window.getSelection()?.removeAllRanges(); window.getSelection()?.addRange(range);
  fireEvent.keyUp(editor);
  fireEvent.click(screen.getByRole('button', { name: '引用入口' }));
  fireEvent.click(await screen.findByRole('tab', { name: '工具' }));
  fireEvent.click(screen.getByRole('button', { name: '添加镜头时长' }));
  const dialog = screen.getByRole('dialog', { name: '编辑镜头时长' });
  expect(container.contains(dialog)).toBe(false);
  expect(screen.getByLabelText('镜头时长（秒）')).toHaveFocus();
  if (action === 'Escape') fireEvent.keyDown(screen.getByLabelText('镜头时长（秒）'), { key: 'Escape' });
  else fireEvent.click(screen.getByRole('button', { name: '取消' }));
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  expect(editor).toHaveFocus();
  expect(window.getSelection()?.getRangeAt(0).startContainer).toBe(text);
  expect(window.getSelection()?.getRangeAt(0).startOffset).toBe(1);
  expect(commit).not.toHaveBeenCalled();
  bounds.mockRestore();
});

it('anchors toolbar references to the editor when an untouched caret has no geometry', async () => {
  const ref = createRef<MaterialPromptEditorHandle>();
  const bounds = vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ left: 0, bottom: 0 } as DOMRect);
  const { container } = render(<MaterialPromptEditor ref={ref} label="提示词" value="Original"
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  vi.spyOn(screen.getByRole('textbox'), 'getBoundingClientRect').mockReturnValue({ left: 200, top: 180 } as DOMRect);
  act(() => ref.current?.openReferences());
  await screen.findByRole('dialog');
  expect(container.querySelector('span[aria-hidden="true"]')).toHaveStyle({ left: '212px', top: '204px' });
  bounds.mockRestore();
});

it('inserts and edits a standalone voice from the material entry without spoken text', async () => {
  const ref = createRef<MaterialPromptEditorHandle>();
  const commit = vi.fn();
  const bounds = vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ left: 10, bottom: 20 } as DOMRect);
  render(<><button type="button" onClick={() => ref.current?.openReferences()}>引用入口</button>
    <MaterialPromptEditor ref={ref} label="提示词" value="Walk" characters={[{ id: 7, name: 'Actor' }]}
      referenceThumbnails={new Map()} renderReferencePicker={(_insert, voice) =>
        <button type="button" onClick={() => voice?.({ id: 7, name: 'Actor' })}>引用角色音色</button>}
      onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} /></>);
  fireEvent.click(screen.getByRole('button', { name: '引用入口' }));
  fireEvent.click(await screen.findByRole('button', { name: '引用角色音色' }));
  expect(screen.queryByLabelText('台词内容')).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  const voice = { type: 'voice', speakerId: 7, speakerName: 'Actor', voiceMode: 'INHERIT' };
  expect(commit).toHaveBeenLastCalledWith('Walk[音色] Actor', { version: 3, nodes: [{ type: 'text', text: 'Walk' }, voice] });
  fireEvent.click(screen.getByRole('button', { name: /编辑音色.*Actor/ }));
  fireEvent.change(screen.getByLabelText('音色模式'), { target: { value: 'NONE' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(commit.mock.calls.at(-1)?.[1].nodes.at(-1)).toEqual({ ...voice, voiceMode: 'NONE' });
  bounds.mockRestore();
});

it('previews the edited voice against other nodes without treating its previous value as a conflict', () => {
  const commit = vi.fn();
  const voice = { sourceProjectId: 12, resourceType: 'SYSTEM_AUDIO_ASSET' as const, resourceId: 71, name: 'Chosen' };
  render(<MaterialPromptEditor label="提示词" value="" characters={[{ id: 7, name: 'Actor' }]}
    document={{ version: 3, nodes: [
      { type: 'voice', speakerId: 7, speakerName: 'Actor', voiceMode: 'EXPLICIT', voice },
      { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'Hello' },
    ] }} referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} />);
  fireEvent.click(screen.getByRole('button', { name: /编辑台词/ }));
  expect(screen.getByLabelText('试听Chosen')).toHaveAttribute('src', '/api/system-audio/71/playback');
  fireEvent.click(screen.getByRole('button', { name: '取消' }));
  fireEvent.click(screen.getByRole('button', { name: /编辑音色/ }));
  fireEvent.change(screen.getByLabelText('音色模式'), { target: { value: 'NONE' } });
  expect(screen.queryByText('音色设置冲突')).not.toBeInTheDocument();
  expect(screen.queryByLabelText('试听Chosen')).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(commit.mock.calls.at(-1)?.[1].nodes[0]).toEqual({ type: 'voice', speakerId: 7, speakerName: 'Actor', voiceMode: 'NONE' });
});

it('shows inherited voices without resetting the editor or freezing them into saved dialogue', async () => {
  let resolve: (value: unknown) => void = () => {};
  voices.current.mockReturnValueOnce(new Promise(value => { resolve = value; }));
  const document: StoryboardPromptDocument = { version: 3, nodes: [
    { type: 'text', text: 'Original ' },
    { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'Line' },
  ] };
  const change = vi.fn();
  render(<MaterialPromptEditor projectId={12} label="提示词" value="" document={document}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  const originalText = editor.firstChild;
  await act(async () => resolve({ success: true, data: { name: 'Default voice' } }));
  expect(await screen.findByRole('button', { name: /继承音色：Default voice/ })).toBeInTheDocument();
  expect(editor.firstChild).toBe(originalText);
  fireEvent.input(editor);
  expect(change).toHaveBeenLastCalledWith('Original [对白] Actor：Line', document);
});

it('shows a bound variant override and does not fall back when its query fails', async () => {
  voices.storyboard.mockResolvedValueOnce({ success: true, data: { overridden: true, audio: { name: 'Shot voice' } } });
  const document: StoryboardPromptDocument = { version: 3, nodes: [
    { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'Line' },
  ] };
  const props = { projectId: 12, storyboardId: 3, label: '提示词', value: '', document,
    referenceThumbnails: new Map<string, string>(), renderReferencePicker: () => null,
    onChange: vi.fn(), onCommit: vi.fn(), onFocus: vi.fn(), onBlur: vi.fn() };
  const { rerender } = render(<MaterialPromptEditor {...props} assetReferences={[
    { id: 91, assetType: 'CHARACTER', assetId: 7, variantId: 71 },
  ]} />);
  expect(await screen.findByRole('button', { name: /分镜音色：Shot voice/ })).toBeInTheDocument();
  expect(voices.storyboard).toHaveBeenLastCalledWith(12, 7, { id: 3, variantId: 71 }, expect.any(AbortSignal));
  voices.storyboard.mockResolvedValueOnce({ success: false });
  rerender(<MaterialPromptEditor {...props} assetReferences={[
    { id: 92, assetType: 'CHARACTER', assetId: 7, variantId: 72 },
  ]} />);
  expect(await screen.findByRole('button', { name: /音色读取失败/ })).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /未配置|Shot voice/ })).not.toBeInTheDocument();
});

it('discards late inherited voice responses when switching project', async () => {
  let resolve: (value: unknown) => void = () => {};
  voices.current.mockReturnValueOnce(new Promise(value => { resolve = value; }));
  const document: StoryboardPromptDocument = { version: 3, nodes: [
    { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'Line' },
  ] };
  const props = { label: '提示词', value: '', document, referenceThumbnails: new Map<string, string>(),
    renderReferencePicker: () => null, onChange: vi.fn(), onCommit: vi.fn(), onFocus: vi.fn(), onBlur: vi.fn() };
  const { rerender } = render(<MaterialPromptEditor {...props} projectId={12} />);
  await waitFor(() => expect(voices.current).toHaveBeenLastCalledWith(12, 7, expect.any(AbortSignal)));
  const signal = voices.current.mock.calls.at(-1)?.[2] as AbortSignal;
  voices.current.mockResolvedValueOnce({ success: true, data: null });
  rerender(<MaterialPromptEditor {...props} projectId={13} />);
  expect(await screen.findByRole('button', { name: /音色未配置/ })).toBeInTheDocument();
  expect(signal.aborted).toBe(true);
  await act(async () => resolve({ success: true, data: { name: 'Stale voice' } }));
  expect(screen.queryByText(/Stale voice/)).not.toBeInTheDocument();
});

it('shows the character-wide explicit selection on inherited lines without querying defaults', async () => {
  voices.current.mockClear();
  const document: StoryboardPromptDocument = { version: 3, nodes: [
    { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'First' },
    { type: 'dialogue', shotId: 'b', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'Second', voiceMode: 'EXPLICIT',
      voice: { sourceProjectId: 12, resourceType: 'SYSTEM_AUDIO_ASSET', resourceId: 71, name: 'Chosen' } },
  ] };
  render(<MaterialPromptEditor projectId={12} label="提示词" value="" document={document}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  expect(await screen.findByRole('button', { name: /First.*本分镜指定音色：Chosen/ })).toBeInTheDocument();
  expect(voices.current).not.toHaveBeenCalled();
});

it('keeps duration and audio icons decorative and edits by clicking the clock', () => {
  const commit = vi.fn();
  render(<MaterialPromptEditor label="提示词" value="" document={{ version: 3, nodes: [
    { type: 'duration', shotId: 'a', seconds: 2.5 },
    { type: 'dialogue', shotId: 'a', kind: 'NARRATION', text: 'Line' },
  ] }} referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const clock = screen.getByRole('button', { name: '编辑时长 2.5s' }).querySelector('svg');
  expect(clock).toHaveAttribute('aria-hidden', 'true');
  expect(screen.getByRole('button', { name: /编辑台词/ }).querySelector('svg')).toHaveAttribute('aria-hidden', 'true');
  if (!clock) throw new Error('Expected clock icon');
  fireEvent.click(clock);
  fireEvent.change(screen.getByLabelText('镜头时长（秒）'), { target: { value: '3.2' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(screen.getByRole('button', { name: '编辑时长 3.2s' }).querySelector('svg')).not.toBeNull();
  expect(commit).toHaveBeenLastCalledWith('3.2s[旁白 VO] Line', { version: 3, nodes: [
    { type: 'duration', shotId: 'a', seconds: 3.2 },
    { type: 'dialogue', shotId: 'a', kind: 'NARRATION', text: 'Line' },
  ] });
});

it('shows every bound variant voice and preserves an explicitly disabled character voice', async () => {
  voices.storyboard.mockResolvedValueOnce({ success: true, data: { overridden: true, audio: { name: 'Young voice' } } })
    .mockResolvedValueOnce({ success: true, data: { overridden: true, audio: { name: 'Older voice' } } });
  voices.current.mockClear();
  render(<MaterialPromptEditor projectId={12} storyboardId={3} assetReferences={[
    { id: 91, assetType: 'CHARACTER', assetId: 7, variantId: 71 }, { id: 92, assetType: 'CHARACTER', assetId: 7, variantId: 72 },
  ]} label="提示词" value="" document={{ version: 3, nodes: [
    { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'First' },
    { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 8, speakerName: 'Other', text: 'Second' },
    { type: 'dialogue', shotId: 'b', kind: 'DIALOGUE', speakerId: 8, speakerName: 'Other', text: 'Third', voiceMode: 'NONE' },
  ] }} referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  expect(await screen.findByRole('button', { name: /First.*Young voice.*Older voice/ })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: /Second.*无参考音色/ })).toBeInTheDocument();
  expect(voices.current).not.toHaveBeenCalled();
});

it('flags conflicting explicit voice identities even when their names are the same', () => {
  const voice = { sourceProjectId: 12, resourceType: 'SYSTEM_AUDIO_ASSET' as const, resourceId: 71, name: 'Same' };
  render(<MaterialPromptEditor label="提示词" value="" document={{ version: 3, nodes: [
    { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'First' },
    { type: 'dialogue', shotId: 'b', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'Second', voiceMode: 'EXPLICIT', voice },
    { type: 'dialogue', shotId: 'c', kind: 'DIALOGUE', speakerId: 7, speakerName: 'Actor', text: 'Third', voiceMode: 'EXPLICIT', voice: { ...voice, resourceId: 72 } },
  ] }} referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  expect(screen.getByRole('button', { name: /First.*音色设置冲突/ })).toBeInTheDocument();
});

it('keeps the reference picker open when Escape comes from a nested preview portal', async () => {
  const ref = createRef<MaterialPromptEditorHandle>();
  const blur = vi.fn();
  const previewChanged = vi.fn();
  const bounds = vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ left: 10, bottom: 20 } as DOMRect);
  render(<><button type="button" onClick={() => ref.current?.openReferences()}>引用入口</button>
    <MaterialPromptEditor ref={ref} label="提示词" value="Original" referenceThumbnails={new Map()}
      renderReferencePicker={() => <>
        <button type="button">引用帧</button>
        <Image src="/frame.png" alt="Preview frame" preview={{ onOpenChange: previewChanged }} />
      </>}
      onChange={vi.fn()} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={blur} /></>);
  fireEvent.click(screen.getByRole('button', { name: '引用入口' }));
  fireEvent.click(await screen.findByAltText('Preview frame'));
  fireEvent.keyDown(await screen.findByRole('dialog', { name: 'Preview frame' }), { key: 'Escape' });
  expect(previewChanged).toHaveBeenLastCalledWith(false);
  expect(screen.getByRole('dialog', { name: '提示词引用素材' })).toBeInTheDocument();
  expect(blur).not.toHaveBeenCalled();
  fireEvent.keyDown(screen.getByRole('button', { name: '引用帧' }), { key: 'Escape' });
  expect(screen.queryByRole('dialog', { name: '提示词引用素材' })).not.toBeInTheDocument();
  expect(screen.getByRole('textbox', { name: '提示词' })).toHaveFocus();
  expect(blur).not.toHaveBeenCalled();
  bounds.mockRestore();
});

it('opens toolbar tools at the saved caret without replacing ordinary text', async () => {
  const ref = createRef<MaterialPromptEditorHandle>();
  const commit = vi.fn();
  const bounds = vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ left: 10, bottom: 20 } as DOMRect);
  render(<><button type="button" onClick={() => ref.current?.openReferences()}>引用入口</button>
    <MaterialPromptEditor ref={ref} label="提示词" value="前后" referenceThumbnails={new Map()}
      renderReferencePicker={() => null} onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} /></>);
  const editor = screen.getByRole('textbox');
  const text = editor.firstChild;
  if (!text) throw new Error('Expected editor text');
  const range = window.document.createRange(); range.setStart(text, 1); range.collapse(true);
  window.getSelection()?.removeAllRanges(); window.getSelection()?.addRange(range);
  fireEvent.keyUp(editor);
  fireEvent.click(screen.getByRole('button', { name: '引用入口' }));
  fireEvent.click(await screen.findByRole('tab', { name: '工具' }));
  fireEvent.click(screen.getByRole('button', { name: '添加镜头时长' }));
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(commit).toHaveBeenLastCalledWith('前2s后', { version: 3, nodes: [
    { type: 'text', text: '前' }, expect.objectContaining({ type: 'duration', seconds: 2 }), { type: 'text', text: '后' },
  ] });
  bounds.mockRestore();
});

it('inserts a frame beside a tool when the saved caret is inside its label', async () => {
  const ref = createRef<MaterialPromptEditorHandle>();
  const commit = vi.fn();
  const bounds = vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ left: 10, bottom: 20 } as DOMRect);
  render(<><button type="button" onClick={() => ref.current?.openReferences()}>引用入口</button>
    <MaterialPromptEditor ref={ref} label="提示词" value="" document={{ version: 3, nodes: [
      { type: 'dialogue', shotId: 'a', kind: 'NARRATION', text: 'Original' },
    ] }} referenceThumbnails={new Map()} renderReferencePicker={insert =>
      <button type="button" onClick={() => insert({ type: 'mention', mediaType: 'IMAGE', sourceType: 'VIDEO_FRAME', sourceId: 9101, displayName: 'Frame' })}>插入帧</button>}
      onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} /></>);
  const editor = screen.getByRole('textbox');
  const label = editor.querySelector('.storyboard-prompt-tool-label')?.firstChild;
  if (!label) throw new Error('Expected tool label text');
  const range = window.document.createRange(); range.setStart(label, 2); range.collapse(true);
  window.getSelection()?.removeAllRanges(); window.getSelection()?.addRange(range);
  fireEvent.mouseUp(editor);
  expect(window.getSelection()?.getRangeAt(0).startContainer).toBe(editor);
  expect(window.getSelection()?.getRangeAt(0).startOffset).toBe(1);
  fireEvent.click(screen.getByRole('button', { name: '引用入口' }));
  fireEvent.click(await screen.findByRole('button', { name: '插入帧' }));
  expect(commit).toHaveBeenLastCalledWith(expect.any(String), { version: 3, nodes: [
    expect.objectContaining({ type: 'dialogue', text: 'Original' }),
    expect.objectContaining({ type: 'mention', sourceType: 'VIDEO_FRAME', sourceId: 9101 }),
  ] });
  bounds.mockRestore();
});

it('preserves formal binding origin when reading edited mentions', () => {
  const change = vi.fn();
  const document = { version: 3 as const, nodes: [{ type: 'mention' as const, mediaType: 'IMAGE' as const,
    sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 42, variantId: 42,
    assetType: 'CHARACTER' as const, assetId: 7, displayName: 'Actor', bindingSource: 'FORMAL' as const }] };
  render(<MaterialPromptEditor label="提示词" value="" document={document}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  fireEvent.input(screen.getByRole('textbox'));
  expect(change).toHaveBeenLastCalledWith('Actor', document);
});

it('converts pasted typed asset markers to formal tags and preserves line breaks', () => {
  const commit = vi.fn();
  const binding = { assetType: 'CHARACTER' as const, assetId: 7, assetName: '方素兰', sourceName: '方素兰',
    variantId: 71, variantName: '默认形态', resolutionStatus: 'RESOLVED' as const,
    referenceRole: 'VISIBLE' as const, sortOrder: 0, sourceType: 'MANUAL' as const, lockedByUser: true };
  render(<MaterialPromptEditor label="提示词" value="" promptAssetReferences={[binding]}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  fireEvent.paste(editor, { clipboardData: { getData: () => '动作：[[角色:方素兰]]走进来。\n下一镜。' } });

  expect(editor.querySelector('.storyboard-prompt-reference')).toHaveTextContent('方素兰 / 默认形态');
  expect(editor.textContent).toContain('动作：方素兰 / 默认形态走进来。\n下一镜。');
  expect(commit).toHaveBeenLastCalledWith('动作：方素兰 / 默认形态走进来。\n下一镜。', {
    version: 2, nodes: [
      { type: 'text', text: '动作：' },
      { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 71,
        assetType: 'CHARACTER', assetId: 7, variantId: 71, displayName: '方素兰 / 默认形态', bindingSource: 'FORMAL' },
      { type: 'text', text: '走进来。\n下一镜。' },
    ],
  });
});

it('binds a pasted single-line dialogue to the current storyboard character instead of a project homonym', () => {
  const commit = vi.fn();
  render(<MaterialPromptEditor label="提示词" value="" promptAssetReferences={[
    { assetType: 'CHARACTER', assetId: 7, assetName: '方素兰', variantId: 71, variantName: '黑色西装',
      resolutionStatus: 'RESOLVED', referenceRole: 'VISIBLE', sortOrder: 0, sourceType: 'MANUAL', lockedByUser: true },
  ]} characters={[{ id: 7, name: '方素兰', aliases: ['方董'] }, { id: 9, name: '方董' }]}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} />);
  fireEvent.paste(screen.getByRole('textbox'), { clipboardData: { getData: (type: string) =>
    type === 'text/plain' ? '方董说：“先等一下。”' : '' } });
  expect(commit).toHaveBeenCalledWith('[对白] 方素兰：先等一下。', {
    version: 3, nodes: [expect.objectContaining({ type: 'dialogue', kind: 'DIALOGUE', speakerId: 7,
      speakerName: '方素兰', text: '先等一下。' })],
  });
});

it('imports a formatted external prompt using selected shapes, stable shot IDs and the original voice choice', () => {
  const commit = vi.fn();
  const binding = { resolutionStatus: 'RESOLVED', referenceRole: 'VISIBLE', sortOrder: 0,
    sourceType: 'MANUAL', lockedByUser: true, imageUrl: '/test.png' } as const;
  const original: StoryboardPromptDocument = { version: 3, nodes: [
    { type: 'duration', shotId: 'known-1', seconds: 1 },
    { type: 'dialogue', shotId: 'known-1', kind: 'DIALOGUE', speakerId: 7,
      speakerName: '方素兰', text: '先等一下。', voiceMode: 'NONE' },
  ] };
  render(<MaterialPromptEditor label="提示词" value="" document={original} promptAssetReferences={[
    { ...binding, assetType: 'SCENE', assetId: 8, assetName: '办公室', variantId: 81, variantName: '夜景' },
    { ...binding, assetType: 'PROP', assetId: 9, assetName: '手机', variantId: 91, variantName: '黑色' },
    { ...binding, assetType: 'CHARACTER', assetId: 7, assetName: '方素兰', variantId: 71, variantName: '黑色西装' },
  ]} characters={[{ id: 7, name: '方素兰' }]}
    promptShots={[{ shotNo: 1, shotId: 'known-1' }, { shotNo: 2, shotId: 'known-2' }]}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  const range = window.document.createRange();
  range.selectNodeContents(editor);
  window.getSelection()?.removeAllRanges();
  window.getSelection()?.addRange(range);
  const pasted = '### 素材引用\n【场景】\n<办公室 / 夜景>参考办公室。\n道具：手机\n### 画面描写\n镜头1 2s\n[声音] [对白] 方素兰：先等一下。\n\n镜头2\n1.5s[站位] [[角色:方素兰]]站在门旁。\n门牌写着“营业中”。';
  fireEvent.paste(editor, { clipboardData: { getData: (type: string) => type === 'text/plain' ? pasted : '' } });
  const [plain, saved] = commit.mock.lastCall as [string, StoryboardPromptDocument];
  expect(plain).toContain('\n\n镜头2\n1.5s[站位]');
  expect(plain).toContain('门牌写着“营业中”。');
  expect(saved.nodes.filter(node => node.type === 'mention').map(node => node.variantId)).toEqual([81, 81, 91, 71]);
  expect(saved.nodes.filter(node => node.type === 'duration')).toEqual([
    { type: 'duration', shotId: 'known-1', seconds: 2 },
    { type: 'duration', shotId: 'known-2', seconds: 1.5 },
  ]);
  expect(saved.nodes.filter(node => node.type === 'dialogue')).toEqual([
    expect.objectContaining({ type: 'dialogue', shotId: 'known-1', speakerId: 7, text: '先等一下。', voiceMode: 'NONE' }),
  ]);
});

it('identifies formal references without adding origin labels to the saved prompt', () => {
  const change = vi.fn();
  const document: StoryboardPromptDocument = { version: 3, nodes: [
    { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 42,
      variantId: 42, assetType: 'CHARACTER', assetId: 7, displayName: 'Actor', bindingSource: 'FORMAL' },
    { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT', sourceId: 43,
      variantId: 43, assetType: 'CHARACTER', assetId: 7, displayName: 'Explicit actor' },
  ] };
  render(<MaterialPromptEditor label="提示词" value="" document={document}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const formal = screen.getByRole('note', { name: 'Actor · 正式资产绑定' });
  expect(formal).toHaveAttribute('title', 'Actor · 正式资产绑定');
  expect(screen.getAllByRole('note')).toHaveLength(1);
  expect(screen.getByRole('textbox').textContent).toBe('ActorExplicit actor');
  fireEvent.input(screen.getByRole('textbox'));
  expect(change).toHaveBeenLastCalledWith('ActorExplicit actor', document);
});

it('preserves a noncollapsed selection inside an atomic label for copying', () => {
  render(<MaterialPromptEditor label="提示词" value="" document={{ version: 3, nodes: [
    { type: 'dialogue', shotId: 'a', kind: 'NARRATION', text: 'Original' },
  ] }} referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  const text = editor.querySelector('.storyboard-prompt-tool-label')?.firstChild;
  if (!text) throw new Error('Expected tool label text');
  const range = window.document.createRange();
  range.setStart(text, 1);
  range.setEnd(text, 4);
  const selection = window.getSelection();
  selection?.removeAllRanges();
  selection?.addRange(range);
  const selected = selection?.toString();
  fireEvent.keyUp(editor, { key: 'ArrowRight', shiftKey: true });
  expect(selection?.isCollapsed).toBe(false);
  expect(selection?.toString()).toBe(selected);
  expect(selection?.getRangeAt(0).startContainer).toBe(text);
});

it.each(['null', '{', '{"type":"duration"}', '{"type":"duration","shotId":"a","seconds":0}',
  '{"type":"dialogue","shotId":"a","kind":"DIALOGUE"}'])('keeps damaged tool metadata as visible text: %s', metadata => {
  const change = vi.fn();
  render(<MaterialPromptEditor label="提示词" value="" referenceThumbnails={new Map()}
    renderReferencePicker={() => null} onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  const pasted = window.document.createElement('span');
  pasted.dataset.promptTool = metadata;
  pasted.textContent = '保留原文';
  editor.append(pasted);
  fireEvent.input(editor);
  expect(change).toHaveBeenLastCalledWith('保留原文', { version: 2, nodes: [{ type: 'text', text: '保留原文' }] });
  fireEvent.click(pasted);
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
});

it.each([
  { voiceMode: 'EXPLICIT' },
  { voiceMode: 'EXPLICIT', voice: { sourceProjectId: 12, resourceType: 'SYSTEM_AUDIO_ASSET', resourceId: 0 } },
  { voiceMode: 'EXPLICIT', voice: { sourceProjectId: '12', resourceType: 'SYSTEM_AUDIO_ASSET', resourceId: 71 } },
  { voiceMode: 'EXPLICIT', voice: { sourceProjectId: 12, resourceType: 'VIDEO_FRAME', resourceId: 71 } },
  { voiceMode: 'NONE', voice: { sourceProjectId: 12, resourceType: 'SYSTEM_AUDIO_ASSET', resourceId: 71 } },
  { voiceMode: 'UNKNOWN' },
  { speakerId: -7 },
  { speakerName: '' },
])('keeps damaged voice and dialogue metadata as text: %j', invalid => {
  const change = vi.fn();
  render(<MaterialPromptEditor label="提示词" value="" referenceThumbnails={new Map()}
    renderReferencePicker={() => null} onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  for (const type of ['voice', 'dialogue']) {
    const pasted = window.document.createElement('span');
    pasted.dataset.promptTool = JSON.stringify({ type, speakerId: 7, speakerName: 'Actor', voiceMode: 'INHERIT',
      ...(type === 'dialogue' ? { shotId: 'a', text: 'Original', kind: 'DIALOGUE' } : {}), ...invalid });
    pasted.textContent = '保留原文';
    editor.replaceChildren(pasted);
    fireEvent.input(editor);
    expect(change).toHaveBeenLastCalledWith('保留原文', { version: 2, nodes: [{ type: 'text', text: '保留原文' }] });
    fireEvent.click(pasted);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  }
});

it('preserves copied standalone explicit, inherited and disabled voices without adding speech', () => {
  const nodes: StoryboardPromptDocument['nodes'] = [
    { type: 'voice', speakerId: 7, speakerName: 'Actor', voiceMode: 'EXPLICIT',
      voice: { sourceProjectId: 12, resourceType: 'SYSTEM_AUDIO_ASSET', resourceId: 71, name: 'Chosen' } },
    { type: 'voice', speakerId: 8, speakerName: 'Other', voiceMode: 'INHERIT' },
    { type: 'voice', speakerId: 9, speakerName: 'Silent', voiceMode: 'NONE' },
  ];
  const change = vi.fn();
  render(<MaterialPromptEditor label="提示词" value="" document={{ version: 3, nodes }}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  const copied = window.document.createElement('span');
  copied.innerHTML = editor.innerHTML;
  editor.replaceChildren(copied);
  fireEvent.input(editor);
  expect(change).toHaveBeenLastCalledWith('[音色] Actor[音色] Other[音色] Silent', { version: 3, nodes });
});

it('preserves structured tools when ordinary text is edited', () => {
  const document: StoryboardPromptDocument = { version: 3, nodes: [
    { type: 'text', text: '镜头1 ' },
    { type: 'duration', shotId: 'shot-1', seconds: 2.5 },
    { type: 'dialogue', shotId: 'shot-1', kind: 'DIALOGUE', speakerId: 7, speakerName: '角色甲', text: '原话。' },
  ] };
  const change = vi.fn();
  render(<MaterialPromptEditor label="提示词" value="" document={document}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  expect(editor).toHaveTextContent('镜头1 2.5s[对白] 角色甲：原话。');
  editor.appendChild(window.document.createTextNode('补充动作'));
  fireEvent.input(editor);
  expect(change).toHaveBeenLastCalledWith('镜头1 2.5s[对白] 角色甲：原话。补充动作', {
    version: 3, nodes: [...document.nodes, { type: 'text', text: '补充动作' }],
  });
});

it('restores a saved video frame thumbnail without a loaded source episode', () => {
  render(<MaterialPromptEditor projectId={12} label="提示词" value="" document={{ version: 2, nodes: [
    { type: 'mention', mediaType: 'IMAGE', sourceType: 'VIDEO_FRAME', sourceId: 501, displayName: '第7集截图' },
  ] }} referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  expect(screen.getByAltText('第7集截图参考图')).toHaveAttribute('src', '/api/projects/12/ai-image-results/501/thumbnail');
});

it('reads copied mixed tool markup without losing resource or voice identities', () => {
  const nodes: StoryboardPromptDocument['nodes'] = [
    { type: 'duration', shotId: 'copied-shot', seconds: 2.5 },
    { type: 'dialogue', shotId: 'copied-shot', kind: 'DIALOGUE', text: '逐字保留。',
      speakerId: 7, speakerName: '角色甲', sourceSegmentId: 'S2', voiceMode: 'EXPLICIT',
      voice: { sourceProjectId: 12, resourceType: 'SYSTEM_AUDIO_ASSET', resourceId: 71, name: '音色甲' } },
    { type: 'mention', mediaType: 'IMAGE', sourceType: 'VIDEO_FRAME', sourceId: 501, displayName: '历史截帧' },
  ];
  const change = vi.fn();
  render(<MaterialPromptEditor label="提示词" value="" document={{ version: 3, nodes }}
    referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  const copied = window.document.createElement('span');
  copied.innerHTML = editor.innerHTML;
  editor.replaceChildren(copied);
  fireEvent.input(editor);
  expect(change).toHaveBeenLastCalledWith(expect.any(String), { version: 3, nodes: [
    nodes[0], nodes[1], expect.objectContaining(nodes[2]),
  ] });
});

it('waits for composition to end before opening the reference picker', async () => {
  const bounds = vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ left: 10, bottom: 20 } as DOMRect);
  render(<MaterialPromptEditor label="提示词" value="" referenceThumbnails={new Map()}
    renderReferencePicker={() => <span>引用候选</span>} onChange={vi.fn()} onCommit={vi.fn()}
    onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  fireEvent.compositionStart(editor);
  editor.textContent = '中文＠';
  const text = editor.firstChild;
  if (!text) throw new Error('Expected composition text');
  const caret = window.document.createRange(); caret.selectNodeContents(text); caret.collapse(false);
  window.getSelection()?.removeAllRanges(); window.getSelection()?.addRange(caret);
  fireEvent.input(editor, { isComposing: true });
  expect(screen.queryByText('引用候选')).not.toBeInTheDocument();
  fireEvent.compositionEnd(editor);
  expect(await screen.findByText('引用候选')).toBeInTheDocument();
  bounds.mockRestore();
});

it('edits an existing duration without changing its shot identity', () => {
  const commit = vi.fn();
  render(<MaterialPromptEditor label="提示词" value="" document={{ version: 3, nodes: [
    { type: 'duration', shotId: 'original-shot', seconds: 2.5 },
  ] }} referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} />);
  fireEvent.click(screen.getByRole('button', { name: '编辑时长 2.5s' }));
  fireEvent.change(screen.getByLabelText('镜头时长（秒）'), { target: { value: '3.2' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(commit).toHaveBeenLastCalledWith('3.2s', { version: 3, nodes: [
    { type: 'duration', shotId: 'original-shot', seconds: 3.2 },
  ] });
});

it('shows the selected voice inline without adding its label to spoken text', () => {
  const change = vi.fn();
  const document: StoryboardPromptDocument = { version: 3, nodes: [{ type: 'dialogue', shotId: 'a',
    kind: 'DIALOGUE', speakerId: 7, speakerName: '角色甲', text: '原话。', voiceMode: 'EXPLICIT',
    voice: { sourceProjectId: 2, resourceType: 'PROJECT_AUDIO_ASSET', resourceId: 50, name: '清朗少年' } }] };
  render(<MaterialPromptEditor label="提示词" value="" document={document} referenceThumbnails={new Map()}
    renderReferencePicker={() => null} onChange={change} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  expect(screen.getByRole('button', { name: /编辑台词.*清朗少年/ })).toHaveTextContent('清朗少年');
  fireEvent.input(screen.getByRole('textbox'));
  expect(change).toHaveBeenLastCalledWith('[对白] 角色甲：原话。', document);
});

it('shows ambiguous Agent speakers as awaiting confirmation', () => {
  render(<MaterialPromptEditor label="提示词" value="" document={{ version: 3, nodes: [
    { type: 'dialogue', shotId: 'a', kind: 'DIALOGUE', text: 'Serena: No...', speakerResolution: 'AMBIGUOUS' },
  ] }} referenceThumbnails={new Map()} renderReferencePicker={() => null}
    onChange={vi.fn()} onCommit={vi.fn()} onFocus={vi.fn()} onBlur={vi.fn()} />);
  expect(screen.getByRole('button', { name: /说话人待确认/ })).toHaveTextContent('说话人待确认');
});

it('opens separate material and tool tabs and inserts a duration at the trigger', async () => {
  const commit = vi.fn();
  const bounds = vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ left: 10, bottom: 20 } as DOMRect);
  render(<MaterialPromptEditor label="提示词" value="@" referenceThumbnails={new Map()}
    renderReferencePicker={() => <span>素材列表</span>} onChange={vi.fn()} onCommit={commit} onFocus={vi.fn()} onBlur={vi.fn()} />);
  const editor = screen.getByRole('textbox');
  const range = window.document.createRange();
  const text = editor.firstChild;
  if (!text) throw new Error('Expected prompt trigger text');
  range.setStart(text, 1); range.collapse(true);
  window.getSelection()?.removeAllRanges(); window.getSelection()?.addRange(range);
  fireEvent.input(editor);
  expect(await screen.findByRole('tab', { name: '素材' })).toHaveAttribute('aria-selected', 'true');
  fireEvent.click(screen.getByRole('tab', { name: '工具' }));
  fireEvent.click(await screen.findByRole('button', { name: '添加镜头时长' }));
  fireEvent.change(screen.getByLabelText('镜头时长（秒）'), { target: { value: '2.5' } });
  fireEvent.click(screen.getByRole('button', { name: '确定' }));
  expect(commit).toHaveBeenLastCalledWith('2.5s', { version: 3, nodes: [expect.objectContaining({ type: 'duration', seconds: 2.5 })] });
  bounds.mockRestore();
});

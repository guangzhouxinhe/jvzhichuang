import { Image, Popover, Tabs } from 'antd';
import ClockIcon from '@ant-design/icons/ClockCircleOutlined';
import FontSizeOutlined from '@ant-design/icons/FontSizeOutlined';
import VideoCameraAddOutlined from '@ant-design/icons/VideoCameraAddOutlined';
import AudioOutlined from '@ant-design/icons-svg/es/asn/AudioOutlined';
import ClockCircleOutlined from '@ant-design/icons-svg/es/asn/ClockCircleOutlined';
import type { AbstractNode } from '@ant-design/icons-svg/es/types';
import PromptToolForm, { type PromptToolNode } from './PromptToolForm';
import usePromptVoiceLabels, { type PromptVoiceBinding } from './usePromptVoiceLabels';
import './prompt-tools.css';
import {
  type ReactNode,
  type Ref,
  useImperativeHandle,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import type { CharacterAsset, StoryboardAssetReference, StoryboardInternalShot, StoryboardPromptDocument, StoryboardPromptNode } from './service';
import { originalReferenceImageUrl, parsePastedPrompt, promptNodeText, promptText, VIDEO_PROMPT_MAX_LENGTH } from './storyboard-references';
import { promptLength, type PromptRange } from './prompt-assistant-document';

type PromptReferenceOption = Extract<StoryboardPromptNode, { type: 'mention' }>;
export type MaterialPromptEditorHandle = {
  getSelection: () => PromptRange | undefined;
  openReferences: () => void;
  appendReference: (reference: PromptReferenceOption) => void;
};

type ToolEdit = { type: PromptToolNode['type']; element?: HTMLElement; initial?: PromptToolNode; shotId: string };
type EditorPosition = {
  range: Range;
  viewport: { element: Element; top: number; left: number }[];
};
type ReferenceSession = EditorPosition & {
  left: number;
  top: number;
  trigger: 'at' | 'toolbar' | 'tag';
  tool?: ToolEdit;
};

const captureViewport = (editor: HTMLElement): EditorPosition['viewport'] => {
  const viewport: EditorPosition['viewport'] = [];
  for (let element: Element | null = editor; element; element = element.parentElement) {
    if (element === editor || element === window.document.scrollingElement ||
      element.scrollHeight > element.clientHeight || element.scrollWidth > element.clientWidth) {
      viewport.push({ element, top: element.scrollTop, left: element.scrollLeft });
    }
  }
  return viewport;
};

const restoreViewport = (viewport: EditorPosition['viewport']) => {
  viewport.forEach(({ element, top, left }) => {
    if (element.scrollTop !== top) element.scrollTop = top;
    if (element.scrollLeft !== left) element.scrollLeft = left;
  });
};

const selectRange = (range: Range) => {
  const selection = window.getSelection();
  selection?.removeAllRanges();
  selection?.addRange(range);
};

const rangeAfterAtomic = (editor: HTMLElement, range: Range) => {
  const container = range.endContainer;
  const atomic = (container instanceof Element ? container : container.parentElement)
    ?.closest('[contenteditable="false"]');
  if (atomic && editor.contains(atomic)) {
    range.setStartAfter(atomic);
    range.collapse(true);
  }
  return range;
};

// Only remap a caret when its unchanged text or tag boundary has one unambiguous match.
const mapCaret = (editor: HTMLElement, fragment: DocumentFragment, range?: Range | null) => {
  if (!range?.collapsed) return undefined;
  const { startContainer, startOffset } = range;
  const after = startContainer === editor;
  const node = after ? editor.childNodes[startOffset - 1] : startContainer;
  if (!node || node.parentNode !== editor || (!after && node.nodeType !== Node.TEXT_NODE)) return undefined;
  if (Array.from(editor.childNodes).filter(child => child.isEqualNode(node)).length !== 1) return undefined;
  const matches = Array.from(fragment.childNodes).filter(child => child.isEqualNode(node));
  if (matches.length !== 1) return undefined;
  const caret = window.document.createRange();
  if (!after) caret.setStart(matches[0], startOffset);
  return { caret, after: after ? matches[0] : undefined };
};

const readPromptTool = (element: HTMLElement): PromptToolNode | undefined => {
  try {
    const node = JSON.parse(element.dataset.promptTool || 'null');
    if (node?.type === 'voice' || node?.type === 'dialogue') {
      const mode = node.voiceMode ?? 'INHERIT';
      if (!['INHERIT', 'NONE', 'EXPLICIT'].includes(mode)) return;
      if (node.type === 'voice' || mode !== 'INHERIT' || node.speakerId != null) {
        if (!Number.isSafeInteger(node.speakerId) || node.speakerId <= 0
          || typeof node.speakerName !== 'string' || !node.speakerName.trim()) return;
      }
      if (mode === 'EXPLICIT') {
        const voice = node.voice;
        if (!Number.isSafeInteger(voice?.sourceProjectId) || voice.sourceProjectId <= 0
          || !Number.isSafeInteger(voice?.resourceId) || voice.resourceId <= 0
          || !['PROJECT_AUDIO_ASSET', 'AI_VOICE_RESULT', 'SYSTEM_AUDIO_ASSET'].includes(voice.resourceType)
          || (voice.name != null && typeof voice.name !== 'string')) return;
      } else if (node.voice != null) return;
      if (node.type === 'voice') return node;
    }
    if (!node || typeof node.shotId !== 'string' || !node.shotId.trim()) return;
    if (node.type === 'duration' && typeof node.seconds === 'number'
      && Number.isFinite(node.seconds) && node.seconds > 0) return node;
    if (node.type === 'dialogue' && typeof node.text === 'string' && node.text.trim()
      && ['DIALOGUE', 'NARRATION', 'INNER_OS'].includes(node.kind)) return node;
  } catch { /* Invalid pasted metadata remains plain text. */ }
  return undefined;
};

const toolLabel = (node: PromptToolNode, voiceLabels?: ReadonlyMap<number, string>) => {
  const voice = node.type !== 'duration' && node.voiceMode === 'EXPLICIT'
    ? ` [音色：${node.voice?.name || '已指定'}]`
    : node.type !== 'duration' && node.voiceMode === 'NONE' ? ' [无参考音色]'
      : node.type !== 'duration' && node.speakerId ? ` [${voiceLabels?.get(node.speakerId) || '继承角色音色'}]` : '';
  const pending = node.type === 'dialogue' && !node.speakerId && node.speakerResolution
    && node.speakerResolution !== 'RESOLVED' ? ' [说话人待确认]' : '';
  return promptNodeText(node) + voice + pending;
};

const iconElement = (node: AbstractNode): SVGElement => {
  const element = window.document.createElementNS('http://www.w3.org/2000/svg', node.tag);
  Object.entries(node.attrs).forEach(([name, value]) => { element.setAttribute(name, value); });
  node.children?.forEach(child => { element.append(iconElement(child)); });
  return element;
};

const createPromptTool = (node: PromptToolNode, voiceLabels?: ReadonlyMap<number, string>) => {
  const tool = window.document.createElement('span');
  tool.contentEditable = 'false';
  tool.tabIndex = 0;
  tool.setAttribute('role', 'button');
  const label = toolLabel(node, voiceLabels);
  tool.setAttribute('aria-label', `编辑${node.type === 'duration' ? '时长' : node.type === 'voice' ? '音色' : '台词'} ${label}`);
  tool.dataset.promptTool = JSON.stringify(node);
  tool.className = 'storyboard-prompt-reference';
  const text = window.document.createElement('span');
  text.className = 'storyboard-prompt-tool-label';
  text.textContent = label;
  const definition = node.type === 'duration' ? ClockCircleOutlined : AudioOutlined;
  const icon = iconElement(typeof definition.icon === 'function' ? definition.icon('currentColor', 'currentColor') : definition.icon);
  icon.classList.add('storyboard-prompt-tool-icon');
  icon.setAttribute('aria-hidden', 'true');
  icon.setAttribute('focusable', 'false');
  icon.setAttribute('fill', 'currentColor');
  tool.append(icon, text);
  return tool;
};

const plainTextFromDocument = (document?: StoryboardPromptDocument | null) =>
  document?.nodes
    .map(promptNodeText)
    .join('') || '';

const createPromptMention = (node: PromptReferenceOption) => {
  const mention = window.document.createElement('span');
  mention.contentEditable = 'false';
  mention.dataset.mediaType = node.mediaType;
  mention.dataset.sourceType = node.sourceType;
  mention.dataset.sourceId = String(node.sourceId);
  if (node.assetType) mention.dataset.assetType = node.assetType;
  if (node.assetId) mention.dataset.assetId = String(node.assetId);
  if (node.variantId) mention.dataset.variantId = String(node.variantId);
  mention.dataset.displayName = node.displayName;
  if (node.bindingSource === 'FORMAL') mention.dataset.bindingSource = 'FORMAL';
  mention.className = 'storyboard-prompt-reference';
  mention.title = node.displayName;
  if (node.bindingSource === 'FORMAL') {
    mention.title = `${node.displayName} · 正式资产绑定`;
    mention.setAttribute('role', 'note');
    mention.setAttribute('aria-label', mention.title);
  }
  const name = window.document.createElement('span');
  name.className = 'storyboard-prompt-reference-name';
  name.textContent = node.displayName;
  mention.append(name);
  return mention;
};

const imageMentionAt = (target: EventTarget | null) =>
  target instanceof Element
    ? target.closest<HTMLElement>('[data-image-preview]')
    : null;

const MaterialPromptEditor = ({
  ref,
  onContinue,
  resolvedVoiceLabels,
  projectId,
  storyboardId,
  assetReferences,
  promptAssetReferences,
  promptShots,
  onUnresolvedPasteAssets,
  characters = [],
  label,
  value,
  document,
  readOnly = false,
  referenceThumbnails,
  referenceOriginals,
  renderReferencePicker,
  onChange,
  onCommit,
  onFocus,
  onBlur,
}: {
  ref?: Ref<MaterialPromptEditorHandle>;
  onContinue?: () => void;
  resolvedVoiceLabels?: ReadonlyMap<number, string>;
  projectId?: number;
  storyboardId?: number;
  assetReferences?: PromptVoiceBinding[];
  promptAssetReferences?: StoryboardAssetReference[];
  promptShots?: Pick<StoryboardInternalShot, 'shotId' | 'shotNo'>[];
  onUnresolvedPasteAssets?: (names: string[]) => void;
  characters?: Pick<CharacterAsset, 'id' | 'name' | 'aliases'>[];
  label: string;
  value: string;
  document?: StoryboardPromptDocument | null;
  readOnly?: boolean;
  referenceThumbnails: ReadonlyMap<string, string>;
  referenceOriginals?: ReadonlyMap<string, string>;
  renderReferencePicker: (
    onSelect: (reference: PromptReferenceOption) => void,
    onVoice: (character: { id: number; name: string }) => void,
  ) => ReactNode;
  onChange: (plainText: string, nextDocument: StoryboardPromptDocument) => void;
  onCommit: (plainText: string, nextDocument: StoryboardPromptDocument) => void;
  onFocus: () => void;
  onBlur: () => void;
}) => {
  const editorRef = useRef<HTMLDivElement>(null);
  const [imagePreview, setImagePreview] = useState<{ src: string; alt: string; identity: string; open: boolean }>();
  const previewCaret = useRef<Range | null>(null);
  const initializedKey = useRef('');
  const identity = `${projectId ?? ''}:${storyboardId ?? ''}`;
  const initializedIdentity = useRef(identity);
  const composing = useRef(false);
  const pendingReferences = useRef<PromptReferenceOption[]>([]);
  const inserting = useRef(false);
  const savedCaret = useRef<Range | null>(null);
  const [referenceTab, setReferenceTab] = useState('materials');
  const [session, setSession] = useState<ReferenceSession>();
  const activeSession = useRef<ReferenceSession | undefined>(undefined);
  const toolEdit = session?.tool;
  const setReferenceSession = (next?: ReferenceSession) => {
    activeSession.current = next;
    setSession(next);
  };
  const [charCount, setCharCount] = useState(() =>
    document ? promptText(document).length : value.length,
  );
  const rememberCaret = () => {
    const selection = window.getSelection();
    const editor = editorRef.current;
    if (!editor || !selection?.rangeCount || !editor.contains(selection.getRangeAt(0).commonAncestorContainer)) return;
    const range = selection.getRangeAt(0).cloneRange();
    const container = range.startContainer;
    if (range.collapsed && rangeAfterAtomic(editor, range).startContainer !== container) selectRange(range);
    savedCaret.current = range;
  };
  const openSession = (editor: HTMLElement, range: Range, trigger: ReferenceSession['trigger'], tool?: ToolEdit) => {
    const rect = tool?.element?.getBoundingClientRect() || range.getBoundingClientRect();
    const editorRect = editor.getBoundingClientRect();
    setReferenceSession({ range, trigger, tool, viewport: captureViewport(editor),
      left: rect.left || editorRect.left + 12, top: rect.bottom || editorRect.top + 24 });
  };
  const openTool = (tool: ToolEdit) => {
    if (session && activeSession.current === session) setReferenceSession({ ...session, tool });
  };
  const openReferences = () => {
    const editor = editorRef.current;
    if (!editor || readOnly || composing.current) return;
    const range = savedCaret.current?.cloneRange() || window.document.createRange();
    if (!editor.contains(range.commonAncestorContainer)) { range.selectNodeContents(editor); range.collapse(false); }
    range.collapse(false);
    onFocus();
    setReferenceTab('materials');
    openSession(editor, rangeAfterAtomic(editor, range), 'toolbar');
  };
  const renderedNodes = useMemo<StoryboardPromptNode[]>(
    () =>
      document?.nodes?.length
        ? document.nodes
        : [{ type: 'text', text: value }],
    [document?.nodes, value],
  );
  const renderedKey = JSON.stringify(renderedNodes);
  const localLabels = usePromptVoiceLabels(projectId, storyboardId, resolvedVoiceLabels ? [] : renderedNodes, assetReferences);
  const voiceLabels = resolvedVoiceLabels ?? localLabels;

  useLayoutEffect(() => {
    const editor = editorRef.current;
    const sameShot = initializedIdentity.current === identity;
    if (!editor || (sameShot && (initializedKey.current === renderedKey || composing.current))) return;
    if (!sameShot) {
      composing.current = false;
      pendingReferences.current = [];
    }
    const viewport = sameShot ? captureViewport(editor) : [];
    const focused = window.document.activeElement === editor;
    const selection = window.getSelection();
    const hadSession = Boolean(activeSession.current);
    activeSession.current = undefined;
    if (hadSession) setSession(undefined);
    const fragment = window.document.createDocumentFragment();
    const fullText = renderedNodes
      .map(promptNodeText)
      .join('');
    const referenceStart = fullText.indexOf('### 素材引用');
    const referenceEnd = fullText.indexOf('### 画面描写');
    let offset = 0;
    renderedNodes.forEach((node) => {
      if (node.type === 'text') {
        let cursor = 0;
        for (const match of node.text.matchAll(/<([^<>\n]+)>/g)) {
          const position = offset + match.index;
          if (
            referenceStart >= 0 &&
            (position < referenceStart ||
              (referenceEnd >= 0 && position >= referenceEnd))
          )
            continue;
          if (match.index > cursor)
            fragment.append(
              window.document.createTextNode(
                node.text.slice(cursor, match.index),
              ),
            );
          const unbound = window.document.createElement('span');
          unbound.contentEditable = 'false';
          unbound.dataset.unboundReference = match[1].trim();
          unbound.title = '尚未绑定可用的参考图片';
          unbound.textContent = match[0];
          unbound.style.cssText =
            'display:inline-block;padding:0 4px;border-radius:4px;background:#fff3db;color:#9a5800;border:1px solid #f2ce89';
          fragment.append(unbound);
          cursor = match.index + match[0].length;
        }
        if (cursor < node.text.length)
          fragment.append(
            window.document.createTextNode(node.text.slice(cursor)),
          );
        offset += node.text.length;
        return;
      }
      if (node.type === 'mention') fragment.append(createPromptMention(node));
      else fragment.append(createPromptTool(node));
      offset += promptNodeText(node).length;
    });
    const mapped = sameShot && mapCaret(editor, fragment,
      focused && selection?.rangeCount ? selection.getRangeAt(0) : savedCaret.current);
    editor.replaceChildren(fragment);
    savedCaret.current = null;
    if (mapped) {
      if (mapped.after) mapped.caret.setStartAfter(mapped.after);
      mapped.caret.collapse(true);
      savedCaret.current = mapped.caret;
      if (focused) selectRange(mapped.caret);
    }
    if (sameShot) restoreViewport(viewport);
    else editor.scrollTop = 0;
    setCharCount(document ? promptText(document).length : fullText.length);
    initializedKey.current = renderedKey;
    initializedIdentity.current = identity;
  }, [renderedKey, renderedNodes, identity, document]);

  useLayoutEffect(() => {
    if (readOnly) {
      savedCaret.current = null;
      if (activeSession.current) {
        activeSession.current = undefined;
        setSession(undefined);
      }
    }
  }, [readOnly]);

  useLayoutEffect(() => {
    // Voice metadata is display-only; do not rebuild the editor or alter saved nodes when it arrives.
    editorRef.current?.querySelectorAll<HTMLElement>('[data-prompt-tool]').forEach(element => {
      const node = readPromptTool(element);
      if (!node) return;
      const label = toolLabel(node, voiceLabels);
      const text = element.querySelector('.storyboard-prompt-tool-label');
      if (text && text.textContent !== label) text.textContent = label;
      if (readOnly) {
        element.removeAttribute('role');
        element.removeAttribute('tabindex');
        element.removeAttribute('aria-label');
      } else {
        element.tabIndex = 0;
        element.setAttribute('role', 'button');
        element.setAttribute('aria-label', `编辑${node.type === 'duration' ? '时长' : node.type === 'voice' ? '音色' : '台词'} ${label}`);
      }
    });
  }, [voiceLabels, readOnly, renderedKey, identity]);

  useLayoutEffect(() => {
    // Update images separately so arriving metadata does not reset the editing caret.
    editorRef.current
      ?.querySelectorAll<HTMLElement>('[data-media-type="IMAGE"]')
      .forEach((mention) => {
        const key = `${mention.dataset.sourceType}:${mention.dataset.sourceId}`;
        const thumbnail = referenceThumbnails.get(key) || (projectId && mention.dataset.sourceType === 'VIDEO_FRAME'
          ? `/api/projects/${projectId}/ai-image-results/${mention.dataset.sourceId}/thumbnail` : undefined);
        const setPreviewSource = (src?: string) => {
          if (src) {
            mention.dataset.imagePreview = originalReferenceImageUrl(referenceOriginals?.get(key) || src);
            mention.tabIndex = 0;
            mention.setAttribute('role', 'button');
            mention.setAttribute('aria-haspopup', 'dialog');
            mention.setAttribute('aria-label', `${mention.title} · 查看大图`);
          } else {
            delete mention.dataset.imagePreview;
            mention.removeAttribute('tabindex');
            mention.removeAttribute('aria-haspopup');
            if (mention.dataset.bindingSource === 'FORMAL') {
              mention.setAttribute('role', 'note');
              mention.setAttribute('aria-label', mention.title);
            } else {
              mention.removeAttribute('role');
              mention.removeAttribute('aria-label');
            }
          }
        };
        let image = mention.querySelector('img');
        setPreviewSource(thumbnail);
        if (!thumbnail) {
          image?.remove();
          return;
        }
        if (image?.getAttribute('src') === thumbnail) return;
        if (!image) {
          image = window.document.createElement('img');
          image.className = 'storyboard-prompt-reference-image';
          image.alt = `${mention.dataset.displayName}参考图`;
          image.width = 22;
          image.height = 22;
          image.draggable = false;
          image.loading = 'lazy';
          image.decoding = 'async';
          mention.prepend(image);
        }
        image.onerror = () => {
          image?.remove();
          setPreviewSource(undefined);
        };
        image.src = thumbnail;
      });
  }, [renderedKey, referenceThumbnails, referenceOriginals, projectId, identity]);

  const openImagePreview = (mention: HTMLElement) => {
    const src = mention.dataset.imagePreview;
    if (!src || composing.current) return;
    const selection = window.getSelection();
    const range = selection?.rangeCount ? selection.getRangeAt(0) : null;
    previewCaret.current = range && editorRef.current?.contains(range.commonAncestorContainer)
      ? range.cloneRange() : null;
    setImagePreview({ src, alt: mention.dataset.displayName || '', identity, open: true });
  };

  const readNodes = (root: Node | null) => {
    const nodes: StoryboardPromptNode[] = [];
    const appendText = (text: string) => {
      if (!text) return;
      const previous = nodes.at(-1);
      if (previous?.type === 'text') previous.text += text;
      else nodes.push({ type: 'text', text });
    };
    const walk = (node: Node) => {
      if (node.nodeType === Node.TEXT_NODE) {
        appendText(node.textContent || '');
        return;
      }
      if (!(node instanceof HTMLElement)) return;
      if (node.dataset.promptTool) {
        const tool = readPromptTool(node);
        if (tool) nodes.push(tool);
        else appendText(node.textContent || '');
        return;
      }
      if (
        node.dataset.mediaType &&
        node.dataset.sourceType &&
        node.dataset.sourceId
      ) {
        nodes.push({
          type: 'mention',
          mediaType: node.dataset.mediaType as 'IMAGE' | 'VIDEO' | 'AUDIO',
          sourceType: node.dataset.sourceType,
          sourceId: Number(node.dataset.sourceId),
          assetType: node.dataset.assetType as
            | 'CHARACTER'
            | 'SCENE'
            | 'PROP'
            | undefined,
          assetId: node.dataset.assetId
            ? Number(node.dataset.assetId)
            : undefined,
          variantId: node.dataset.variantId
            ? Number(node.dataset.variantId)
            : undefined,
          displayName: node.dataset.displayName || node.textContent || '',
          ...(node.dataset.bindingSource === 'FORMAL' ? { bindingSource: 'FORMAL' as const } : {}),
        });
        return;
      }
      Array.from(node.childNodes).forEach(walk);
      if (node.tagName === 'DIV') appendText('\n');
      if (node.tagName === 'BR') appendText('\n');
    };
    Array.from(root?.childNodes || []).forEach(walk);
    return nodes;
  };
  const readDocument = () => {
    const nodes = readNodes(editorRef.current);
    const nextDocument: StoryboardPromptDocument = {
      ...document,
      version: document?.version === 3 || nodes.some(node => node.type === 'duration' || node.type === 'dialogue' || node.type === 'voice') ? 3 : 2, nodes,
    };
    const plain = plainTextFromDocument(nextDocument);
    initializedKey.current = JSON.stringify(nextDocument.nodes);
    setCharCount(promptText(nextDocument).length);
    onChange(plain, nextDocument);
    return nextDocument;
  };

  const appendReference = (reference: PromptReferenceOption) => {
    const editor = editorRef.current;
    if (!editor || readOnly) return;
    if (composing.current) {
      pendingReferences.current.push(reference);
      return;
    }
    editor.append(' ', createPromptMention(reference));
    const next = readDocument();
    onCommit(plainTextFromDocument(next), next);
  };
  const getSelection = () => {
    const editor = editorRef.current;
    const selection = window.getSelection();
    if (!editor || !selection?.rangeCount || selection.isCollapsed) return;
    const range = selection.getRangeAt(0);
    if (!editor.contains(range.commonAncestorContainer)) return;
    const length = promptLength(readNodes(editor));
    // Measure the suffix so a partial block keeps its trailing newline exactly once.
    const offset = (container: Node, index: number, after: boolean) => {
      const suffix = window.document.createRange();
      suffix.selectNodeContents(editor);
      const tag = (container instanceof Element ? container : container.parentElement)?.closest('.storyboard-prompt-reference');
      if (tag && editor.contains(tag)) {
        if (after) suffix.setStartAfter(tag);
        else suffix.setStartBefore(tag);
      } else suffix.setStart(container, index);
      return length - promptLength(readNodes(suffix.cloneContents()));
    };
    const start = offset(range.startContainer, range.startOffset, false);
    const end = offset(range.endContainer, range.endOffset, true);
    return start < end ? { start, end } : undefined;
  };
  useImperativeHandle(ref, () => ({ openReferences, appendReference, getSelection }));

  const detectMentionTrigger = () => {
    const selection = window.getSelection();
    const editor = editorRef.current;
    if (!editor || !selection?.isCollapsed || !selection.rangeCount) {
      setReferenceSession();
      return;
    }
    const caret = selection.getRangeAt(0);
    const text = caret.startContainer;
    const offset = caret.startOffset;
    if (
      text.nodeType !== Node.TEXT_NODE ||
      !editor.contains(text) ||
      text.parentElement?.closest('[contenteditable="false"]') ||
      !['@', '＠'].includes(text.textContent?.[offset - 1] || '')
    ) {
      setReferenceSession();
      return;
    }
    const range = caret.cloneRange();
    range.setStart(text, offset - 1);
    setReferenceTab('materials');
    openSession(editor, range, 'at');
  };
  const finishSession = (intent: 'cancel' | 'dismiss' | HTMLElement) => {
    const editor = editorRef.current;
    if (!session || activeSession.current !== session) return;
    setReferenceSession();
    if (!editor || readOnly || composing.current) return;
    if (intent === 'dismiss' || !editor.contains(session.range.commonAncestorContainer)
      || (session.tool?.element && !editor.contains(session.tool.element))
      || (session.trigger === 'at' && !['@', '＠'].includes(session.range.toString()))) {
      if (window.document.activeElement !== editor) onBlur();
      return;
    }
    const range = session.range.cloneRange();
    editor.focus({ preventScroll: true });
    if (intent === 'cancel') {
      range.collapse(false);
      selectRange(rangeAfterAtomic(editor, range));
    } else {
      if (session.tool?.element) range.selectNode(session.tool.element);
      selectRange(range);
      const selector = intent.dataset.promptTool ? '[data-prompt-tool]' : '[data-source-id]';
      const existing = new Set(editor.querySelectorAll(selector));
      // A native edit keeps the tag in the browser's undo history.
      inserting.current = true;
      try {
        if (window.document.execCommand?.('insertHTML', false, intent.outerHTML)) {
          const inserted = Array.from(editor.querySelectorAll(selector)).find(element => !existing.has(element));
          if (inserted) {
            range.setStartAfter(inserted);
            range.collapse(true);
            selectRange(range);
          }
        } else {
          range.deleteContents();
          range.insertNode(intent);
          range.setStartAfter(intent);
          range.collapse(true);
          selectRange(range);
        }
      } finally {
        inserting.current = false;
      }
      const next = readDocument();
      onCommit(plainTextFromDocument(next), next);
    }
    rememberCaret();
    restoreViewport(session.viewport);
    const caret = savedCaret.current?.getBoundingClientRect();
    const rect = editor.getBoundingClientRect();
    if (caret?.height && caret.bottom > rect.bottom) editor.scrollTop += caret.bottom - rect.bottom;
    else if (caret?.height && caret.top < rect.top) editor.scrollTop -= rect.top - caret.top;
  };

  return (
    <>
      <div style={{ position: 'relative', display: 'flex', flexDirection: 'column', flex: 1, minHeight: 0, overflow: 'hidden' }}>
      {/* biome-ignore lint/a11y/useSemanticElements: Rich-text material mentions require a contenteditable container. */}
      <div
        ref={editorRef}
        role="textbox"
        tabIndex={0}
        aria-label={label}
        aria-multiline="true"
        data-storyboard-scroll-region
        contentEditable={!readOnly}
        aria-readonly={readOnly || undefined}
        suppressContentEditableWarning
        onInput={(event) => {
          if (inserting.current) return;
          const input = event.nativeEvent as InputEvent;
          if (composing.current || input.isComposing) return;
          readDocument();
          rememberCaret();
          if (input.inputType === 'historyRedo' || input.inputType === 'historyUndo') setReferenceSession();
          else detectMentionTrigger();
        }}
        onPaste={(event) => {
          if (readOnly || composing.current || promptAssetReferences == null) return;
          const text = event.clipboardData.getData('text/plain').replace(/\r\n?/g, '\n');
          const html = event.clipboardData.getData('text/html');
          if (!text || /data-(?:source-id|prompt-tool)=/.test(html)) return;
          const editor = editorRef.current;
          if (!editor) return;
          const selection = window.getSelection();
          const range = selection?.rangeCount ? selection.getRangeAt(0).cloneRange() : window.document.createRange();
          if (!editor.contains(range.commonAncestorContainer)) {
            range.selectNodeContents(editor);
            range.collapse(false);
          }
          const reservedDurations = new Set<string>();
          for (const element of editor.querySelectorAll<HTMLElement>('[data-prompt-tool]')) {
            const tool = readPromptTool(element);
            if (tool?.type === 'duration' && (!range.intersectsNode(element) || range.collapsed)) reservedDurations.add(tool.shotId);
          }
          const before = range.cloneRange();
          before.collapse(true);
          before.setStart(editor, 0);
          const after = range.cloneRange();
          after.collapse(false);
          after.setEnd(editor, editor.childNodes.length);
          const { nodes, unresolved } = parsePastedPrompt(text, { bindings: promptAssetReferences,
            characters, shots: promptShots, prior: readNodes(editor), before: readNodes(before.cloneContents()),
            replaceAll: before.collapsed && after.collapsed, reservedDurations });
          if (!text.includes('\n') && !nodes.some(node => node.type !== 'text') && !unresolved.length) return;
          event.preventDefault();
          const fragment = window.document.createDocumentFragment();
          for (const node of nodes) {
            fragment.append(node.type === 'mention' ? createPromptMention(node)
              : node.type === 'text' ? window.document.createTextNode(node.text) : createPromptTool(node, voiceLabels));
          }
          const content = window.document.createElement('div');
          content.append(fragment);
          selectRange(range);
          inserting.current = true;
          try {
            if (!window.document.execCommand?.('insertHTML', false, content.innerHTML)) {
              const last = content.lastChild;
              range.deleteContents();
              const fallback = window.document.createDocumentFragment();
              fallback.append(...Array.from(content.childNodes));
              range.insertNode(fallback);
              if (last) {
                range.setStartAfter(last);
                range.collapse(true);
                selectRange(range);
              }
            }
          } finally {
            inserting.current = false;
          }
          setReferenceSession();
          rememberCaret();
          const nextDocument = readDocument();
          onCommit(plainTextFromDocument(nextDocument), nextDocument);
          if (unresolved.length) onUnresolvedPasteAssets?.(unresolved);
        }}
        onCompositionStart={() => {
          composing.current = true;
          setReferenceSession();
        }}
        onCompositionEnd={() => {
          composing.current = false;
          const pending = pendingReferences.current.splice(0);
          if (pending.length) pending.forEach(appendReference);
          else readDocument();
          detectMentionTrigger();
        }}
        onKeyUp={rememberCaret}
        onMouseUp={rememberCaret}
        onMouseDown={(event) => {
          if (event.button === 0 && imageMentionAt(event.target)) event.preventDefault();
        }}
        onKeyDown={(event) => {
          const mention = imageMentionAt(event.target);
          if (mention && (event.key === 'Enter' || event.key === ' ')) {
            event.preventDefault();
            openImagePreview(mention);
            return;
          }
          if ((event.key === 'Enter' || event.key === ' ') && event.target instanceof HTMLElement && event.target.dataset.promptTool) {
            event.preventDefault();
            event.target.click();
          }
          if (
            session && !toolEdit && !composing.current && !event.nativeEvent.isComposing &&
            [
              'Escape',
              'ArrowLeft',
              'ArrowRight',
              'ArrowUp',
              'ArrowDown',
            ].includes(event.key)
          ) {
            finishSession(event.key === 'Escape' ? 'cancel' : 'dismiss');
          }
        }}
        onClick={event => {
          const mention = imageMentionAt(event.target);
          if (mention) {
            openImagePreview(mention);
            return;
          }
          if (readOnly || composing.current) return;
          const editor = editorRef.current;
          const element = event.target instanceof Element ? event.target.closest<HTMLElement>('[data-prompt-tool]') : null;
          if (element && editor?.contains(element)) {
            const node = readPromptTool(element);
            if (node) {
              const range = savedCaret.current?.cloneRange() || window.document.createRange();
              if (!editor.contains(range.commonAncestorContainer)) range.setStartAfter(element);
              range.collapse(false);
              onFocus();
              openSession(editor, rangeAfterAtomic(editor, range), 'tag', { type: node.type, element, initial: node, shotId: node.type === 'voice' ? String(node.speakerId) : node.shotId });
              return;
            }
          }
          finishSession('dismiss');
        }}
        onWheel={() => { if (session && !toolEdit) finishSession('dismiss'); }}
        onFocus={onFocus}
        onBlur={(event) => {
          if (imagePreview?.open || event.currentTarget.contains(event.relatedTarget)) return;
          if (!activeSession.current) onBlur();
        }}
        className="storyboard-prompt-editor"
        style={{
          whiteSpace: 'pre-wrap',
          outline: 'none',
          fontSize: 14,
          fontWeight: 400,
          lineHeight: 1.7,
        }}
      />
      {imagePreview?.identity === identity && (
        <Image.PreviewGroup
          items={[{ src: imagePreview.src, alt: imagePreview.alt }]}
          preview={{
            open: imagePreview.open,
            mask: { enabled: true, closable: true },
            onOpenChange: (open) => {
              if (!open) setImagePreview(previous => previous && { ...previous, open: false });
            },
            afterOpenChange: (open) => {
              if (open) return;
              setImagePreview(previous => previous?.open ? previous : undefined);
              const range = previewCaret.current;
              previewCaret.current = null;
              if (range && window.document.activeElement === editorRef.current &&
                  editorRef.current?.contains(range.commonAncestorContainer)) selectRange(range);
            },
          }}
        />
      )}
      <span
        style={{
          position: 'absolute',
          right: 8,
          bottom: 6,
          fontSize: 12,
          lineHeight: 1,
          color: '#999',
          pointerEvents: 'none',
          userSelect: 'none',
        }}
      >
        {charCount} / {VIDEO_PROMPT_MAX_LENGTH} 字
        {charCount > VIDEO_PROMPT_MAX_LENGTH && `（超出 ${charCount - VIDEO_PROMPT_MAX_LENGTH} 字）`}
      </span>
      </div>
      {!readOnly && session && !toolEdit ? (
        <Popover
          open
          arrow={false}
          classNames={{ root: 'storyboard-reference-popover' }}
          align={{ overflow: { adjustX: true, adjustY: true } }}
          trigger="click"
          placement="bottomLeft"
          onOpenChange={(open) => {
            if (!open) finishSession('dismiss');
          }}
          content={
            <div
              className={`storyboard-reference-menu storyboard-reference-menu--${referenceTab}`}
              role="dialog"
              aria-label={`${label}引用素材`}
              onKeyDown={(event) => {
                if (event.key === 'Escape' && event.currentTarget.contains(event.target as Node)) {
                  event.stopPropagation();
                  finishSession('cancel');
                }
              }}
            >
              <Tabs className="storyboard-reference-tabs" activeKey={referenceTab} onChange={setReferenceTab} animated={false} items={[
                { key: 'materials', label: '素材', children: renderReferencePicker(reference => finishSession(createPromptMention(reference)), character => openTool({
                  type: 'voice', shotId: String(character.id), initial: {
                    type: 'voice', speakerId: character.id, speakerName: character.name, voiceMode: 'INHERIT',
                  },
                })) },
                { key: 'tools', label: '工具', children: <div className="storyboard-tool-menu">
                <button type="button" onClick={() => openTool({ type: 'duration', shotId: crypto.randomUUID() })}><ClockIcon aria-hidden />添加镜头时长</button>
                <button type="button" onClick={() => {
                  const range = session.range;
                  let shotId: string | undefined;
                  for (const element of editorRef.current?.querySelectorAll<HTMLElement>('[data-prompt-tool]') || []) {
                    if (range && range.comparePoint(element, 0) < 0) {
                      const node = readPromptTool(element);
                      if (node?.type === 'duration') shotId = node.shotId;
                    }
                  }
                  openTool({ type: 'dialogue', shotId: shotId || crypto.randomUUID() });
                }}><FontSizeOutlined aria-hidden />添加台词</button>
                {onContinue && <button type="button" onClick={() => { finishSession('dismiss'); onContinue(); }}><VideoCameraAddOutlined aria-hidden />承接上一镜</button>}
              </div> },
              ]} />
            </div>
          }
        >
          <span
            aria-hidden="true"
            style={{
              position: 'fixed',
              left: session.left,
              top: session.top,
              width: 1,
              height: 1,
              pointerEvents: 'none',
            }}
          />
        </Popover>
      ) : null}
      {!readOnly && session && toolEdit ? <Popover open arrow={false} placement="bottomLeft" trigger="click"
        onOpenChange={open => { if (!open) finishSession('dismiss'); }}
        align={{ overflow: { adjustX: true, adjustY: true } }}
        classNames={{ root: 'storyboard-reference-popover' }}
        content={<div className={`storyboard-tool-panel storyboard-tool-panel--${toolEdit.type}`} role="dialog" aria-label={toolEdit.type === 'duration' ? '编辑镜头时长' : toolEdit.type === 'voice' ? '编辑角色音色' : '编辑台词'}>
        <PromptToolForm key={`${toolEdit.shotId}:${toolEdit.type}`} type={toolEdit.type} shotId={toolEdit.shotId}
          initial={toolEdit.initial} characters={characters} projectId={projectId} storyboardId={storyboardId} assetReferences={assetReferences}
          voiceNodes={Array.from(editorRef.current?.querySelectorAll<HTMLElement>('[data-prompt-tool]') || [])
            .filter(element => element !== toolEdit.element).flatMap(element => {
              const node = readPromptTool(element);
              return node ? [node] : [];
            })}
          onSave={node => finishSession(createPromptTool(node, voiceLabels))} onCancel={() => finishSession('cancel')} />
      </div>}>
        <span aria-hidden="true" style={{ position: 'fixed', left: Math.max(8, Math.min(session.left, window.innerWidth - 8)),
          top: Math.max(8, Math.min(session.top, window.innerHeight - 8)), width: 1, height: 1, pointerEvents: 'none' }} />
      </Popover> : null}
    </>
  );
};

export default MaterialPromptEditor;

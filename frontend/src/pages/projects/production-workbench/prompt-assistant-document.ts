import type { StoryboardAssetReference, StoryboardPromptDocument, StoryboardPromptNode } from './service';

export type PromptRange = { start: number; end: number };
type Mention = Extract<StoryboardPromptNode, { type: 'mention' }>;
const width = (node: StoryboardPromptNode) => node.type === 'text' ? node.text.length : 1;
export const promptLength = (nodes: StoryboardPromptNode[]) => nodes.reduce((sum, node) => sum + width(node), 0);

export function changedDuration(before: StoryboardPromptDocument, after: StoryboardPromptDocument) {
  const total = (doc: StoryboardPromptDocument) => doc.nodes.reduce(
    (sum, node) => sum + (node.type === 'duration' ? node.seconds : 0), 0);
  const durationSeconds = Math.round(total(after));
  return durationSeconds > 0 && durationSeconds !== Math.round(total(before)) ? { durationSeconds } : {};
}

const dialogueBody = (text: string) => text.replace(/^[^：:（(\n]{1,60}(?:（[^）\n]*）|\([^)\n]*\))?[：:]\s*/, '');

export function slicePrompt(document: StoryboardPromptDocument, { start, end }: PromptRange): StoryboardPromptDocument {
  const nodes: StoryboardPromptNode[] = [];
  let offset = 0;
  for (const node of document.nodes) {
    if (offset >= end) break;
    if (offset + width(node) > start) nodes.push(node.type === 'text'
      ? { type: 'text', text: node.text.slice(Math.max(start - offset, 0), end - offset) } : node);
    offset += width(node);
  }
  return { ...document, nodes };
}

export function replacePromptRange(document: StoryboardPromptDocument, { start, end }: PromptRange, replacement: StoryboardPromptNode[]) {
  const nodes: StoryboardPromptNode[] = [];
  for (const node of [...slicePrompt(document, { start: 0, end: start }).nodes, ...replacement,
    ...slicePrompt(document, { start: end, end: Infinity }).nodes]) {
    const previous = nodes.at(-1);
    if (previous?.type === 'text' && node.type === 'text') nodes[nodes.length - 1] = { type: 'text', text: previous.text + node.text };
    else nodes.push(node);
  }
  return { ...document, nodes };
}

export function rebindPrompt(history: StoryboardPromptDocument, current: StoryboardPromptDocument, bindings: StoryboardAssetReference[] = []) {
  const mentions = current.nodes.filter(node => node.type === 'mention');
  const nodes = history.nodes.map((node): StoryboardPromptNode => {
    if (node.type === 'mention') {
      const formal = bindings.filter(b => node.assetId && b.assetId === node.assetId && b.assetType === node.assetType);
      const matches: Mention[] = formal.length ? formal.flatMap(b => b.resolutionStatus === 'RESOLVED' && b.variantId
        ? [{ ...node, sourceType: 'ASSET_VISUAL_VARIANT', sourceId: b.variantId, variantId: b.variantId, bindingSource: 'FORMAL',
          displayName: [b.assetName, b.variantName].filter(Boolean).join(' / ') || node.displayName }] : []) :
        mentions.filter(m => m.mediaType === node.mediaType && (node.assetId && node.assetType
          ? m.assetId === node.assetId && m.assetType === node.assetType
          : m.sourceType === node.sourceType && m.sourceId === node.sourceId));
      if (new Set(matches.map(m => `${m.sourceType}:${m.sourceId}`)).size !== 1)
        throw new Error(`无法唯一匹配素材「${node.displayName}」，请核对当前分镜绑定。`);
      return matches[0];
    }
    if (node.type !== 'voice' && node.type !== 'dialogue') return node;
    const matches = current.nodes.filter(other => {
      if (other.type === 'voice' && node.type === 'voice') return other.speakerId === node.speakerId;
      if (other.type !== 'dialogue' || node.type !== 'dialogue') return false;
      return other.shotId === node.shotId && other.kind === node.kind &&
        (node.sourceSegmentId ? other.sourceSegmentId === node.sourceSegmentId :
          other.speakerId === node.speakerId && other.speakerName === node.speakerName &&
          (other.text === node.text || Boolean(node.speakerId) && dialogueBody(other.text) === dialogueBody(node.text)));
    });
    const match = matches[0];
    if (matches.length !== 1 || (match.type !== 'dialogue' && match.type !== 'voice'))
      throw new Error(`无法唯一匹配「${node.speakerName || (node.type === 'dialogue' && node.text)}」的音色，请核对当前分镜。`);
    return { ...node, speakerId: match.speakerId, speakerName: match.speakerName,
      voice: match.voice, voiceMode: match.voiceMode } as StoryboardPromptNode;
  });
  return { ...history, nodes };
}

export function encodePrompt(document: StoryboardPromptDocument): string {
  let reference = 0;
  return document.nodes.map(node => node.type === 'text' ? node.text : `[[REF:${reference++}]]`).join('');
}

export function decodePrompt(text: string, original: StoryboardPromptDocument): StoryboardPromptDocument {
  const references = original.nodes.filter(node => node.type !== 'text');
  if (original.freeform) {
    const source = encodePrompt(original);
    const header = source.split('\n\n')[0];
    const shots = (value: string) => value.match(/镜头\s*\d+（\[\[REF:\d+\]\]）?/g) ?? [];
    if (!text.startsWith(header) || JSON.stringify(shots(source)) !== JSON.stringify(shots(text)))
      throw new Error('素材区或镜号已变化，请重新优化。');
  }
  const seen = new Set<number>();
  const nodes: StoryboardPromptNode[] = [];
  let offset = 0;
  for (const match of text.matchAll(/\[\[REF:(\d+)\]\]/g)) {
    const id = Number(match[1]);
    if (original.freeform && id !== seen.size) throw new Error('引用顺序已变化，请重新优化。');
    if (!references[id] || seen.has(id)) throw new Error('素材引用已变化，请重新优化。');
    if (match.index > offset) nodes.push({ type: 'text', text: text.slice(offset, match.index) });
    nodes.push(references[id]);
    seen.add(id);
    offset = match.index + match[0].length;
  }
  if (seen.size !== references.length) throw new Error('素材引用缺失，请重新优化。');
  if (offset < text.length) nodes.push({ type: 'text', text: text.slice(offset) });
  return { ...original, nodes };
}

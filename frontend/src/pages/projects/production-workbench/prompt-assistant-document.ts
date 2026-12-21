import type { StoryboardPromptDocument, StoryboardPromptNode } from './service';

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

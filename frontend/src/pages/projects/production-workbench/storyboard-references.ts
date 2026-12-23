import type { CharacterAsset, StoryboardAssetReference, StoryboardInternalShot, StoryboardPromptDocument, StoryboardPromptNode, StoryboardShot } from './service';
import { splitNames } from './storyboard-model';

type Mention = Extract<StoryboardPromptNode, { type: 'mention' }>;
export type NamedImageReference = Mention & { assetName: string };

const assetTypes = { 角色: 'CHARACTER', 场景: 'SCENE', 道具: 'PROP' } as const;
const assetLabels = { CHARACTER: '角色', SCENE: '场景', PROP: '道具' } as const;
type AssetKind = StoryboardAssetReference['assetType'];
const assetMarker = /\[\[(角色|场景|道具)[:：]([^\]\r\n]+)\]\]/g;

const pastedAsset = (label: string, type: AssetKind, bindings: StoryboardAssetReference[], requireImage = false): Mention | undefined => {
  const [name, shape, ...extra] = label.trim().split(/[\/／]/).map(part => part.trim());
  if (!name || extra.length) return;
  const candidates = bindings.filter(binding => binding.assetType === type
    && (binding.assetName?.trim() === name || binding.sourceName?.trim() === name)
    && (!shape || binding.variantName?.trim() === shape));
  const identities = new Set(candidates.map(binding => `${binding.assetId}:${binding.variantId}`));
  const binding = candidates.find(candidate => candidate.resolutionStatus === 'RESOLVED'
    && (!requireImage || candidate.imageUrl || candidate.imageThumbnailUrl));
  if (identities.size !== 1 || !binding?.assetId || !binding.variantId) return;
  return { type: 'mention', mediaType: 'IMAGE', sourceType: 'ASSET_VISUAL_VARIANT',
    sourceId: binding.variantId, assetType: type, assetId: binding.assetId, variantId: binding.variantId,
    displayName: `${binding.assetName || name} / ${binding.variantName || '默认形态'}`, bindingSource: 'FORMAL' };
};

export const parsePromptAssetMarkers = (text: string, bindings: StoryboardAssetReference[]): StoryboardPromptNode[] => {
  const nodes: StoryboardPromptNode[] = [];
  let cursor = 0;
  for (const match of text.matchAll(assetMarker)) {
    const index = match.index ?? 0;
    const assetType = assetTypes[match[1] as keyof typeof assetTypes];
    const mention = pastedAsset(match[2], assetType, bindings);
    if (!mention) continue;
    if (index > cursor) nodes.push({ type: 'text', text: text.slice(cursor, index) });
    nodes.push(mention);
    cursor = index + match[0].length;
  }
  if (cursor < text.length) nodes.push({ type: 'text', text: text.slice(cursor) });
  return nodes.length ? nodes : [{ type: 'text', text }];
};

type Dialogue = Extract<StoryboardPromptNode, { type: 'dialogue' }>;
type PasteOptions = {
  bindings: StoryboardAssetReference[];
  characters: Pick<CharacterAsset, 'id' | 'name' | 'aliases'>[];
  shots?: Pick<StoryboardInternalShot, 'shotId' | 'shotNo'>[];
  prior?: StoryboardPromptNode[];
  before?: StoryboardPromptNode[];
  replaceAll?: boolean;
  reservedDurations: Set<string>;
};
const shotHeading = /^([ \t]*(?:#{1,6}[ \t]+)?镜头[ \t]*(\d+))(?=[ \t（(：:]|$)/;
const secondsValue = '(\\d+(?:\\.\\d+)?)[ \\t]*(?:[sS]|秒)';
const durationAfterHeading = new RegExp(`^([ \\t]*(?:[：:][ \\t]*)?)(?:[（(][ \\t]*${secondsValue}[ \\t]*[）)]|(?<=[ \\t：:])${secondsValue})(?=$|[ \\t：:。\\[【])`);
const durationLine = new RegExp(`^([ \\t]*(?:(?:镜头时长|执行时长)[：:]|【(?:镜头时长|执行时长)】)[ \\t]*)${secondsValue}(?=$|[ \\t：:。\\[])`);
const splitDuration = new RegExp(`^([ \\t]*)${secondsValue}(?=$|[ \\t：:。\\[])`);
const soundType = '(对白|对话|台词|旁白(?:[ \\t]*VO)?|内心(?:[ \\t]*OS)?|VO|OS)';
const soundPrefix = new RegExp(`^[ \\t]*(?:\\[声音\\][ \\t]*)?(?:\\[${soundType}\\]|【${soundType}】)[ \\t]*`, 'i');
const escapePattern = (value: string) => value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

export function parsePastedPrompt(text: string, options: PasteOptions) {
  const { bindings, characters, shots = [], prior = [], before = [] } = options;
  const timed = new Set(options.reservedDurations);
  const nodes: StoryboardPromptNode[] = [];
  const unresolved = new Set<string>();
  const knownShots = new Map(shots.map((shot, index) => [shot.shotNo, shot.shotId || `legacy:${index}`]));
  let priorHeading: number | undefined;
  for (const node of prior) {
    if (node.type === 'text') {
      const line = node.text.trimEnd().split('\n').at(-1) ?? '';
      const heading = shotHeading.exec(line);
      priorHeading = heading ? Number(heading[2]) : undefined;
    } else if ((node.type === 'duration' || node.type === 'dialogue') && priorHeading !== undefined && !knownShots.has(priorHeading)) {
      knownShots.set(priorHeading, node.shotId);
    }
  }
  const priorIds = new Set(prior.flatMap(node => node.type === 'duration' || node.type === 'dialogue' ? [node.shotId] : []));
  let shotId = options.replaceAll && priorIds.size === 1 ? [...priorIds][0] : undefined;
  for (const node of before) {
    if (node.type === 'duration' || node.type === 'dialogue') shotId = node.shotId;
    else if (node.type === 'text') {
      for (const line of node.text.split('\n')) {
        const heading = shotHeading.exec(line);
        if (heading) {
          const number = Number(heading[2]);
          shotId = knownShots.get(number) ?? crypto.randomUUID();
          knownShots.set(number, shotId);
        } else if (/^\s*(?:#{1,6}\s+)?镜头\s*\d+(?:[sS]|秒)/.test(line)) shotId = undefined;
      }
    }
  }
  let nextLineDuration = false;
  let section: AssetKind | undefined;
  const pushText = (value: string) => {
    if (!value) return;
    const last = nodes.at(-1);
    if (last?.type === 'text') last.text += value;
    else nodes.push({ type: 'text', text: value });
  };
  const pushAsset = (original: string, name: string, type: AssetKind) => {
    const mention = pastedAsset(name, type, bindings, true);
    if (mention) nodes.push(mention);
    else {
      unresolved.add(name.trim());
      pushText(original);
    }
  };
  const names = new Map<string, Set<AssetKind>>();
  for (const binding of bindings) {
    for (const raw of [binding.assetName, binding.sourceName]) {
      const name = raw?.trim();
      if (!name || name.length < 2 || /[“”"<>\[\]【】\/／\r\n]/.test(name)) continue;
      const types = names.get(name) ?? new Set<AssetKind>();
      types.add(binding.assetType);
      names.set(name, types);
    }
  }
  const namePatterns = [...names.keys()].sort((a, b) => b.length - a.length).map(name =>
    `${/^[\w]/.test(name) ? '(?<![\\w])' : ''}${escapePattern(name)}${/[\w]$/.test(name) ? '(?![\\w])' : ''}`);
  const inline = new RegExp(`${assetMarker.source}|(“[^”]*”|"[^"]*"|<(?!\\[\\[)[^<>]*>|【[^】]*】|\\[[^\\]]*\\])${namePatterns.length ? `|(${namePatterns.join('|')})` : ''}`, 'g');
  const allCharacters = new Map(characters.map(character => [character.id, character] as const));
  const boundNames = new Map<number, Set<string>>();
  for (const binding of bindings) {
    if (binding.assetType !== 'CHARACTER' || !binding.assetId) continue;
    const names = boundNames.get(binding.assetId) ?? new Set<string>();
    for (const name of [binding.assetName, binding.sourceName]) if (name?.trim()) names.add(name.trim());
    boundNames.set(binding.assetId, names);
    const name = binding.assetName || binding.sourceName;
    if (name && !allCharacters.has(binding.assetId)) allCharacters.set(binding.assetId, { id: binding.assetId, name });
  }
  const speakers = (name: string) => {
    const matching = [...allCharacters.values()].filter(character => character.name.trim() === name
      || character.aliases?.some(alias => alias.trim() === name) || boundNames.get(character.id)?.has(name));
    const local = matching.filter(character => boundNames.has(character.id));
    return local.length ? local : matching;
  };
  const lines = text.split('\n');
  lines.forEach((original, index) => {
    if (index) pushText('\n');
    let line = original;
    const split = nextLineDuration;
    nextLineDuration = false;
    const heading = shotHeading.exec(line);
    if (heading) {
      section = undefined;
      const shotNo = Number(heading[2]);
      shotId = knownShots.get(shotNo) || crypto.randomUUID();
      knownShots.set(shotNo, shotId);
      pushText(heading[1]);
      line = line.slice(heading[0].length);
      nextLineDuration = /^[ \t：:]*$/.test(line);
    } else if (/^[ \t]*(?:#{1,6}[ \t]+)?镜头[ \t]*\d+(?:[sS]|秒)/.test(line)) {
      // Without a separator, the shot number and seconds cannot be distinguished.
      shotId = undefined;
    }
    const duration = heading ? durationAfterHeading.exec(line) : durationLine.exec(line) ?? (split ? splitDuration.exec(line) : null);
    if (duration) {
      const seconds = Number(duration[2] ?? duration[3]);
      shotId ??= crypto.randomUUID();
      if (Number.isFinite(seconds) && seconds > 0 && !timed.has(shotId)) {
        pushText(heading ? duration[1] || ' ' : duration[1]);
        nodes.push({ type: 'duration', shotId, seconds });
        timed.add(shotId);
        line = line.slice(duration[0].length);
      }
    }

    const prefix = soundPrefix.exec(line);
    const body = prefix ? line.slice(prefix[0].length) : line;
    const speech = /^[ \t]*([^：:（）()<>“”"\[\]【】。！？、，,]{1,32}?)(?:[（(]([^）)\r\n]*)[）)])?[ \t]*[：:][ \t]*(.*)$/.exec(body);
    const marker = speech && soundPrefix.exec(speech[3]);
    const utterance = (speech ? speech[3].slice(marker?.[0].length ?? 0) : body).trim();
    const quoted = /^(?:“([^”]+)”|"([^"]+)")([。！？.!?]?)$/.exec(utterance);
    const writtenName = speech?.[1].trim() ?? '';
    const typeText = `${prefix?.[1] ?? prefix?.[2] ?? ''} ${marker?.[1] ?? marker?.[2] ?? ''} ${speech?.[2] ?? ''} ${writtenName}`;
    const kind = /内心|\bOS\b/i.test(typeText) ? 'INNER_OS' : /旁白|画外音|\bVO\b/i.test(typeText) ? 'NARRATION' : 'DIALOGUE';
    const name = writtenName.replace(/说$/, '').trim();
    const matches = writtenName ? speakers(writtenName) : [];
    const candidates = matches.length || name === writtenName ? matches : speakers(name);
    const speaker = candidates.length === 1 ? candidates[0] : undefined;
    const speakerSyntax = speech && /^[\p{L}\p{N}·_-]{1,16}$/u.test(writtenName)
      && !/^(?:场景|道具|角色|人物|灯光|时间|动作|画面|标牌|门牌|字幕|标题|画风|运镜|站位|表演|情绪|分镜)/.test(writtenName);
    if (utterance && (prefix || marker || (quoted && (!speech || candidates.length || speakerSyntax)))) {
      shotId ??= crypto.randomUUID();
      const spoken = quoted ? quoted[1] ?? quoted[2] : utterance;
      if (spoken.trim()) {
        const previous = speaker ? prior.filter((node): node is Dialogue => node.type === 'dialogue'
          && node.shotId === shotId && node.speakerId === speaker.id && node.kind === kind && node.text === spoken) : [];
        const state = previous.length === 1 ? previous[0] : undefined;
        const hint = speech?.[2];
        // Preserve delivery directions without adding them to the spoken line.
        if (hint) pushText(`（${hint}）`);
        nodes.push({ type: 'dialogue', shotId, kind, text: spoken,
          ...(speaker ? { speakerId: speaker.id, speakerName: speaker.name, speakerResolution: 'RESOLVED' as const }
            : writtenName && !/^(?:旁白|画外音|内心(?:\s*OS)?|VO|OS)$/i.test(writtenName)
              ? { speakerName: name, speakerResolution: candidates.length ? 'AMBIGUOUS' as const : 'UNCONFIRMED' as const }
              : !writtenName && kind === 'DIALOGUE' ? { speakerResolution: 'UNCONFIRMED' as const } : {}),
          ...(state?.voiceMode ? { voiceMode: state.voiceMode, ...(state.voice ? { voice: state.voice } : {}) } : {}),
          ...(state?.sourceSegmentId ? { sourceSegmentId: state.sourceSegmentId } : {}),
        });
        if (quoted?.[3]) pushText(quoted[3]);
        return;
      }
    }

    const sectionHeading = /^[ \t]*【(角色|人物|场景|道具)】[ \t]*$/.exec(line);
    if (sectionHeading) section = assetTypes[(sectionHeading[1] === '人物' ? '角色' : sectionHeading[1]) as keyof typeof assetTypes];
    else if (/^[ \t]*(?:#{1,6}[ \t]+|【|分镜场景设定在|分镜具体动作描述)/.test(line)) section = undefined;
    const field = /^([ \t]*(分镜场景设定在|角色|场景|道具)[：:][ \t]*)(.*)$/.exec(line);
    if (field && field[3].trim() && !field[3].includes('[[')) {
      pushText(field[1]);
      const type = assetTypes[field[2] as keyof typeof assetTypes] ?? 'SCENE';
      for (const part of field[3].split(/([、,，])/)) {
        const trimmed = part.trim();
        if (!trimmed || /^[、,，]$/.test(trimmed) || /^(?:无|暂无|无角色|无道具|无场景)$/.test(trimmed)) pushText(part);
        else {
          pushText(part.slice(0, part.indexOf(trimmed)));
          pushAsset(trimmed, trimmed.replace(/^<([^<>]+)>$/, '$1'), type);
          pushText(part.slice(part.indexOf(trimmed) + trimmed.length));
        }
      }
      return;
    }
    const angle = section && /^([ \t]*)<(?!\[\[)([^<>]+)>/.exec(line);
    if (angle && section) {
      pushText(angle[1]);
      pushAsset(`<${angle[2]}>`, angle[2], section);
      line = line.slice(angle[0].length);
    }
    let cursor = 0;
    for (const match of line.matchAll(inline)) {
      pushText(line.slice(cursor, match.index));
      if (match[1]) {
        const type = assetTypes[match[1] as keyof typeof assetTypes];
        const mention = pastedAsset(match[2], type, bindings);
        if (mention) nodes.push(mention);
        else { unresolved.add(match[2].trim()); pushText(match[0]); }
      } else if (match[4]) {
        const types = names.get(match[4]);
        const type = types?.size === 1 ? [...types][0] : undefined;
        const mention = type && pastedAsset(match[4], type, bindings, true);
        if (mention) nodes.push(mention);
        else pushText(match[0]);
      } else pushText(match[0]);
      cursor = match.index + match[0].length;
    }
    pushText(line.slice(cursor));
  });
  return { nodes, unresolved: [...unresolved] };
}

export const promptNodeText = (node: StoryboardPromptNode): string => {
  if (node.type === 'text') return node.text;
  if (node.type === 'voice') return `[音色] ${node.speakerName}`;
  if (node.type === 'duration') return `${node.seconds}s`;
  if (node.type === 'dialogue') {
    const prefix = node.text.match(/^\s*([^\r\n:：]+?)\s*[:：]/)?.[1];
    const name = prefix?.replace(/(?:[ \t]*(?:（[^（）\r\n]*）|\([^()\r\n]*\)))+$/, '').trim();
    const speakerName = node.kind === 'INNER_OS' ? name?.replace(/\s*OS$/i, '')
      : node.kind === 'NARRATION' ? name?.replace(/\s*VO$/i, '') : name;
    const speaker = node.speakerName && ![prefix, name, speakerName].includes(node.speakerName) ? `${node.speakerName}：` : '';
    return `[${{ DIALOGUE: '对白', NARRATION: '旁白 VO', INNER_OS: '内心 OS' }[node.kind]}] ${speaker}${node.text}`;
  }
  return node.displayName;
};

const documentText = (document: StoryboardPromptDocument, node: StoryboardPromptNode) =>
  document.freeform && node.type === 'dialogue' && node.kind === 'DIALOGUE'
    ? promptNodeText(node).replace(/^\[对白\] /, '') : promptNodeText(node);

export const promptText = (document: StoryboardPromptDocument) => document.nodes.map(node => documentText(document, node)).join('');

export const VIDEO_PROMPT_MAX_LENGTH = 5000;

export const promptClipboardText = (document: StoryboardPromptDocument, bindings: StoryboardAssetReference[]) =>
  document.nodes.map(node => {
    if (node.type !== 'mention' || node.bindingSource !== 'FORMAL' || !node.assetType) return documentText(document, node);
    const binding = bindings.find(item => item.assetType === node.assetType && item.assetId === node.assetId
      && item.variantId === (node.variantId ?? node.sourceId));
    const name = binding?.assetName || binding?.sourceName;
    if (!name) return promptNodeText(node);
    const label = binding.variantName ? `${name} / ${binding.variantName}` : name;
    return `[[${assetLabels[node.assetType]}:${label}]]`;
  }).join('');

export const hasImageReference = (document: StoryboardPromptDocument) =>
  document.nodes.some((node) => node.type === 'mention' && node.mediaType === 'IMAGE');

export const hydratePromptDocument = (
  document: StoryboardPromptDocument | null | undefined,
  fallbackText: string,
  references: NamedImageReference[],
  formalBindings: Pick<StoryboardAssetReference, 'assetId' | 'assetType' | 'variantId' | 'resolutionStatus' | 'assetName' | 'variantName'>[] = [],
): StoryboardPromptDocument => {
  const nodes = (document?.version === 2 || document?.version === 3) && document.nodes?.length
    ? document.nodes
    : [{ type: 'text' as const, text: fallbackText }];
  const byName = new Map<string, NamedImageReference[]>();
  for (const reference of references) {
    byName.set(reference.assetName, [...(byName.get(reference.assetName) || []), reference]);
  }
  const hydrated = nodes.flatMap((node): StoryboardPromptNode[] => {
    if (node.type === 'mention' && node.bindingSource === 'FORMAL') {
      const matches = formalBindings.filter(reference => reference.assetId === node.assetId && reference.assetType === node.assetType);
      const variants = new Set(matches.map(reference => reference.variantId ?? null));
      const exact = matches.find(reference => reference.variantId === (node.variantId ?? node.sourceId));
      const binding = exact ?? (variants.size === 1 ? matches.find(reference => reference.resolutionStatus === 'RESOLVED') ?? matches[0] : undefined);
      if (!binding) return [{ type: 'text', text: node.displayName }];
      if (binding.resolutionStatus !== 'RESOLVED' || !binding.variantId || exact) return [node];
      return [{ ...node, sourceId: binding.variantId, variantId: binding.variantId,
        displayName: binding.assetName && binding.variantName ? `${binding.assetName} / ${binding.variantName}` : node.displayName }];
    }
    if (document?.version === 3) return [node];
    if (node.type !== 'text') {
      if (node.type === 'mention' && node.sourceType === 'ASSET_VISUAL_VARIANT' && node.assetId != null) {
        const matches = references.filter((reference) => reference.assetId === node.assetId && reference.assetType === node.assetType);
        if (matches.length === 1) return [{ ...node, sourceId: matches[0].sourceId, variantId: matches[0].variantId }];
      }
      return [node];
    }
    const result: StoryboardPromptNode[] = [];
    let cursor = 0;
    for (const match of node.text.matchAll(/<([^<>\n]+)>/g)) {
      const candidates = byName.get(match[1].trim()) || [];
      if (candidates.length !== 1) continue;
      if (match.index > cursor) result.push({ type: 'text', text: node.text.slice(cursor, match.index) });
      const { assetName: _assetName, ...mention } = candidates[0];
      result.push(mention);
      cursor = match.index + match[0].length;
    }
    if (cursor < node.text.length) result.push({ type: 'text', text: node.text.slice(cursor) });
    return result;
  });
  return { ...document, version: document?.version || 2, nodes: hydrated };
};

export const withFirstFrameReference = (
  document: StoryboardPromptDocument,
  storyboardId: number,
  displayName: string,
): StoryboardPromptDocument => {
  if (hasImageReference(document)) return document;
  const mention: Mention = {
    type: 'mention', mediaType: 'IMAGE', sourceType: 'STORYBOARD_FIRST_FRAME',
    sourceId: storyboardId, displayName,
  };
  const nodes = [...document.nodes];
  const index = nodes.findIndex((node) => node.type === 'text' && node.text.includes('### 素材引用'));
  if (index >= 0) {
    const text = (nodes[index] as Extract<StoryboardPromptNode, { type: 'text' }>).text;
    const markerEnd = text.indexOf('### 素材引用') + '### 素材引用'.length;
    nodes.splice(index, 1,
      { type: 'text', text: `${text.slice(0, markerEnd)}\n` }, mention,
      { type: 'text', text: text.slice(markerEnd) },
    );
  } else {
    nodes.unshift(mention, { type: 'text', text: '\n' });
  }
  return { ...document, nodes };
};

export const withPromptToolReferences = (
  document: StoryboardPromptDocument,
  storyboard: StoryboardShot,
): StoryboardPromptDocument => {
  const shots = storyboard.shotPlan?.shots || [];
  if (document.version === 3) return document;
  const knownSpeakers = new Set(splitNames(storyboard.characters));
  const definitions = /^【对话引用标签[：:][ \t]*([^】\r\n]+)】\r?\n唯一绑定([^，,\r\n]+)[，,]仅在镜头\s*(\d+)发声一次。\r?\n对白原文[：:][ \t]*[“"]([^”"\r\n]+)[”"][。！？!?]?/gm;
  const dialogues = new Map<string, { shot: number; speaker: string; text: string }>();
  const referenced = new Set<string>();
  for (const node of document.nodes) {
    if (node.type !== 'text') continue;
    for (const [, name, speaker, shot, text] of node.text.matchAll(definitions)) {
      dialogues.set(name, { shot: Number(shot) - 1, speaker, text });
    }
  }
  const pattern = /^(?:###\s*镜头\s*(?<shot>\d+)[^\r\n]*|【(?<duration>镜头时长|执行时长)】[^\S\r\n]*(?<seconds>\d+(?:\.\d+)?)秒|【对话标签引用】[^\S\r\n]*【(?<reference>[^】\r\n]+)】(?=[^\S\r\n]*\r?$)|(?:(?<speaker>[^（\r\n：:]{1,20}?)(?:（[^）\r\n]*）)?|（(?<asideSpeaker>[^，,）\r\n]+)(?:[，,][^）\r\n]*)?）)[：:][^\S\r\n]*[“"](?<line>[^”"\r\n]+)[”"][。！？!?]?)/gm;
  const timed = new Set<string>();
  let currentShot = -1;
  let converted = false;
  const nodes = document.nodes.flatMap((node): StoryboardPromptNode[] => {
    if (node.type !== 'text') return [node];
    const result: StoryboardPromptNode[] = [];
    let cursor = 0;
    let nodeConverted = false;
    for (const match of node.text.matchAll(pattern)) {
      const start = match.index ?? 0;
      const { shot, duration, seconds, reference, speaker, asideSpeaker, line } = match.groups!;
      if (shot) {
        currentShot = Number(shot) - 1;
        continue;
      }
      if (currentShot < 0) continue;
      const shotId = shots[currentShot]?.shotId || `legacy:${currentShot}`;
      if (duration) {
        if (timed.has(shotId) || !(Number(seconds) > 0) || !Number.isFinite(Number(seconds))) continue;
        timed.add(shotId);
        const headingEnd = start + duration.length + 2;
        if (headingEnd > cursor) result.push({ type: 'text', text: node.text.slice(cursor, headingEnd) });
        result.push({ type: 'duration', shotId, seconds: Number(seconds) });
        cursor = start + match[0].length;
        nodeConverted = true;
        converted = true;
        continue;
      }
      const definition = reference ? dialogues.get(reference) : undefined;
      if (reference && (definition?.shot !== currentShot || referenced.has(reference))) continue;
      const name = (definition?.speaker || asideSpeaker || speaker || '').trim();
      const text = (definition?.text || line || '').trim();
      if (!text || (!knownSpeakers.has(name) && !/(旁白|VO|内心\s*OS|画外音)/i.test(name))) continue;
      if (reference) referenced.add(reference);
      if (start > cursor) result.push({ type: 'text', text: node.text.slice(cursor, start) });
      const kind = /(旁白|VO|画外音)/i.test(name) ? 'NARRATION' : /(内心|OS)/i.test(name) ? 'INNER_OS' : 'DIALOGUE';
      result.push({
        type: 'dialogue',
        shotId,
        kind,
        text,
        ...(kind === 'DIALOGUE' ? { speakerName: name } : {}),
      });
      cursor = start + match[0].length;
      nodeConverted = true;
      converted = true;
    }
    if (!nodeConverted) return [node];
    if (cursor < node.text.length) result.push({ type: 'text', text: node.text.slice(cursor) });
    return result;
  });
  if (!converted) return document;
  return { version: 3, nodes: nodes.map(node => node.type === 'text' ? {
    ...node, text: node.text.replace(definitions, (block, name: string) => referenced.has(name)
      ? block.slice(0, block.lastIndexOf('\n')).trimEnd() : block),
  } : node) };
};
export const originalReferenceImageUrl = (url: string) =>
  url.replace(
    /^(\/api\/projects\/\d+\/ai-image-results\/\d+)\/(?:thumbnail|display|image|file)(?:\?.*)?$/,
    '$1/download',
  );

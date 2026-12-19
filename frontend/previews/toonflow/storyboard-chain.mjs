export function bindingKey(binding) {
  return `binding-${binding.assetType}-${binding.assetId}-${binding.variantId ?? 'default'}`;
}

// The card is shared, but every reference keeps its original per-shot identity.
export function inputIdFor(shotId, input) {
  const key = input.key ?? (input.binding ? bindingKey(input.binding) : `${input.sourceType}-${input.sourceId}`);
  return `input-${shotId}-${key}`;
}

function sharedId(input, usageId) {
  if (input.voiceInput) {
    const audio = input.voice?.voice ?? input.effectiveVoice?.audio;
    const key = audio?.resourceId
      ? `${audio.sourceProjectId ?? 0}-${audio.resourceType}-${audio.resourceId}`
      : input.voice?.voiceMode ?? (input.voiceFailed ? 'failed' : 'default');
    return `voice-${input.characterId}-${key}`;
  }
  return input.binding?.assetId || input.sourceId ? `shared-${input.key}` : usageId;
}

const groups = [
  ['CHARACTER', '角色'], ['SCENE', '场景'], ['PROP', '道具'],
  ['AUDIO', '音频 / 角色音色'], ['OTHER', '其他参考素材'],
];
const columns = 10;
const pitch = 360;

export function chainGraph(episode, composition, voices = new Map()) {
  const nodes = [], edges = [], bands = [];
  const assets = new Map(), aliases = new Map(), uses = new Map();
  const shots = [...episode.shots].sort((a, b) => a.number - b.number);
  const shotIds = new Set(shots.map(shot => shot.id));
  function edge(source, target, relation, usageId) {
    edges.push({ id: `chain:${usageId ?? source}:${target}`, source, target,
      data: { relation, usageId }, ...(usageId ? { targetHandle: 'references' } : {}),
      deletable: false, selectable: false, animated: false });
  }
  shots.forEach((shot, index) => {
    for (const input of storyboardInputs(shot)) {
      const usageId = inputIdFor(shot.id, input);
      if (uses.has(usageId)) continue;
      if (input.voiceInput && !input.voice && voices.has(usageId)) {
        input.effectiveVoice = voices.get(usageId);
        input.voiceFailed = !input.effectiveVoice;
      }
      const id = sharedId(input, usageId);
      aliases.set(usageId, id);
      const binding = input.bindingId || input.parentBindingId;
      if (binding) aliases.set(`input-${shot.id}-binding-${binding}${input.voiceInput ? '-voice' : ''}`, id);
      const use = { usageId, shotId: shot.id, number: shot.number ?? index + 1, input };
      uses.set(usageId, use);
      if (!assets.has(id)) {
        assets.set(id, { id, type: 'chain-asset', data: { input, uses: [] } });
      }
      const data = assets.get(id).data;
      if (data.input.status && !input.status) data.input = input;
      if (!data.uses.some(item => item.shotId === shot.id)) edge(id, `shot-${shot.id}`, 'reference', usageId);
      data.uses.push(use);
    }
  });

  let top = 0;
  function band(label, count, height, width = Math.min(columns, count) * pitch) {
    bands.push({ label, top: top - 60, width, height: height + 60 });
    top += height + 104;
  }
  for (const [kind, label] of groups) {
    const row = [...assets.values()].filter(({ data }) =>
      (['CHARACTER', 'SCENE', 'PROP', 'AUDIO'].includes(data.input.kind) ? data.input.kind : 'OTHER') === kind);
    if (!row.length) continue;
    row.forEach((node, i) => {
      node.data.numbers = [...new Set(node.data.uses.map(use => use.number))].join('、');
      nodes.push({ ...node, position: { x: (i % columns) * pitch + 20, y: top + Math.floor(i / columns) * 240 } });
    });
    band(`${label} · ${row.length}`, row.length, Math.ceil(row.length / columns) * 240 - 28);
  }
  for (let start = 0; start < shots.length; start += columns) {
    const row = shots.slice(start, start + columns);
    row.forEach((shot, i) => {
      const x = i * pitch;
      nodes.push(
        { id: `shot-${shot.id}`, type: 'shot', position: { x, y: top }, data: { shotId: shot.id } },
        { id: `video-${shot.id}`, type: 'chain-video', position: { x, y: top + 386 }, data: { shotId: shot.id } });
      edge(`shot-${shot.id}`, `video-${shot.id}`, 'generation');
    });
    band(`分镜 ${start + 1} – ${start + row.length}`, row.length, 700);
  }
  if (composition) {
    const target = `episode-video-${composition.version.id}`;
    const items = [...composition.items].sort((a, b) => a.storyboardOrder - b.storyboardOrder || a.id - b.id);
    const connected = new Set();
    const missing = [];
    for (const item of items) {
      if (shotIds.has(item.storyboardId)) {
        if (!connected.has(item.storyboardId)) {
          edge(`video-${item.storyboardId}`, target, 'composition');
          connected.add(item.storyboardId);
        }
        continue;
      }
      const id = `compose-item-${item.id}`;
      nodes.push({ id, type: 'chain-source', position: { x: missing.length % columns * pitch,
        y: top + Math.floor(missing.length / columns) * 180 }, data: { item } });
      missing.push(item);
      edge(id, target, 'composition');
    }
    if (missing.length) band('历史合成来源', missing.length, Math.ceil(missing.length / columns) * 180);
    const x = (Math.min(columns, Math.max(1, shots.length, missing.length)) - 1) * pitch / 2;
    nodes.push({ id: target, type: 'chain-episode', position: { x, y: top }, data: { items } });
  }
  return { nodes: nodes.map(node => ({ ...node, deletable: false })), edges, aliases, uses, bands };
}

// Keep the handle IDs of saved canvases. Vue Flow normalizes a drag from either end.
export function canvasHandles(node) {
  const { type, data } = node;
  const media = ['IMAGE', 'VIDEO', 'AUDIO'];
  const asset = data.reference?.kind ?? data.kind;
  const input = data.input?.kind;
  const ports = {
    note: [['VIDEO', 'IMAGE', 'STRING', 'FILE'], 'STRING'],
    asset: [asset, asset],
    'chain-asset': [null, media.includes(input) ? input : 'IMAGE'],
    'chain-video': ['SHOT', 'VIDEO'],
    'chain-source': [null, 'VIDEO'],
    'chain-episode': ['VIDEO', null],
    shot: [media, 'SHOT'],
    'generate-image': [['IMAGE', 'STRING'], 'IMAGE'],
    'generate-video': [[...media, 'STRING'], 'VIDEO'],
    'generate-audio': [['STRING', 'AUDIO'], 'AUDIO'],
  };
  const [target, source] = ports[type === 'draft' ? data.kind : type] ?? [];
  return [
    ...(target ? [{ id: type === 'shot' ? 'references' : 'in', type: 'target', dataType: target }] : []),
    ...(source ? [{ id: 'out', type: 'source', dataType: source }] : []),
  ];
}

export function storyboardInputs(shot) {
  const bindings = shot.bindings ?? [];
  const nodes = shot.document?.nodes ?? [];
  const speakers = new Map();
  if (shot.document?.version === 3) {
    for (const node of nodes) {
      if (node.type === 'dialogue' && node.speakerId && node.text?.trim()) speakers.set(node.speakerId, node.speakerName);
    }
  }
  const inputs = bindings.map((binding, index) => ({
    key: binding.assetId ? bindingKey(binding) : `binding-${binding.id ?? index}`, title: [binding.assetName || binding.sourceName, binding.variantName].filter(Boolean).join(' · ') || '未绑定素材',
    kind: binding.assetType, characterId: binding.assetType === 'CHARACTER' ? binding.assetId : undefined,
    variantId: binding.variantId, bindingId: binding.id, bound: Boolean(binding.id), speaking: speakers.has(binding.assetId),
    binding: { assetType: binding.assetType, assetId: binding.assetId, variantId: binding.variantId,
      referenceRole: binding.referenceRole, sourceName: binding.sourceName },
    image: binding.imageThumbnailUrl || binding.imageUrl, original: binding.imageUrl,
    status: binding.resolutionStatus === 'SCENE_INCLUDED' ? '随场景图使用' : binding.resolutionStatus !== 'RESOLVED' || !binding.imageUrl ? '参考图未就绪' : '',
  }));
  for (const [id, name] of speakers) {
    if (!inputs.some(input => input.characterId === id)) inputs.push({ key: `speaker-${id}`, kind: 'CHARACTER', title: name || '台词角色', characterId: id, speaking: true });
  }
  const seen = new Set();
  for (const node of nodes) {
    if (node.type !== 'mention' || node.bindingSource === 'FORMAL' || bindings.some(binding => node.sourceType === 'ASSET_VISUAL_VARIANT' && binding.variantId === node.sourceId)) continue;
    const key = `${node.sourceType}-${node.sourceId}`;
    if (seen.has(key)) continue;
    seen.add(key);
    inputs.push({ key, title: node.displayName || '参考素材', kind: node.mediaType, sourceType: node.sourceType, sourceId: node.sourceId,
      image: shot.thumbnails?.get(`${node.sourceType}:${node.sourceId}`)
        || (node.sourceType === 'STORYBOARD_FIRST_FRAME' && node.sourceId === shot.id ? shot.firstFrame : undefined) });
  }
  const result = [];
  for (const input of inputs) {
    if (!input.key.startsWith('speaker-')) result.push(input);
    if (input.characterId) {
      result.push({
        key: `${input.key}-voice`, parentBindingId: input.bindingId, kind: 'AUDIO', title: `${input.title} · 角色音色`, characterId: input.characterId,
        variantId: input.variantId, bound: input.bound, speaking: input.speaking,
        voice: voiceFor(nodes, input.characterId), voiceInput: true,
      });
    }
  }
  return result;
}

function voiceFor(nodes, characterId) {
  const choices = nodes.filter(n => (n.type === 'voice' || n.type === 'dialogue') && n.speakerId === characterId && ['EXPLICIT', 'NONE'].includes(n.voiceMode));
  const identities = new Set(choices.map(({ voiceMode, voice }) => JSON.stringify([voiceMode, voice?.sourceProjectId, voice?.resourceType, voice?.resourceId])));
  return identities.size > 1 ? { voiceMode: 'CONFLICT' } : choices[0];
}

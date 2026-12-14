export function chainGraph(episode, composition) {
  const nodes = [], edges = [];
  const videoRows = new Map();
  let rowTop = 0;
  const edge = (source, target) => edges.push({ id: `chain:${source}:${target}`, source, target, deletable: false, selectable: false, animated: false });
  episode.shots.forEach(shot => {
    const inputs = storyboardInputs(shot);
    const id = `shot-${shot.id}`;
    const inputHeight = inputs.length * 180;
    const shotTop = rowTop + Math.max(0, (inputHeight - 280) / 2);
    videoRows.set(shot.id, shotTop);
    inputs.forEach((input, inputIndex) => {
      const inputId = `input-${shot.id}-${input.key}`;
      nodes.push({ id: inputId, type: 'chain-asset', position: { x: 0, y: rowTop + inputIndex * 180 }, data: { shotId: shot.id, input } });
      edge(inputId, id);
    });
    nodes.push(
      { id, type: 'shot', position: { x: 430, y: shotTop }, data: { shotId: shot.id } },
      { id: `video-${shot.id}`, type: 'chain-video', position: { x: 820, y: shotTop }, data: { shotId: shot.id } });
    edge(id, `video-${shot.id}`);
    rowTop = Math.max(rowTop + inputHeight, shotTop + 380) + 36;
  });
  if (composition) {
    const target = `episode-video-${composition.version.id}`;
    const items = [...composition.items].sort((a, b) => a.storyboardOrder - b.storyboardOrder || a.id - b.id);
    const connected = new Set();
    const sourceRows = [];
    for (const item of items) {
      if (videoRows.has(item.storyboardId)) {
        if (!connected.has(item.storyboardId)) {
          edge(`video-${item.storyboardId}`, target);
          sourceRows.push(videoRows.get(item.storyboardId));
          connected.add(item.storyboardId);
        }
        continue;
      }
      const id = `compose-item-${item.id}`;
      nodes.push({ id, type: 'chain-source', position: { x: 820, y: rowTop }, data: { item } });
      sourceRows.push(rowTop);
      rowTop += 170;
      edge(id, target);
    }
    const y = sourceRows.length ? (Math.min(...sourceRows) + Math.max(...sourceRows)) / 2 : 0;
    nodes.push({ id: target, type: 'chain-episode', position: { x: 1210, y }, data: { items } });
  }
  return { nodes: nodes.map(node => ({ ...node, deletable: false, connectable: false })), edges };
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
    key: `binding-${binding.id ?? index}`, title: [binding.assetName || binding.sourceName, binding.variantName].filter(Boolean).join(' · ') || '未绑定素材',
    kind: binding.assetType, characterId: binding.assetType === 'CHARACTER' ? binding.assetId : undefined,
    variantId: binding.variantId, bound: Boolean(binding.id), speaking: speakers.has(binding.assetId),
    image: binding.imageThumbnailUrl || binding.imageUrl,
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
        key: `${input.key}-voice`, kind: 'AUDIO', title: `${input.title} · 角色音色`, characterId: input.characterId,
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

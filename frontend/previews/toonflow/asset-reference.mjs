const resources = {
  IMAGE: { AI_IMAGE_RESULT: 'ai-image-results', IMAGE_MATERIAL: 'image-materials' },
  VIDEO: { VIDEO_MATERIAL: 'video-materials', AI_VIDEO_RESULT: 'ai-video-results', SHOT_COMPOSE_RESULT: 'shot-compose-results', EPISODE_VIDEO_VERSION: 'episode-video-versions' },
  AUDIO: { PROJECT_AUDIO_ASSET: 'audio-assets', AI_VOICE_RESULT: 'ai-voice-results' },
};

export function validAssetReference(reference) {
  return Number.isSafeInteger(reference?.id) && reference.id > 0
    && Object.hasOwn(resources, reference.kind) && Object.hasOwn(resources[reference.kind], reference.resourceType);
}

export function assetUrls(projectId, reference) {
  if (!Number.isSafeInteger(projectId) || projectId <= 0 || !validAssetReference(reference)) return null;
  const base = `/api/projects/${projectId}/${resources[reference.kind][reference.resourceType]}/${reference.id}`;
  return {
    preview: `${base}/${reference.resourceType === 'IMAGE_MATERIAL' ? 'thumbnail' : reference.kind === 'IMAGE' ? 'display' : 'playback'}`,
    thumbnail: reference.kind === 'AUDIO' || reference.resourceType === 'VIDEO_MATERIAL' ? '' : `${base}/${reference.kind === 'IMAGE' ? 'thumbnail' : 'cover'}`,
  };
}

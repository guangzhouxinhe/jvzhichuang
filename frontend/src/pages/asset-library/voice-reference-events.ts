export const VOICE_REFERENCE_CHANGED = 'voice-reference-changed';
export type VoiceReferenceChange = { projectId: number; characterId: number; storyboardId?: number };

export function notifyVoiceReferenceChanged(detail: VoiceReferenceChange) {
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent<VoiceReferenceChange>(VOICE_REFERENCE_CHANGED, { detail }));
  }
}

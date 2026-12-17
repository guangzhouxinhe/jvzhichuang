import { lazy, Suspense, useEffect, useLayoutEffect, useRef, useState } from 'react';
import ReloadOutlined from '@ant-design/icons/ReloadOutlined';
import type { StoryboardPromptNode } from './service';
import { type PromptVoiceBinding, rememberVoiceDuration, usePromptVoices } from './usePromptVoiceLabels';
import { audioSeconds, shortAudioError } from '@/utils/reference-audio';
const CharacterVoiceModal = lazy(() => import('./CharacterVoiceModal'));

export type PromptToolNode = Extract<StoryboardPromptNode, { type: 'duration' | 'dialogue' | 'voice' }>;

const dialogueCharsPerSecond = 6;
const suggestedDialogueChars = 300;

export default function PromptToolForm({ type, shotId, initial, characters, projectId, storyboardId, assetReferences, voiceNodes = [], onSave, onCancel }: {
  type: PromptToolNode['type']; shotId: string; initial?: PromptToolNode;
  projectId?: number;
  storyboardId?: number;
  assetReferences?: PromptVoiceBinding[];
  voiceNodes?: StoryboardPromptNode[];
  characters: { id: number; name: string }[];
  onSave: (node: PromptToolNode) => void; onCancel: () => void;
}) {
  const [seconds, setSeconds] = useState(initial?.type === 'duration' ? String(initial.seconds) : '2');
  const [text, setText] = useState(initial?.type === 'dialogue' ? initial.text : '');
  const dialogueChars = Array.from(text.replace(/\s/g, '')).length;
  const [kind, setKind] = useState<'DIALOGUE' | 'NARRATION' | 'INNER_OS'>(initial?.type === 'dialogue' ? initial.kind : 'DIALOGUE');
  const initialVoice = initial?.type === 'dialogue' || initial?.type === 'voice' ? initial : undefined;
  const [speaker, setSpeaker] = useState(initialVoice?.speakerId ? String(initialVoice.speakerId) : '');
  const [voiceMode, setVoiceMode] = useState(initialVoice?.voiceMode);
  const [voice, setVoice] = useState(initialVoice?.voice);
  const [choosingVoice, setChoosingVoice] = useState(false);
  const formRef = useRef<HTMLFormElement>(null);
  useLayoutEffect(() => {
    formRef.current?.querySelector<HTMLElement>('textarea, input, select')?.focus({ preventScroll: true });
  }, []);
  const unavailableSpeaker = initialVoice?.speakerId
    && !characters.some(item => item.id === initialVoice.speakerId) ? initialVoice : undefined;
  const effective = usePromptVoices(projectId, storyboardId, type !== 'duration' && speaker ? [
    ...voiceNodes.filter(node => (node.type === 'voice' || node.type === 'dialogue') && node.speakerId === Number(speaker)),
    { type: 'voice', speakerId: Number(speaker), speakerName: '', voiceMode: voiceMode || 'INHERIT',
      ...(voiceMode === 'EXPLICIT' && voice ? { voice } : {}) },
  ] : [], assetReferences).get(Number(speaker));
  const valid = type === 'duration' ? Number.isFinite(Number(seconds)) && Number(seconds) > 0
    : (type === 'voice' ? Boolean(speaker) : Boolean(text.trim())) && (voiceMode !== 'EXPLICIT' || Boolean(voice && speaker));
  return <form ref={formRef} className="storyboard-tool-form" onKeyDown={event => {
    if (event.key === 'Escape' && !choosingVoice && !event.nativeEvent.isComposing) {
      event.stopPropagation();
      event.preventDefault();
      onCancel();
    }
  }} onSubmit={event => {
    event.preventDefault();
    if (!valid) return;
    const character = characters.find(item => String(item.id) === speaker)
      ?? (unavailableSpeaker && String(unavailableSpeaker.speakerId) === speaker
        ? { id: unavailableSpeaker.speakerId, name: unavailableSpeaker.speakerName } : undefined);
    if (type === 'voice') {
      if (!character?.id || !character.name) return;
      onSave({ type, speakerId: character.id, speakerName: character.name, voiceMode: voiceMode || 'INHERIT',
        ...(voiceMode === 'EXPLICIT' && voice ? { voice } : {}) });
      return;
    }
    onSave(type === 'duration' ? { type, shotId, seconds: Number(seconds) }
      : { type, shotId, kind, text,
        ...(initial?.type === 'dialogue' && initial.sourceSegmentId ? { sourceSegmentId: initial.sourceSegmentId } : {}),
        ...(initial?.type === 'dialogue' && initial.speakerResolution
          ? { speakerResolution: character ? 'RESOLVED' as const : initial.speakerResolution === 'RESOLVED' ? 'UNCONFIRMED' as const : initial.speakerResolution } : {}),
        ...(voiceMode ? { voiceMode, ...(voiceMode === 'EXPLICIT' && voice ? { voice } : {}) } : {}),
        ...(character ? { speakerId: character.id, speakerName: character.name } : {}) });
  }}>
    {type === 'duration' ? <label>镜头时长<span className="storyboard-duration-input"><input aria-label="镜头时长（秒）" type="number" step="any" min="0.01"
      value={seconds} onChange={event => setSeconds(event.target.value)} /><span aria-hidden="true">秒</span></span></label> : <>
      {type === 'dialogue' && <label>
        台词内容
        <textarea aria-label="台词内容" placeholder="请输入台词" rows={4} value={text} onChange={event => setText(event.target.value)} />
        <span className="storyboard-dialogue-count" title={`按每秒 ${dialogueCharsPerSecond} 字估算，含标点，不计空白`}>
          约 {(dialogueChars / dialogueCharsPerSecond).toFixed(1)} 秒 · {dialogueChars}/{suggestedDialogueChars} 字
          {dialogueChars > suggestedDialogueChars && <span>（超出建议字数）</span>}
        </span>
      </label>}
      <div className="storyboard-tool-fields">
      {type === 'dialogue' && <label>声音类型<select aria-label="声音类型" value={kind} onChange={event => setKind(event.target.value as typeof kind)}>
        <option value="DIALOGUE">对白</option><option value="NARRATION">旁白</option><option value="INNER_OS">内心独白</option>
      </select></label>}
      <label>说话角色<select aria-label="说话角色" value={speaker} onChange={event => {
        setSpeaker(event.target.value); setVoiceMode(undefined); setVoice(undefined); setChoosingVoice(false);
      }}>
        <option value="">未指定</option>
        {unavailableSpeaker && <option value={unavailableSpeaker.speakerId}>{unavailableSpeaker.speakerName}（不可用）</option>}
        {characters.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
      </select></label>
      </div>
      <label>音色模式<select aria-label="音色模式" disabled={!speaker} value={voiceMode || 'INHERIT'}
        onChange={event => { setVoiceMode(event.target.value as 'INHERIT' | 'NONE' | 'EXPLICIT'); }}>
        <option value="INHERIT">继承角色音色</option><option value="NONE">不使用参考音色</option><option value="EXPLICIT">指定音色</option>
      </select></label>
      {effective && !choosingVoice && <section className="storyboard-tool-voice-preview" aria-label="当前参考音色">
        <span role="status">{effective.label}</span>
        {effective.audio.map(audio => <div key={`${speaker}:${audio.sourceProjectId}:${audio.resourceType}:${audio.resourceId}`}>
          {audio.durationSeconds != null && <small>{shortAudioError(audio.durationSeconds) || audioSeconds(audio.durationSeconds)}</small>}
          <VoiceSample voice={audio} />
        </div>)}
      </section>}
      {projectId && <button type="button" disabled={!speaker} onClick={() => setChoosingVoice(true)}>
        {voiceMode === 'EXPLICIT' && voice ? voice.name || '更换音色' : '选择音色'}
      </button>}
      {choosingVoice && projectId && <Suspense fallback={<span role="status">正在加载音色</span>}>
        <CharacterVoiceModal selectionOnly projectId={projectId} characterId={Number(speaker)}
          characterName={characters.find(item => String(item.id) === speaker)?.name || unavailableSpeaker?.speakerName || ''}
          onClose={() => setChoosingVoice(false)} onSaved={audio => {
            rememberVoiceDuration(audio);
            setVoice({ sourceProjectId: audio.sourceProjectId, resourceType: audio.resourceType, resourceId: audio.resourceId, name: audio.name });
            setVoiceMode('EXPLICIT'); setChoosingVoice(false);
          }} />
      </Suspense>}
    </>}
    <div className="storyboard-tool-footer"><button type="button" onClick={onCancel}>取消</button><button className="storyboard-tool-confirm" type="submit" disabled={!valid}>确定</button></div>
  </form>;
}

export function VoiceSample({ voice }: { voice: NonNullable<Extract<StoryboardPromptNode, { type: 'voice' }>['voice']> }) {
  const player = useRef<HTMLAudioElement>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const name = voice.name || '已指定音色';
  const url = voice.resourceType === 'SYSTEM_AUDIO_ASSET' ? `/api/system-audio/${voice.resourceId}/playback`
    : `/api/projects/${voice.sourceProjectId}/${voice.resourceType === 'PROJECT_AUDIO_ASSET' ? 'audio-assets' : 'ai-voice-results'}/${voice.resourceId}/playback`;
  useEffect(() => {
    const audio = player.current;
    return () => audio?.pause();
  }, [attempt, url]);
  return <section>
    {/* biome-ignore lint/a11y/useMediaCaption: Reference voice samples have no separate transcript files. */}
    <audio ref={player} key={attempt} controls preload="none" src={url} aria-label={`试听${name}`}
      onError={() => setFailed(true)} onPlay={() => setFailed(false)} />
    {failed && <span role="alert">音频播放失败
      <button type="button" title={`重试试听${name}`} aria-label={`重试试听${name}`}
        onClick={() => { setFailed(false); setAttempt(value => value + 1); }}><ReloadOutlined /></button>
    </span>}
  </section>;
}

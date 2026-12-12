import { Checkbox } from 'antd';
import ContinuationSourceSelect from './ContinuationSourceSelect';
import type { StoryboardShot } from './service';
import type { ContinuationChoice } from './video-continuation-run-service';
import './continuation-shot-selection.css';

type Shot = Pick<StoryboardShot, 'id' | 'episodeNo' | 'shotNo' | 'storyboardNo' | 'currentVideoResultId'>;

export default function ContinuationShotSelection({ projectId, shots, choices, disabled, onChange }: {
  projectId: number;
  shots: Shot[];
  choices: ContinuationChoice[];
  disabled: boolean;
  onChange: (choices: ContinuationChoice[]) => void;
}) {
  const update = (id: number, patch: Partial<ContinuationChoice>) =>
    onChange(choices.map(choice => choice.storyboardId === id ? { ...choice, ...patch } : choice));
  const byId = new Map(choices.map(choice => [choice.storyboardId, choice]));
  const ordered = [...shots].sort((a, b) => a.episodeNo - b.episodeNo || a.shotNo - b.shotNo || a.id - b.id);
  return <div className="continuation-shot-selection">
    {ordered.map((shot, index) => {
      const selected = byId.has(shot.id);
      const choice = byId.get(shot.id) || {
        storyboardId: shot.id, regenerate: false, breakBefore: false, keepAudio: false, sourceResultId: null,
      };
      const number = shot.storyboardNo || shot.shotNo;
      const reuse = shot.currentVideoResultId != null && !choice.regenerate;
      const previous = ordered[index - 1];
      const external = selected && !reuse && !choice.breakBefore && previous?.episodeNo === shot.episodeNo
        && !byId.has(previous.id);
      return <div key={shot.id} className="continuation-shot-row">
        <div className="continuation-shot-heading">
          <Checkbox aria-label={`选择分镜${number}`} checked={selected} disabled={disabled}
            onChange={event => {
              if (!event.target.checked) {
                onChange(choices.filter(item => item.storyboardId !== shot.id));
                return;
              }
              const next = ordered[index + 1];
              onChange([...choices.map(item => next?.episodeNo === shot.episodeNo && item.storyboardId === next.id
                ? { ...item, sourceResultId: null } : item), choice]);
            }}>
            <strong>分镜{number}</strong>
          </Checkbox>
          <span>{!selected ? '未选择' : reuse ? '复用当前视频' : '待生成'}</span>
        </div>
        <div className="continuation-shot-options">
          {shot.currentVideoResultId != null && <Checkbox aria-label={`分镜${number} 重新生成`}
            disabled={disabled || !selected} checked={choice.regenerate}
            onChange={event => update(shot.id, { regenerate: event.target.checked })}>重新生成</Checkbox>}
          <Checkbox aria-label={`分镜${number} 独立镜头`} disabled={disabled || !selected || reuse} checked={choice.breakBefore}
            onChange={event => update(shot.id, { breakBefore: event.target.checked, sourceResultId: null })}>独立镜头</Checkbox>
          <Checkbox aria-label={`分镜${number} 保留参考音频`} disabled={disabled || !selected || reuse || choice.breakBefore}
            checked={choice.keepAudio} onChange={event => update(shot.id, { keepAudio: event.target.checked })}>保留参考音频</Checkbox>
        </div>
        {external && <div>
          {choice.sourceResultId == null && <p role="alert">分镜{number} 缺少上一镜来源</p>}
          <ContinuationSourceSelect key={`${projectId}:${shot.id}`} projectId={projectId} storyboardId={shot.id}
            value={choice.sourceResultId} disabled={disabled}
            onChange={sourceResultId => update(shot.id, { sourceResultId })} />
          {previous.currentVideoResultId != null && <Checkbox
            aria-label={`分镜${number} 使用上一镜当前版${previous.currentVideoResultId}`}
            disabled={disabled} checked={choice.sourceResultId === previous.currentVideoResultId}
            onChange={event => update(shot.id, { sourceResultId: event.target.checked ? previous.currentVideoResultId : null })}>
            使用分镜{previous.storyboardNo || previous.shotNo}当前版 #{previous.currentVideoResultId}
          </Checkbox>}
        </div>}
      </div>;
    })}
  </div>;
}

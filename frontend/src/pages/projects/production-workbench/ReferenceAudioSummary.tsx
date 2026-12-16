import { AudioMutedOutlined, DownOutlined } from '@ant-design/icons';
import { Popover } from 'antd';
import { audioSeconds, shortAudioError } from '@/utils/reference-audio';
import type { ProjectModelOption } from './ai-config/service';
import { VoiceSample } from './PromptToolForm';
import type { referenceAudioPlan } from './reference-audio-plan';

const count = (value: number | string, limit?: number) => limit == null ? value : `${value}/${limit}`;

export default function ReferenceAudioSummary({ plan, limits, onMute }: {
  plan: ReturnType<typeof referenceAudioPlan>;
  limits: ProjectModelOption['constraints'];
  onMute?: (speakerId: number) => void;
}) {
  const { rows, targets, pending, problem, seconds, totalLimit } = plan;
  return <span className="storyboard-material-limits">
    {count(plan.images, limits?.image?.maxCount)} 图 · {count(plan.videos, limits?.video?.maxCount)} 视频 ·{' '}
    <Popover trigger="click" placement="bottomRight" destroyOnHidden title="参考音频"
      content={<div className="storyboard-audio-detail">
        {problem && <div className="storyboard-audio-warning">{problem}</div>}
        {pending && <div>部分角色音色尚未确认</div>}
        {!rows.length && !pending && !problem && <div>暂无参考音频</div>}
        {rows.map((row, i) => {
          const target = targets[i];
          const invalid = shortAudioError(row.seconds);
          return <div key={row.key} className="storyboard-audio-entry">
            <strong>{row.names.join('、')}</strong>
            <span className={invalid ? 'storyboard-audio-warning' : undefined}>
              {row.seconds == null ? '时长待核实' : audioSeconds(row.seconds)}
              {invalid ? ' · 不足 1.5 秒' : target != null && row.seconds != null && target !== row.seconds
                ? ` → 预计${target > row.seconds ? '补齐至' : '裁至'} ${audioSeconds(target)}` : ''}
            </span>
            {row.sample && <><small>原音 · {row.sample.name}</small><VoiceSample voice={row.sample} /></>}
            {onMute && row.speakers && [...row.speakers].map(([id, name]) =>
              <button key={id} type="button" onClick={() => onMute(id)}>
                <AudioMutedOutlined /> 本镜不参考「{name}」音色
              </button>)}
          </div>;
        })}
        {!!rows.length && seconds != null && <div>预计合计 {audioSeconds(seconds)}
          {totalLimit != null && ` / ${totalLimit} 秒`}</div>}
      </div>}>
      <button type="button" className={problem ? 'storyboard-audio-warning' : undefined} aria-label="查看参考音频明细">
        {count(pending ? '…' : rows.length, limits?.audio?.maxCount)} 音频 <DownOutlined />
      </button>
    </Popover>
  </span>;
}

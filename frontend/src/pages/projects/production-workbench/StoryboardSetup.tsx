import { request } from '@umijs/max';
import { App, Button, Modal, Radio, Select } from 'antd';
import { useEffect, useMemo, useRef, useState } from 'react';
import { fetchPointEstimate, formatPoints } from '@/services/point-estimate';
import { type Choice, type Personal, personalAi } from './ai-config/service';
import type { StoryboardOptions } from './service';

type Episode = {
  id: number;
  episodeNo: number;
  busy?: string;
  existing: boolean;
  video: boolean;
};
type Scope = { scriptVersionId: number; episodes: Episode[] };
type Props = {
  project: number;
  tenant: number;
  mode: 'personal' | 'batch' | 'single';
  episodeNo: number;
  close: () => void;
  saved: (data: Personal) => void;
  submit: (
    ids: number[],
    options: StoryboardOptions,
    overwrite: boolean,
  ) => Promise<void>;
};

function reason(e: Episode, batch: boolean) {
  return (
    e.busy || (batch && (e.video ? '已有视频' : e.existing ? '已有分镜' : ''))
  );
}

export default function StoryboardSetup({
  project,
  tenant,
  mode,
  episodeNo,
  close,
  saved,
  submit,
}: Props) {
  const { modal, message } = App.useApp();
  const personal = mode === 'personal';
  const batch = mode === 'batch';
  const [config, setConfig] = useState<Personal>();
  const [scope, setScope] = useState<Scope>();
  const [choice, setChoice] = useState<Choice>({});
  const [ids, setIds] = useState<number[]>([]);
  const [range, setRange] = useState([1, 1]);
  const [seconds, setSeconds] = useState(15);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [quote, setQuote] = useState<{
    key: string;
    options: StoryboardOptions;
    points: number;
    sufficient: boolean;
  }>();
  const base = `/api/projects/${project}`;
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    let active = true;
    Promise.all([
      personalAi(project),
      personal
        ? undefined
        : request<{ data: Scope }>(`${base}/storyboards/scope`),
    ])
      .then(([response, result]) => {
        if (!active) return;
        setConfig(response.data);
        setChoice(personal ? response.data.overrides : response.data.effective);
        if (result) {
          setScope(result.data);
          const episodes = result.data.episodes;
          setRange([
            episodes[0].episodeNo,
            episodes[episodes.length - 1].episodeNo,
          ]);
          setIds(
            episodes
              .filter((e) => batch || e.episodeNo === episodeNo)
              .map((e) => e.id),
          );
        }
      })
      .catch((e) => {
        if (active)
          setError(e.info?.errorMessage || e.message || '无法读取解析范围');
      });
    return () => {
      active = false;
      mounted.current = false;
    };
  }, [project, base, episodeNo, batch, personal]);
  const selection = useMemo(
    () => scope?.episodes.filter((e) => ids.includes(e.id)) || [],
    [ids, scope],
  );
  const eligible = selection.filter((e) => !reason(e, batch)).map((e) => e.id);
  const skipped = selection.filter((e) => reason(e, batch));
  const duration = config?.models.videoModels.find(
    (m) => m.id === choice.videoModelId,
  )?.constraints?.duration;
  const supports = (n: number) =>
    n <= (duration?.max ?? 15) && n >= (duration?.min ?? 1);
  const skill = config?.skills.find((s) => s.code === choice.skill);
  const ready = !!(
    scope &&
    eligible.length &&
    supports(seconds) &&
    skill &&
    config?.models.textModels.some((m) => m.id === choice.textModelId) &&
    config.models.videoModels.some((m) => m.id === choice.videoModelId)
  );
  const key = JSON.stringify({
    ids: eligible,
    options: {
      skill: choice.skill,
      textModelId: choice.textModelId,
      videoModelId: choice.videoModelId,
      maxSeconds: seconds,
      scriptVersionId: scope?.scriptVersionId,
    },
  });
  useEffect(() => {
    if (!scope) return;
    setQuote(undefined);
    setError('');
    if (!ready) return;
    const controller = new AbortController();
    const { signal } = controller;
    const timer = setTimeout(async () => {
      try {
        const values = JSON.parse(key);
        const { data: options } = await request<{ data: StoryboardOptions }>(
          `${base}/storyboards/preview`,
          {
            method: 'POST',
            data: values.options,
            signal,
          },
        );
        const operation = batch
          ? {
              url: `${base}/storyboard-batches`,
              data: { episodeIds: values.ids, options },
            }
          : {
              url: `${base}/storyboards/ai-breakdown`,
              data: { episodeId: values.ids[0], options },
            };
        const estimate = await fetchPointEstimate([operation], tenant, signal);
        if (!signal.aborted)
          setQuote({
            key,
            options,
            points: estimate.estimatedPoints,
            sufficient: estimate.sufficient,
          });
      } catch (e) {
        if (!signal.aborted)
          setError(e instanceof Error ? e.message : '预估失败');
      }
    }, 300);
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [scope, base, key, ready, tenant, batch]);
  const current = quote?.key === key && ready ? quote : undefined;
  const start = async () => {
    setBusy(true);
    try {
      if (personal) {
        saved((await personalAi(project, choice)).data);
        message.success('已保存我的项目设置');
      } else if (current?.sufficient) {
        const overwrite =
          !batch && (selection[0].existing || selection[0].video);
        if (
          overwrite &&
          !(await new Promise<boolean>((resolve) =>
            modal.confirm({
              title: `重新解析第${episodeNo}集分镜？`,
              content: `${selection[0].video ? '本集已有视频，原视频与新提示词可能不一致。' : ''}本集将覆盖已保存的人工修改。`,
              okText: '覆盖并重新解析',
              okButtonProps: { danger: true },
              cancelText: '取消',
              onOk: () => resolve(true),
              onCancel: () => resolve(false),
            }),
          ))
        )
          return;
        if (!mounted.current) return;
        await submit(eligible, current.options, overwrite);
      } else return;
      if (mounted.current) close();
    } catch (e) {
      setError(e instanceof Error ? e.message : '提交失败');
    } finally {
      setBusy(false);
    }
  };
  const fields: [
    keyof Choice,
    string,
    { value: string | number; label: string }[],
  ][] = [];
  if (config) {
    fields.push([
      'skill',
      '分镜解析版本',
      config.skills.map((s) => ({ value: s.code, label: s.name })),
    ]);
    for (const [field, label, models] of [
      ['textModelId', '文本模型', config.models.textModels],
      [
        'videoModelId',
        personal ? '视频模型' : '目标视频模型',
        config.models.videoModels,
      ],
      ['imageModelId', '图片模型', config.models.imageModels],
      ['audioModelId', '音频模型', config.models.audioModels],
    ] as const) {
      if (personal || field === 'textModelId' || field === 'videoModelId')
        fields.push([
          field,
          label,
          models.map((m) => ({ value: m.id, label: m.name })),
        ]);
    }
  }
  return (
    <Modal
      open
      width={560}
      title={personal ? '我在本项目的 AI 设置' : '解析分镜'}
      onCancel={close}
      onOk={start}
      confirmLoading={busy}
      okText={personal ? '保存' : '开始解析'}
      cancelText="取消"
      okButtonProps={{ disabled: personal ? !config : !current?.sufficient }}
    >
      <div style={{ display: 'grid', gap: 16, paddingBlock: 12 }}>
        {scope && (
          <section>
            <strong>解析范围</strong>
            {batch ? (
              <>
                <div
                  style={{
                    display: 'flex',
                    gap: 8,
                    alignItems: 'center',
                    flexWrap: 'wrap',
                    marginBlock: 8,
                  }}
                >
                  {range.map((value, i) => (
                    <Select
                      key={i ? 'end' : 'start'}
                      aria-label={i ? '结束集' : '起始集'}
                      value={value}
                      onChange={(v) =>
                        setRange(i ? [range[0], v] : [v, range[1]])
                      }
                      options={scope.episodes.map((e) => ({
                        value: e.episodeNo,
                        label: `${i ? '至' : '从'}第${e.episodeNo}集`,
                      }))}
                    />
                  ))}
                  <Button
                    disabled={range[0] > range[1]}
                    onClick={() =>
                      setIds(
                        scope.episodes
                          .filter(
                            (e) =>
                              e.episodeNo >= range[0] &&
                              e.episodeNo <= range[1],
                          )
                          .map((e) => e.id),
                      )
                    }
                  >
                    选中区间
                  </Button>
                  <Button type="link" onClick={() => setIds([])}>
                    重新调整
                  </Button>
                </div>
                <Select
                  aria-label="选择剧集"
                  mode="multiple"
                  style={{ width: '100%' }}
                  maxTagCount={4}
                  value={ids}
                  onChange={setIds}
                  options={scope.episodes.map((e) => ({
                    label: `第${e.episodeNo}集 ${reason(e, true) || ''}`,
                    value: e.id,
                  }))}
                />
                <div>
                  可解析 {eligible.length} 集，跳过 {skipped.length} 集
                </div>
              </>
            ) : (
              ` · 第${episodeNo}集`
            )}
            <div style={{ maxHeight: 80, overflow: 'auto' }}>
              {skipped
                .map((e) => `第${e.episodeNo}集：${reason(e, batch)}`)
                .join('；')}
            </div>
          </section>
        )}
        {fields.map(([field, label, options]) => {
          const unavailable =
            choice[field] != null &&
            !options.some((o) => o.value === choice[field]);
          return (
            <div key={field}>
              <div style={{ marginBottom: 6 }}>{label}</div>
              <Select
                aria-label={label}
                style={{ width: '100%' }}
                value={choice[field] ?? undefined}
                placeholder={personal ? '跟随项目' : '请选择'}
                allowClear={personal}
                options={
                  personal
                    ? [{ value: 'follow', label: '跟随项目' }, ...options]
                    : options
                }
                onChange={(value) =>
                  setChoice({
                    ...choice,
                    [field]: value === 'follow' ? null : (value ?? null),
                  })
                }
              />
              {unavailable && (
                <div role="alert">
                  当前选择已不可用，请重新选择或恢复跟随项目。
                </div>
              )}
              {field === 'skill' && skill?.description && (
                <small>{skill.description}</small>
              )}
            </div>
          );
        })}
        {!personal && config && (
          <>
            <div>
              <div style={{ marginBottom: 6 }}>每个分镜最长时长</div>
              <Radio.Group
                optionType="button"
                value={seconds}
                onChange={(e) => setSeconds(e.target.value)}
                options={[15, 20, 30, 45].map((n) => ({
                  label: `${n} 秒`,
                  value: n,
                  disabled: !supports(n),
                }))}
              />
              <div>
                <small>
                  {duration
                    ? `目标模型支持 ${duration.min} 至 ${duration.max} 秒`
                    : '模型能力未确认，仅开放 15 秒'}
                  {!supports(seconds) ? '，请重选时长' : ''}
                </small>
              </div>
            </div>
            <strong>
              预计积分：
              {current
                ? `${formatPoints(current.points)}${current.sufficient ? '' : '（余额不足）'}`
                : ready && !error
                  ? '预估中…'
                  : '暂无'}
            </strong>
          </>
        )}
        {error && <div role="alert">{error}</div>}
      </div>
    </Modal>
  );
}

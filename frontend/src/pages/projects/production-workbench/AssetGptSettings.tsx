import { ControlOutlined, DownOutlined } from '@ant-design/icons';
import { request, useModel } from '@umijs/max';
import { Popover } from 'antd';
import { useEffect, useState } from 'react';
import type { ProjectModelOption } from './ai-config/service';
import styles from './settings.module.css';

const resolutions = { STANDARD: '标准', '2K': '2K', '4K': '4K' };
const qualities = { auto: '自动', low: '低', medium: '中', high: '高' };
export type GptOptions = {
  resolution: keyof typeof resolutions;
  quality: keyof typeof qualities;
};
const ratios = ['ASSET', '1:1', '16:9', '9:16', '4:3', '3:4'];
type Settings = GptOptions & { modelId?: number | null; aspectRatio: string };
const defaults: Settings = { resolution: 'STANDARD', quality: 'auto', aspectRatio: 'ASSET' };

const endpoint = '/api/me/asset-image-settings';
type Preferences = { settings: Settings; models: ProjectModelOption[] };

export function useAssetGptSettings() {
  const { initialState } = useModel('@@initialState');
  const user = initialState?.currentUser?.userid;
  const [saved, setSaved] = useState<Preferences & { user: typeof user }>();
  const [retry, setRetry] = useState(0);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    let active = true;
    setFailed(false);
    request<{ data: Preferences }>(endpoint)
      .then(({ data }) => { if (active) setSaved({ ...data, user }); })
      .catch(() => { if (active) setFailed(true); });
    return () => { active = false; };
  }, [user, retry]);
  const current = saved?.user === user ? saved : undefined;
  const value = current?.settings ?? defaults;
  async function apply(next: Settings) {
    const { data } = await request<{ data: Settings }>(endpoint, { method: 'PUT', data: next });
    setSaved((prev) => prev && prev.user === user ? { ...prev, settings: data } : prev);
  }
  return {
    ready: Boolean(current),
    options: { resolution: value.resolution, quality: value.quality },
    preferredModel: value.modelId ?? undefined,
    preferredRatio: value.aspectRatio,
    control: current ? <AssetGptSettings key={user} models={current.models} value={value} apply={apply} /> :
      <button type="button" className={styles.gptTrigger} disabled={!failed} onClick={() => setRetry(retry + 1)}>
        {failed ? '重试生图参数' : '生图参数'}
      </button>,
  };
}

function AssetGptSettings({ models, value, apply }: { models: ProjectModelOption[]; value: Settings; apply: (next: Settings) => Promise<void> }) {
  const [open, setOpen] = useState(false);
  const [draft, setDraft] = useState(value);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState(false);
  const unavailable = draft.modelId != null && !models.some((model) => model.id === draft.modelId);
  async function save() {
    setSaving(true);
    setError(false);
    try {
      await apply(draft);
      setOpen(false);
    } catch {
      setError(true);
    } finally {
      setSaving(false);
    }
  }
  const panel = (
    <div className={styles.gptPanel}>
      <header><strong>生图参数</strong><small>个人设置 · 信计 GPT</small></header>
      <label className={styles.gptModel}>
        图片模型
        <select aria-label="默认生图模型" value={draft.modelId ?? ''} disabled={saving}
          onChange={(event) => setDraft({ ...draft, modelId: Number(event.target.value) || undefined })}>
          <option value="">跟随个人 AI 配置</option>
          {unavailable && <option disabled value={draft.modelId ?? ''}>原模型不可用，请重新选择</option>}
          {models.map((model) => <option key={model.id} value={model.id}>{model.name}</option>)}
        </select>
      </label>
      {error && <div role="alert">保存失败，请重试</div>}
      <fieldset disabled={saving}>
        <legend>画面比例</legend>
        <div className={styles.gptRatios}>
          {ratios.map((ratio) => (
            <button type="button" key={ratio} aria-pressed={draft.aspectRatio === ratio}
              onClick={() => setDraft({ ...draft, aspectRatio: ratio })}>
              {ratio === 'ASSET' ? '按资产方案' : ratio}
            </button>
          ))}
        </div>
      </fieldset>
      {(['resolution', 'quality'] as const).map((field) => (
        <fieldset disabled={saving} key={field}>
          <legend>{field === 'resolution' ? '分辨率' : '画质'}</legend>
          <div>
            {Object.entries(field === 'resolution' ? resolutions : qualities).map(([id, label]) => (
              <button type="button" key={id} aria-pressed={draft[field] === id}
                onClick={() => setDraft({ ...draft, [field]: id })}>{label}</button>
            ))}
          </div>
        </fieldset>
      ))}
      <footer>
        <button type="button" disabled={saving} onClick={() => setDraft(defaults)}>恢复默认</button>
        <button type="button" disabled={saving || unavailable} onClick={save}>{saving ? '保存中' : '应用'}</button>
      </footer>
    </div>
  );
  return (
    <>
      <span>{value.aspectRatio !== 'ASSET' && `${value.aspectRatio} · `}{resolutions[value.resolution]} · {qualities[value.quality]}画质</span>
      <Popover open={open} trigger="click" placement="bottomRight" arrow={false} content={panel}
        onOpenChange={(next) => { if (saving) return; if (next) { setDraft(value); setError(false); } setOpen(next); }}>
        <button type="button" className={styles.gptTrigger} aria-expanded={open} title="信计 GPT 生图参数">
          <ControlOutlined />生图参数<DownOutlined />
        </button>
      </Popover>
    </>
  );
}

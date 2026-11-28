import { request } from '@umijs/max';
import { Button } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { checkSkill } from './SkillFormatPanel';

type Preview = { content: string; unchanged: boolean; templateRevision: string; placements: { text: string; section: string }[]; addedSections: string[]; conflicts: string[] };
export default function SkillOrganizePreview({ tenant, code, revision, draft, apply, disabled }: {
  tenant: number; code: string; revision: string; draft: () => string; apply: (text: string, revision: string) => void; disabled: boolean;
}) {
  const active = useRef<AbortController | null>(null);
  const [busy,setBusy] = useState(false);
  const [result,setResult] = useState<{ original: string; data: Preview }>();
  const [note,setNote] = useState('');
  useEffect(() => () => active.current?.abort(), []);
  const organize = async () => {
    if (active.current) return;
    const original = draft();
    if (!original?.trim()) { setNote('请先输入或导入正文。'); return; }
    const controller = new AbortController(); active.current = controller;
    setResult(undefined); setBusy(true); setNote('');
    try {
      const { data } = await request<{ data: Preview }>(`/api/tenants/${tenant}/workflow-skills/${code}/organize-preview`, {
        method: 'POST', data: { content: original, expectedRevision: revision }, signal: controller.signal, timeout: 90000,
      });
      if (controller.signal.aborted) return;
      if (original !== draft()) setNote('草稿已改变，请重新整理。');
      else if (data.unchanged) setNote('正文已符合系统模板，无需整理。');
      else setResult({ original, data });
    } catch (e) { if (!controller.signal.aborted) setNote(e instanceof Error ? e.message : '整理失败，原草稿已保留。'); }
    finally { active.current = null; if (!controller.signal.aborted) setBusy(false); }
  };
  return <section aria-label="分镜方案整理">
    <Button loading={busy} disabled={disabled} onClick={organize}>按系统模板整理</Button>
    <small> 需要归类时调用团队文本模型，产生模型用量。</small>
    {note && <p role="status">{note}</p>}
    {result && <div><p>系统补入：{result.data.addedSections.join('、')}</p>
      <details><summary>团队原文及去向（{result.data.placements.length} 段）</summary><p style={{ whiteSpace: 'pre-wrap' }}>{result.data.placements.map(p => `${p.section}：${p.text}`).join('\n\n')}</p></details>
      {result.data.conflicts.length > 0 && <p>需你决定（应用后可编辑）：{result.data.conflicts.join('；')}</p>}
      <details><summary>查看完整候选草稿</summary><pre style={{ whiteSpace: 'pre-wrap' }}>{result.data.content}</pre></details>
      <Button disabled={disabled || busy} onClick={async () => {
        if (active.current) return;
        if (result.original !== draft()) { setNote('草稿已改变，请重新整理。'); setResult(undefined); return; }
        const controller = new AbortController(); active.current = controller; setBusy(true);
        try {
          const checked = await checkSkill(tenant,code,revision,result.data.content,result.data.templateRevision,controller.signal);
          if (controller.signal.aborted) return;
          if (result.original !== draft()) { setNote('草稿已改变，请重新整理。'); return; }
          if (!checked.valid) { setNote(checked.issues.map(i => i.message).join('；')); return; }
          apply(result.data.content,checked.templateRevision); setResult(undefined);
        } catch { if (!controller.signal.aborted) setNote('候选检查未通过，请核对模板版本或重新检查；原稿已保留。'); }
        finally { active.current = null; if (!controller.signal.aborted) setBusy(false); }
      }}>{revision === 'NEW' ? '应用到草稿' : '另存为候选草稿'}</Button> <Button disabled={busy} onClick={() => setResult(undefined)}>取消预览</Button>
    </div>}
  </section>;
}

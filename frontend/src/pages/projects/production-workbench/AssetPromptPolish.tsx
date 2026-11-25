import { request } from '@umijs/max';
import { Button, Input } from 'antd';
import { useEffect, useId, useRef, useState } from 'react';

export default function AssetPromptPolish({ projectId, prompt, disabled, onPolished }: {
  projectId: number;
  prompt: string;
  disabled: boolean;
  onPolished: (prompt: string) => void;
}) {
  const id = useId();
  const [instruction, setInstruction] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const pending = useRef(false);
  const revision = useRef(0);
  const latest = useRef({ prompt, disabled });
  // Invalidate even if the user types and then restores the original draft.
  if (latest.current.prompt !== prompt || latest.current.disabled !== disabled) revision.current++;
  latest.current = { prompt, disabled };
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  const polish = async () => {
    if (pending.current || disabled || !prompt.trim() || !instruction.trim()) return;
    pending.current = true;
    setBusy(true);
    setError('');
    const started = revision.current;
    try {
      const response = await request<{ data: { prompt: string } }>(`/api/projects/${projectId}/visual-prompts/polish`, {
        method: 'POST', data: { prompt, instruction: instruction.trim() }, timeout: 90000,
      });
      if (!mounted.current) return;
      if (started !== revision.current) {
        setError('草稿已修改，本次润色结果未覆盖新内容，可重新润色。');
        return;
      }
      if (!response.data?.prompt?.trim()) throw new Error('Empty prompt');
      onPolished(response.data.prompt);
    } catch {
      if (mounted.current) setError('AI 润色失败，已保留草稿，请稍后重试。');
    } finally {
      pending.current = false;
      if (mounted.current) setBusy(false);
    }
  };
  return <div style={{ marginTop: 12 }}>
    <label htmlFor={id}>修改意见</label>
    <Input.TextArea id={id} value={instruction} rows={3} maxLength={2000}
      disabled={disabled || busy} placeholder="例如：保留人物特征，将服装改为蓝色外套"
      onChange={(event) => setInstruction(event.target.value)} style={{ marginTop: 8, resize: 'vertical' }} />
    <p>AI 润色后仍需点击“保存”，才会更新提示词。</p>
    {error && <p role="alert">{error}</p>}
    <Button loading={busy} disabled={disabled || busy || !prompt.trim() || !instruction.trim()}
      onClick={() => void polish()}>AI 润色</Button>
  </div>;
}

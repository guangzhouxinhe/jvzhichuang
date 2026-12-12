import { request } from '@umijs/max';
import { Button, Select } from 'antd';
import { useEffect, useState } from 'react';

type Template = { code: string; name: string };

/** Separate template selection; the parent keeps the existing revision-aware editor. */
export default function TenantSkillTemplatePicker({
  tenantId,
  loading,
  value,
  onCreate,
}: {
  tenantId?: number;
  loading: boolean;
  value?: string;
  onCreate: (code: string) => void;
}) {
  const [templates, setTemplates] = useState<Template[]>([]);
  const [pending, setPending] = useState(true);
  const [error, setError] = useState(false);
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    let active = true;
    setPending(true);
    setError(false);
    setTemplates([]);
    request<{ data: Template[] }>(
      tenantId === undefined ? '/api/platform/ai/workflow-skills' : `/api/tenants/${tenantId}/workflow-skills/templates`,
    )
      .then(({ data }) => {
        if (active) setTemplates(data);
      })
      .catch(() => {
        if (active) setError(true);
      })
      .finally(() => {
        if (active) setPending(false);
      });
    // Ignore a previous team's response after switching or leaving the page.
    return () => {
      active = false;
    };
  }, [tenantId, retry]);
  const isStoryboard = (code?: string) => ['short-drama-storyboard-production', 'short-drama-storyboard-production-v2'].includes(code || '');
  const agent = isStoryboard(value) ? 'storyboard' : 'asset';
  const available = value ? templates.filter((item) => isStoryboard(item.code) === isStoryboard(value)) : templates;
  if (error)
    return (
      <Button onClick={() => setRetry((value) => value + 1)}>
        模板加载失败，点击重试
      </Button>
    );
  return (
    <>
      {value && <><label htmlFor="tenant-skill-agent">适用 Agent</label>
      <Select id="tenant-skill-agent" style={{ width: 144 }} value={agent} disabled={loading || pending} onChange={(next) => {
        const first = templates.find((item) => isStoryboard(item.code) === (next === 'storyboard'));
        if (first) onCreate(first.code);
      }} options={[{value: 'storyboard', label: '分镜', disabled: !templates.some((item) => isStoryboard(item.code))}, {value: 'asset', label: '资产提取', disabled: !templates.some((item) => !isStoryboard(item.code))}]} />
      </>}<label htmlFor="tenant-skill-template">规则模板</label>
      <Select
        id="tenant-skill-template"
        aria-label="新增团队 Skill 类型"
        loading={pending}
        disabled={pending || loading}
        value={value}
        placeholder={pending ? '加载模板中' : '选择 Skill 规则模板'}
        onChange={onCreate}
        style={{ width: 240 }}
        options={available.map((item) => ({
          value: item.code,
          label: item.name,
        }))}
      />
    </>
  );
}

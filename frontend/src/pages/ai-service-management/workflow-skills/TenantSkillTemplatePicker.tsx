import { request } from '@umijs/max';
import { Button, Select } from 'antd';
import { useEffect, useState } from 'react';

type Template = { code: string; name: string };

/** Separate template selection; the parent keeps the existing revision-aware editor. */
export default function TenantSkillTemplatePicker({
  tenantId,
  existingCodes,
  loading,
  onCreate,
}: {
  tenantId: number;
  existingCodes: string[];
  loading: boolean;
  onCreate: (code: string) => void;
}) {
  const [templates, setTemplates] = useState<Template[]>([]);
  const [selected, setSelected] = useState<string>();
  const [pending, setPending] = useState(true);
  const [error, setError] = useState(false);
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    let active = true;
    setPending(true);
    setError(false);
    setTemplates([]);
    setSelected(undefined);
    request<{ data: Template[] }>(
      `/api/tenants/${tenantId}/workflow-skills/templates`,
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
  const available = templates.filter(
    (item) => !existingCodes.includes(item.code),
  );
  const choice = available.some((item) => item.code === selected)
    ? selected
    : available[0]?.code;
  if (error)
    return (
      <Button onClick={() => setRetry((value) => value + 1)}>
        模板加载失败，点击重试
      </Button>
    );
  return (
    <>
      <label htmlFor="tenant-skill-template">规则模板</label>
      <Select
        id="tenant-skill-template"
        aria-label="新增团队 Skill 类型"
        loading={pending}
        disabled={pending || loading}
        value={choice}
        placeholder={pending ? '加载模板中' : '暂无可新增模板'}
        onChange={setSelected}
        style={{ width: 240 }}
        options={available.map((item) => ({
          value: item.code,
          label: item.name,
        }))}
      />
      <Button
        type="primary"
        aria-label="新增团队 Skill"
        loading={loading}
        disabled={pending || !choice}
        onClick={() => {
          if (choice) onCreate(choice);
        }}
      >
        新增团队 Skill
      </Button>
    </>
  );
}

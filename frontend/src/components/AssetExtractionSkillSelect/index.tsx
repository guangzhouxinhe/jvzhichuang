import { request } from '@umijs/max';
import { Select } from 'antd';
import { useEffect, useId, useState } from 'react';

export const defaultAssetExtractionSkill = 'short-drama-asset-recognition-framework';

type SkillOption = {
  code: string;
  name: string;
  description: string;
};

export default function AssetExtractionSkillSelect({
  storyboard = false,
  value = storyboard ? "V1" : defaultAssetExtractionSkill,
  onChange,
  disabled,
}: {
  storyboard?: boolean;
  value?: string;
  onChange: (code: string) => void;
  disabled?: boolean;
}) {
  const id = useId();
  const label = storyboard ? "分镜方案" : "资产提取方案";
  const [options, setOptions] = useState<SkillOption[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(false);
    request<{ data: SkillOption[] }>(storyboard ? '/api/projects/storyboard-skills' : '/api/projects/asset-extraction-skills')
      .then((response) => { if (active) setOptions(response.data); })
      .catch(() => { if (active) setError(true); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [attempt, storyboard]);
  const selected = options.find((option) => option.code === value);
  return (
    <div style={{ width: '100%' }}>
      <label htmlFor={id}>{label}</label>
      <Select
        id={id}
        aria-label={label}
        aria-describedby={`${id}-help`}
        style={{ width: '100%', marginTop: 8 }}
        value={value}
        loading={loading}
        disabled={disabled || loading || error}
        onChange={(code) => onChange(code)}
        options={[
          ...(!selected ? [{ value, label: value === defaultAssetExtractionSkill ? '默认资产提取' : '当前方案（暂不可用）', disabled: true }] : []),
          ...[false, true].map((team) => ({ label: team ? '本团队方案' : '系统方案', options: options.filter((item) => item.code.startsWith('team:') === team).map((option) => ({ value: option.code, label: option.code === defaultAssetExtractionSkill ? '默认资产提取' : option.name })) })).filter((group) => group.options.length > 0),
        ]}
      />
      <p id={`${id}-help`} style={{ marginTop: 8, marginBottom: 16 }}>
        {error ? <>方案加载失败。<button type="button" onClick={() => setAttempt((current) => current + 1)}>重新加载</button></>
          : selected?.description || (storyboard ? '选择本项目生成分镜时使用的规则。' : '决定角色、场景和道具的设定、构图及提示词写法。')}
      </p>
    </div>
  );
}

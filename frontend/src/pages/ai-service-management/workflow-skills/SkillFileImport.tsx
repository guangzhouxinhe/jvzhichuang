import { CloudUploadOutlined } from '@ant-design/icons';
import { App, Upload, theme } from 'antd';
import { useEffect, useRef } from 'react';

export function importedSkill(text: string, draft: string) {
  const clean = text.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n');
  if (!clean.trim() || clean.includes('\0')) throw new Error('请选择非空的文本文件');
  const existing = clean.match(/^---[ \t]*\n([\s\S]*?)^---[ \t]*(?=\n|$)/m);
  if (existing?.index === 0) {
    let fields = existing[1];
    const template = draft.replace(/\r\n?/g, '\n').split(/^---[ \t]*$/m)[1] || '';
    for (const key of ['name', 'description', 'purpose', 'prompt-contract']) {
      const entry = new RegExp(`^${key}:[^\\n]*(?:\\n[ \\t]+[^\\n]*)*`, 'm');
      const fallback = template.match(entry)?.[0];
      const current = fields.match(entry)?.[0];
      if (!fallback || (current && !new RegExp(`^${key}:[ \\t]*(?:""|'')?[ \\t]*$`).test(current))) continue;
      fields = current ? fields.replace(entry, () => fallback) : `${fields}${fallback}\n`;
    }
    return `---\n${fields}---${clean.slice(existing[0].length)}`;
  }
  if (/^---[ \t]*\n/.test(clean)) throw new Error('文档头缺少结束标记 ---');
  // Plain text replaces the body only, retaining the selected template’s name and contract.
  const header = draft.replace(/\r\n?/g, '\n').match(/^---\n[\s\S]*?\n---(?:\n|$)/)?.[0];
  if (!header) throw new Error('当前模板缺少文档头，请导入完整的 SKILL.md');
  return `${header.trimEnd()}\n\n${clean}`;
}

export default function SkillFileImport({ getDraft, onImport, disabled }: {
  getDraft: () => string; onImport: (value: string) => void; disabled: boolean;
}) {
  const { message } = App.useApp();
  const { token } = theme.useToken();
  const sequence = useRef(0);
  useEffect(() => () => { sequence.current++; }, []);
  return <div style={{ marginBottom: 20 }}><Upload.Dragger accept=".txt,.md" disabled={disabled} showUploadList={false}
    style={{ background: token.colorInfoBg, border: `1px dashed ${token.colorInfoBorderHover}` }}
    beforeUpload={async (file, files) => {
      if (file !== files[0]) return Upload.LIST_IGNORE;
      const request = ++sequence.current;
      try {
        if (files.length !== 1 || !/\.(txt|md)$/i.test(file.name)) throw new Error('请一次导入一个 .txt 或 .md 文件');
        if (file.size > 1024 * 1024) throw new Error('文件不能超过 1 MiB');
        const text = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer());
        if (request !== sequence.current) return Upload.LIST_IGNORE;
        onImport(importedSkill(text, getDraft()));
        message.success(`已导入 ${file.name}，请检查后保存`);
      } catch (error) {
        if (request === sequence.current) message.error(error instanceof TypeError ? '文件读取失败，请使用 UTF-8 编码' : error instanceof Error ? error.message : '导入失败');
      }
      return Upload.LIST_IGNORE;
    }}>
    <CloudUploadOutlined style={{ fontSize: 28, color: token.colorInfo }} />
    <p style={{ color: token.colorInfo }}>点击选择或拖入 Skill 文档</p>
    <span>支持 UTF-8 的 TXT、MD，最大 1 MiB。导入将替换下方草稿，可继续编辑。</span>
  </Upload.Dragger></div>;
}

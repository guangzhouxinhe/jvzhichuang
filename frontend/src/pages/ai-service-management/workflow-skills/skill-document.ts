import { parseDocument } from 'yaml';

export function splitSkill(content: string) {
  const normalized = content.replace(/\r\n?/g, '\n');
  const end = normalized.startsWith('---\n') ? normalized.indexOf('\n---\n', 4) : -1;
  if (end < 0) return { name: '', description: '', content: normalized, header: '' };
  const header = normalized.slice(4, end);
  const document = parseDocument(header);
  if (document.errors.length) throw new Error('Skill 文档头不是合法 YAML');
  return { name: String(document.get('name') ?? ''), description: String(document.get('description') ?? ''),
    content: normalized.slice(end + 5).replace(/^\n/, ''), header };
}

export function joinSkill(header: string, values: { name: string; description: string; content: string }) {
  const document = parseDocument(header || '{}');
  document.set('name', values.name);
  document.set('description', values.description);
  return `---\n${document.toString()}---\n\n${values.content}`;
}

export function skillTime(value?: string) {
  return value && !Number.isNaN(Date.parse(value)) ? new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false }).format(new Date(value)) : '—';
}

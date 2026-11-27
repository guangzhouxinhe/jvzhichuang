import { expect, it } from 'vitest';
import { importedSkill } from './SkillFileImport';

const header = '---\nname: 示例\ndescription: 描述\nprompt-contract: complete\n---';
it('imports plain rules without losing the template contract', () => {
  expect(importedSkill('新的规则', `${header}\n旧规则`)).toBe(`${header}\n\n新的规则`);
});
it('imports a full document including its own metadata', () => {
  expect(importedSkill(`\uFEFF${header.replaceAll('\n', '\r\n')}\r\n正文`, '')).toBe(`${header}\n正文`);
});
it('rejects empty and binary text', () => {
  for (const invalid of [' \n', 'abc\0def']) expect(() => importedSkill(invalid, header)).toThrow();
});
it('fills a missing description and contract without changing a custom name or body', () => {
  expect(importedSkill('---\nname: 团队专用\n---\n我的正文', header)).toBe(`${header.replace('示例', '团队专用')}\n我的正文`);
});

import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import SkillOrganizePreview from './SkillOrganizePreview';
const { request } = vi.hoisted(() => ({request: vi.fn()}));
vi.mock('@umijs/max', () => ({request}));
it('never applies a preview to a newer draft', async () => {
  let raw = '原规则'; const apply=vi.fn();
  request.mockResolvedValue({ data: {content:'候选',templateRevision:'v1',placements:[],addedSections:['正式保存'],conflicts:[]} });
  render(<SkillOrganizePreview tenant={7} code="variant-a" revision="old" disabled={false} draft={()=>raw} apply={apply}/>);
  fireEvent.click(screen.getByText('按系统模板整理')); const button=await screen.findByText('另存为候选草稿');
  expect(apply).not.toHaveBeenCalled(); raw='新规则'; fireEvent.click(button);
  expect(screen.getByText('草稿已改变，请重新整理。')).toBeInTheDocument(); expect(apply).not.toHaveBeenCalled();
});

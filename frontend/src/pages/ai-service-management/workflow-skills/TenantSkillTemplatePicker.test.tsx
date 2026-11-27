import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';

const { request } = vi.hoisted(() => ({ request: vi.fn() }));
vi.mock('@umijs/max', () => ({ request }));

import TenantSkillTemplatePicker from './TenantSkillTemplatePicker';

beforeEach(() => request.mockReset());

it('creates an available asset scheme and allows creating several variants from one template', async () => {
  request.mockResolvedValue({
    data: [
      { code: 'short-drama-storyboard-production', name: '原分镜' },
      { code: 'asset', name: '资产解析' },
    ],
  });
  const create = vi.fn();
  render(
    <TenantSkillTemplatePicker
      tenantId={7}
      loading={false}
      onCreate={create}
    />,
  );
  const button = screen.getByRole('button', { name: '新增团队 Skill' });
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '适用 Agent' }));
  fireEvent.click(await screen.findByText('资产提取'));
  await waitFor(() => expect(button).toBeEnabled());
  fireEvent.click(button);
  fireEvent.click(button);
  expect(create.mock.calls).toEqual([['asset'], ['asset']]);
  expect(request).toHaveBeenCalledWith(
    '/api/tenants/7/workflow-skills/templates',
  );
});

it('ignores the previous team response and recovers a failed request', async () => {
  let resolveOld!: (data: unknown) => void;
  request.mockImplementationOnce(
    () =>
      new Promise((resolve) => {
        resolveOld = resolve;
      }),
  );
  request.mockRejectedValueOnce(new Error('offline'));
  request.mockResolvedValue({
    data: [{ code: 'short-drama-storyboard-production-v2', name: '当前团队模板' }],
  });
  const create = vi.fn();
  const props = { loading: false, onCreate: create };
  const view = render(<TenantSkillTemplatePicker {...props} tenantId={7} />);
  view.rerender(<TenantSkillTemplatePicker {...props} tenantId={8} />);
  fireEvent.click(
    await screen.findByRole('button', { name: '模板加载失败，点击重试' }),
  );
  const button = await screen.findByRole('button', { name: '新增团队 Skill' });
  await waitFor(() => expect(button).toBeEnabled());
  resolveOld({ data: [{ code: 'old', name: '旧团队模板' }] });
  fireEvent.click(button);
  expect(create).toHaveBeenCalledWith('short-drama-storyboard-production-v2');
});

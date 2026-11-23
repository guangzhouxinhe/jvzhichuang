import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import AccountPasswordReset from './AccountPasswordReset';

const mocks = vi.hoisted(() => ({ request: vi.fn() }));
vi.mock('@umijs/max', () => ({ request: mocks.request }));
vi.mock('./grantService', () => ({ grantErrorMessage: (error: Error) => error.message }));
const account = { id: 12, mobile: '13800000123', nickname: '用户甲', status: 'ACTIVE' };
beforeEach(() => { mocks.request.mockReset(); });

it('validates input, posts only the password and clears it after success', async () => {
  mocks.request.mockResolvedValue({ success: true });
  render(<AccountPasswordReset account={account} />);
  fireEvent.change(screen.getByLabelText('新密码'), { target: { value: 'short' } });
  fireEvent.click(screen.getByRole('button', { name: '确认重置并撤销会话' }));
  await screen.findByText('请输入 8–64 字符密码');
  expect(mocks.request).not.toHaveBeenCalled();
  fireEvent.change(screen.getByLabelText('新密码'), { target: { value: 'NewPassword123' } });
  fireEvent.click(screen.getByRole('button', { name: '确认重置并撤销会话' }));
  await screen.findByText('密码已重置，旧会话已撤销');
  expect(mocks.request).toHaveBeenCalledWith('/api/platform/accounts/12/password-reset', {
    method: 'POST', data: { password: 'NewPassword123' }, skipErrorHandler: true,
  });
  expect(screen.getByLabelText('新密码')).toHaveValue('');
});

it('keeps failure visible without claiming the sessions were revoked', async () => {
  mocks.request.mockRejectedValue(new Error('重置失败'));
  render(<AccountPasswordReset account={account} />);
  fireEvent.change(screen.getByLabelText('新密码'), { target: { value: 'NewPassword123' } });
  fireEvent.click(screen.getByRole('button', { name: '确认重置并撤销会话' }));
  await screen.findByText('重置失败');
  await waitFor(() => expect(screen.getByRole('button', { name: '确认重置并撤销会话' })).toBeEnabled());
  expect(screen.queryByText('密码已重置，旧会话已撤销')).not.toBeInTheDocument();
});

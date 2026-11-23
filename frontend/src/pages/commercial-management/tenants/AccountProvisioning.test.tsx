import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import AccountProvisioning from './AccountProvisioning';

const mocks = vi.hoisted(() => ({ roles: ['PLATFORM_ADMIN'], create: vi.fn(), find: vi.fn() }));
vi.mock('@umijs/max', () => ({ useModel: () => ({ initialState: { bootstrap: { platform: { roles: mocks.roles } } } }) }));
vi.mock('./accountService', () => ({ provisionAccount: mocks.create, findProvisionedAccount: mocks.find }));
vi.mock('./grantService', () => ({ grantErrorMessage: (error: Error) => error.message }));
const account = { id: 7, mobile: '13800000123', nickname: '测试用户', status: 'ACTIVE' };

beforeEach(() => {
  vi.clearAllMocks(); mocks.roles = ['PLATFORM_ADMIN'];
  mocks.create.mockResolvedValue({ success: true, data: { account } });
  mocks.find.mockResolvedValue({ success: true, data: account });
});

it('creates only the account by default and clears its password after success', async () => {
  const created = vi.fn(); render(<AccountProvisioning onCreated={created} />);
  fireEvent.click(screen.getByRole('button', { name: '创建账号' }));
  fireEvent.change(screen.getByLabelText('手机号'), { target: { value: account.mobile } });
  fireEvent.change(screen.getByLabelText('昵称'), { target: { value: account.nickname } });
  fireEvent.change(screen.getByLabelText('初始密码'), { target: { value: 'Password123' } });
  expect(screen.queryByLabelText('团队名称')).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '确认创建' }));
  await screen.findByText('账号已创建');
  expect(mocks.create).toHaveBeenCalledWith({ mobile: account.mobile, nickname: account.nickname, password: 'Password123' });
  expect(screen.getByLabelText('初始密码')).toHaveValue('');
  expect(created).toHaveBeenCalledOnce();
});

it('validates optional team fields before submitting', async () => {
  render(<AccountProvisioning onCreated={vi.fn()} />);
  fireEvent.click(screen.getByRole('button', { name: '创建账号' }));
  fireEvent.click(screen.getByRole('checkbox', { name: '同时创建独立团队' }));
  expect(await screen.findByLabelText('团队名称')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '确认创建' }));
  await screen.findByText('请选择团队类型');
  expect(mocks.create).not.toHaveBeenCalled();
});

it('queries account-only users and surfaces lookup failures for retry', async () => {
  mocks.find.mockRejectedValueOnce(new Error('该手机号尚未开户'));
  render(<AccountProvisioning onCreated={vi.fn()} />);
  fireEvent.click(screen.getByRole('button', { name: '查询账号' }));
  fireEvent.change(screen.getByLabelText('手机号'), { target: { value: account.mobile } });
  fireEvent.click(screen.getByRole('button', { name: /^查\s*询$/ }));
  await screen.findByText('该手机号尚未开户');
  fireEvent.click(screen.getByRole('button', { name: /^查\s*询$/ }));
  await screen.findByText('已找到账号');
  await waitFor(() => expect(mocks.find).toHaveBeenLastCalledWith(account.mobile));
  expect(mocks.create).not.toHaveBeenCalled();
});

it('hides the entry from non-administrators', () => {
  mocks.roles = []; render(<AccountProvisioning onCreated={vi.fn()} />);
  expect(screen.queryByRole('button')).not.toBeInTheDocument();
});

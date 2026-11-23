import { render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import OnlinePayments from './OnlinePayments';

const mocks = vi.hoisted(() => ({ payments: false, loading: false, failed: false }));
vi.mock('@/services/external-capabilities', () => ({ useExternalCapabilities: () => mocks }));
vi.mock('@umijs/max', () => ({ Outlet: () => <div>充值业务页面</div>,
  Link: ({ to, children }: { to: string; children: React.ReactNode }) => <a href={to}>{children}</a> }));

it.each(['disabled', 'loading', 'failed', 'enabled'])('guards direct recharge URL in %s state', (state) => {
  mocks.payments = state === 'enabled'; mocks.loading = state === 'loading'; mocks.failed = state === 'failed';
  render(<OnlinePayments />);
  if (state === 'enabled') expect(screen.getByText('充值业务页面')).toBeInTheDocument();
  else {
    expect(screen.queryByText('充值业务页面')).not.toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent(state === 'failed' ? '刷新重试' : state === 'loading' ? '正在确认' : '联系平台管理员');
  }
});

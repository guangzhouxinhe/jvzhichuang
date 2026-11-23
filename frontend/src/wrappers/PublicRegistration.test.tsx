import { render, screen } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import RegistrationEntry from '@/components/RegistrationEntry';
import PublicRegistration from './PublicRegistration';

const { capability } = vi.hoisted(() => ({ capability: vi.fn() }));
vi.mock('@/services/registration-capability', () => ({ useRegistrationCapability: capability }));
vi.mock('@umijs/max', () => ({
  Link: ({ to, children }: { to: string; children: React.ReactNode }) => <a href={to}>{children}</a>,
  Outlet: () => <div>Legacy registration form</div>,
}));
vi.mock('@/pages/user/components/AuthPageLayout', () => ({
  default: ({ children }: { children: React.ReactNode }) => <main>{children}</main>,
}));

beforeEach(() => { capability.mockReset(); });

it('blocks direct registration in internal mode and provides a login escape', () => {
  capability.mockReturnValue('disabled');
  render(<PublicRegistration />);
  expect(screen.queryByText('Legacy registration form')).not.toBeInTheDocument();
  expect(screen.getByRole('link', { name: '返回登录' })).toHaveAttribute('href', '/user/login');
});

it('keeps the original registration page available in public mode', () => {
  capability.mockReturnValue('enabled');
  render(<PublicRegistration />);
  expect(screen.getByText('Legacy registration form')).toBeInTheDocument();
});

it.each(['loading', 'error'])('does not mount registration while availability is %s', (state) => {
  capability.mockReturnValue(state);
  render(<PublicRegistration />);
  expect(screen.queryByText('Legacy registration form')).not.toBeInTheDocument();
});

it('replaces the registration link with an administrator message', () => {
  capability.mockReturnValue('disabled');
  render(<RegistrationEntry />);
  expect(screen.queryByRole('link')).not.toBeInTheDocument();
  expect(screen.getByText('账号由管理员开通')).toBeInTheDocument();
});

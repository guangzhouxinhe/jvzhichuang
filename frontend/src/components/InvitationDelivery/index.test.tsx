import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { InvitationDeliveryHint, InvitationLink } from './index';

vi.mock('@/services/registration-capability', () => ({ useRegistrationCapability: () => 'disabled' }));

it('explains manual delivery and administrator provisioning', () => {
  render(<InvitationDeliveryHint />);
  expect(screen.getByText(/邀请不会发送短信/)).toBeInTheDocument();
  expect(screen.getByText(/先联系平台管理员创建账号/)).toBeInTheDocument();
});

it('copies a same-origin invitation URL without changing authentication', async () => {
  const writeText = vi.fn().mockResolvedValue(undefined);
  Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });
  render(<InvitationLink token="test-token" />);
  fireEvent.click(screen.getByRole('button'));
  await waitFor(() => expect(writeText).toHaveBeenCalledWith(`${window.location.origin}/team/invitations/test-token`));
});

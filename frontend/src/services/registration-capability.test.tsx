import { renderHook, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { useRegistrationCapability } from './registration-capability';

const { request } = vi.hoisted(() => ({ request: vi.fn() }));
vi.mock('@umijs/max', () => ({ request }));

describe('registration capability', () => {
  beforeEach(() => { request.mockReset(); });

  it.each([true, false])('uses backend availability %s', async (enabled) => {
    request.mockResolvedValue({ success: true, data: { registrationEnabled: enabled } });
    const { result } = renderHook(useRegistrationCapability);
    expect(result.current).toBe('loading');
    await waitFor(() => expect(result.current).toBe(enabled ? 'enabled' : 'disabled'));
  });

  it('fails closed without reporting an outage as administrator-only mode', async () => {
    request.mockRejectedValue(new Error('offline'));
    const { result } = renderHook(useRegistrationCapability);
    await waitFor(() => expect(result.current).toBe('error'));
  });

  it('rejects malformed successful responses', async () => {
    request.mockResolvedValue({ success: true, data: {} });
    const { result } = renderHook(useRegistrationCapability);
    await waitFor(() => expect(result.current).toBe('error'));
  });
});

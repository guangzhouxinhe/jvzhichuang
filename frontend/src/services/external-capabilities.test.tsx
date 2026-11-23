import { renderHook, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { useExternalCapabilities } from './external-capabilities';

const { request } = vi.hoisted(() => ({ request: vi.fn() }));
vi.mock('@umijs/max', () => ({ request }));
beforeEach(() => { request.mockReset(); });

it.each([true, false])('uses backend external availability %s', async (enabled) => {
  request.mockResolvedValue({ success: true, data: { onlinePaymentsEnabled: enabled, wechatEnabled: enabled } });
  const { result } = renderHook(useExternalCapabilities);
  expect(result.current.payments).toBe(false);
  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(result.current.payments).toBe(enabled);
  expect(result.current.wechat).toBe(enabled);
});

it.each(['offline', 'malformed'])('fails closed on %s', async (failure) => {
  if (failure === 'offline') request.mockRejectedValue(new Error('offline'));
  else request.mockResolvedValue({ success: true, data: {} });
  const { result } = renderHook(useExternalCapabilities);
  await waitFor(() => expect(result.current.failed).toBe(true));
  expect(result.current.payments).toBe(false);
  expect(result.current.wechat).toBe(false);
});

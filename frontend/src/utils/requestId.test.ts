import { afterEach, expect, it, vi } from 'vitest';
import { createRequestId } from './requestId';

afterEach(() => vi.unstubAllGlobals());

it('generates distinct UUIDs on HTTP without randomUUID', () => {
  const getRandomValues = globalThis.crypto.getRandomValues.bind(globalThis.crypto);
  vi.stubGlobal('crypto', { getRandomValues });
  const first = createRequestId();
  expect(first).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
  expect(createRequestId()).not.toBe(first);
});

it('uses native UUID generation when available', () => {
  const randomUUID = vi.fn(() => 'native-id');
  vi.stubGlobal('crypto', { randomUUID });
  expect(createRequestId()).toBe('native-id');
  expect(randomUUID).toHaveBeenCalledOnce();
});

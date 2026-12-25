import { request } from '@umijs/max';
import { beforeEach, expect, it, vi } from 'vitest';
import {
  startMediaUpload,
  type MediaUploadHandle,
} from '@/services/mediaUpload';
import { uploadAsset } from './canvas-api';

vi.mock('@umijs/max', () => ({ request: vi.fn() }));
vi.mock('@/services/mediaUpload', () => ({ startMediaUpload: vi.fn() }));

beforeEach(() => vi.resetAllMocks());

function handle(token: string, ttl = 60000) {
  const uploaded = { sessionToken: token };
  return {
    session: { expiresAt: new Date(Date.now() + ttl).toISOString() },
    attempt: Promise.resolve(uploaded),
    retry: vi.fn().mockResolvedValue(uploaded),
    cancel: vi.fn(),
  } as unknown as MediaUploadHandle;
}

it('reuses the verified upload when canvas binding loses its response', async () => {
  const file = new File(['mock'], 'first.png', { type: 'image/png' });
  const task = handle('original');
  vi.mocked(startMediaUpload).mockResolvedValue(task);
  vi.mocked(request)
    .mockRejectedValueOnce(new Error('timeout'))
    .mockResolvedValue({ success: true, data: 47 });
  await expect(uploadAsset(4, file, 'IMAGE')).rejects.toThrow('timeout');
  await expect(uploadAsset(4, file, 'IMAGE')).resolves.toBe(47);
  expect(startMediaUpload).toHaveBeenCalledTimes(1);
  expect(task.retry).toHaveBeenCalledTimes(1);
  expect(request).toHaveBeenLastCalledWith(
    '/api/free-canvases/4/assets',
    expect.objectContaining({
      data: { kind: 'IMAGE', name: 'first.png', token: 'original' },
    }),
  );
});

it.each([
  [4, -1000],
  [5, 60000],
])('does not reuse another board or expired session (%i, %i)', async (board, ttl) => {
  const file = new File(['mock'], 'clip.mp4', { type: 'video/mp4' });
  const previous = handle('old', ttl);
  vi.mocked(startMediaUpload)
    .mockResolvedValueOnce(previous)
    .mockResolvedValueOnce(handle('fresh'));
  vi.mocked(request)
    .mockRejectedValueOnce(new Error('timeout'))
    .mockResolvedValue({ success: true, data: 48 });
  await expect(uploadAsset(4, file, 'VIDEO')).rejects.toThrow('timeout');
  await expect(uploadAsset(board, file, 'VIDEO')).resolves.toBe(48);
  expect(previous.retry).not.toHaveBeenCalled();
  expect(startMediaUpload).toHaveBeenCalledTimes(2);
});

it('rejects invalid media before opening an upload session', async () => {
  await expect(
    uploadAsset(
      4,
      new File(['mock'], 'file.svg', { type: 'image/svg+xml' }),
      'IMAGE',
    ),
  ).rejects.toThrow('格式');
  expect(startMediaUpload).not.toHaveBeenCalled();
});

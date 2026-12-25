import { expect, it, vi } from 'vitest';
import { createCreation } from '@/pages/free-creation/api';
import { canvasCreation } from './toonflow-media';

vi.mock('@/pages/free-creation/api', () => ({ createCreation: vi.fn() }));
vi.mock('@/pages/free-creation/service', () => ({
  loadCreationModels: async () => [
    {
      id: 1,
      serviceType: 'IMAGE',
      resolutions: [],
      imageOptions: true,
      references: { image: { maxCount: 4 } },
    },
  ],
}));

it('retries an unconfirmed submission only for the same canvas node and inputs', async () => {
  const api = vi.mocked(createCreation);
  api
    .mockRejectedValueOnce(new Error('timeout'))
    .mockResolvedValue({ id: 55 } as Awaited<
      ReturnType<typeof createCreation>
    >);
  const editor = canvasCreation(new AbortController().signal);
  const submit = (requestId: string, nodeId = 'a', prompt = '云') =>
    editor.submitCreation({
      canvas: { id: 9, nodeId },
      requestId,
      prompt,
      modelId: 1,
      mediaType: 'IMAGE',
      parameters: { aspectRatio: '1:1' },
      references: [{ kind: 'IMAGE', canvasAssetId: 17 }],
    });
  await expect(submit('first')).rejects.toThrow('timeout');
  await submit('other-node', 'b');
  await submit('other-prompt', 'a', '月');
  await submit('retry');
  await submit('next');
  expect(api.mock.calls.map(([body]) => body.requestId)).toEqual([
    'first',
    'other-node',
    'other-prompt',
    'first',
    'next',
  ]);
  expect(api.mock.calls[0][0].references).toEqual([
    { kind: 'IMAGE', canvasAssetId: 17 },
  ]);
});

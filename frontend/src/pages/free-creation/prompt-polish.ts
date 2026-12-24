import { request } from '@umijs/max';
import type { CreationMode } from './service';

export async function polishPrompt(
  prompt: string,
  mediaType: CreationMode,
  signal?: AbortSignal,
): Promise<string> {
  const response = await request<{
    success: boolean;
    data?: { prompt: string };
    errorMessage?: string;
  }>('/api/free-creations/polish-prompt', {
    method: 'POST',
    data: { prompt: prompt.trim(), mediaType },
    signal,
    timeout: 90000,
    skipErrorHandler: true,
  });
  const polished = response?.data?.prompt;
  if (
    !response?.success ||
    typeof polished !== 'string' ||
    !polished.trim() ||
    polished.length > 5000
  ) {
    throw new Error(response?.errorMessage || '润色结果无效，请重试');
  }
  const mentions = (value: string) =>
    value.match(/@(?:图片|视频|音频)\d+/g)?.join(',');
  if (mentions(prompt) !== mentions(polished))
    throw new Error('润色改变了素材引用，已保留原文');
  return polished.trim();
}

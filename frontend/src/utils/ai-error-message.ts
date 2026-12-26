const rules: Array<[RegExp, string]> = [
  [
    /InputImageSensitiveContentDetected\.PrivacyInformation/i,
    '参考图片可能包含真人，未通过服务商审核。',
  ],
  [
    /InputTextSensitiveContentDetected/i,
    '提交的提示词未通过服务商审核，服务商未提供具体违规位置。',
  ],
  [
    /InputAudioSensitiveContentDetected/i,
    '参考音频未通过服务商审核，请更换音频。',
  ],
  [
    /OutputAudioSensitiveContentDetected/i,
    '生成视频中的声音未通过服务商审核。',
  ],
  [/OutputVideoSensitiveContentDetected/i, '生成的视频画面未通过服务商审核。'],
  [/AccountOverdueError/i, '模型服务账户余额不足，与当前创作内容无关。'],
  [/timeout|timed out/i, '生成请求超时，请先确认任务状态后再重试。'],
];

export function explainAiError(error: unknown, fallback = '本次任务未完成。') {
  const raw = typeof error === 'string' ? error : '';
  return rules.find(([pattern]) => pattern.test(raw))?.[1] || raw || fallback;
}

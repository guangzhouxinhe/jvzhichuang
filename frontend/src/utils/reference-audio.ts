export const MIN_REFERENCE_SECONDS = 1.5;

export function audioSeconds(seconds: number) {
  return `${Number(seconds.toFixed(3))} 秒`;
}

export function shortAudioError(seconds?: number | null) {
  if (seconds != null && seconds < MIN_REFERENCE_SECONDS) {
    const length = seconds > 1.499 ? '不足 1.5 秒' : `${audioSeconds(seconds)}，不足 1.5 秒`;
    return `参考音频${length}，请更换音频或重新选段。`;
  }
  return undefined;
}

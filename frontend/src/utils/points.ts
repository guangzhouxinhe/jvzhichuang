const pointFormatter = new Intl.NumberFormat('zh-CN', {
  maximumFractionDigits: 0,
});

export const formatPoints = (value: number) =>
  pointFormatter.format(value).replace(/^-0$/, '0');

// A nonzero hold or charge must not look cleared after display rounding.
export function formatReportedPoints(value: number | null | undefined) {
  if (value == null) return '—';
  const text = formatPoints(value);
  if (text !== '0' || value === 0) return text;
  return value > 0 ? '<1' : '>-1';
}

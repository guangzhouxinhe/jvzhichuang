import { useState } from 'react';

export default function useDismissedVideoFailure(
  userId: string | number | undefined,
  tenantId: number | undefined,
  projectId: number,
  taskId: number | undefined,
) {
  const key = userId != null && tenantId != null && taskId != null
    ? `video-failure-dismissed:v1:${userId}:${tenantId}:${projectId}:${taskId}`
    : undefined;
  const [dismissedKeys, setDismissedKeys] = useState<ReadonlySet<string>>(new Set());
  const memoryKey = key ?? `unknown:${projectId}:${taskId}`;
  let dismissed = dismissedKeys.has(memoryKey);
  if (key) {
    try {
      dismissed ||= localStorage.getItem(key) === '1';
    } catch {
      // Private browsing or a full store must not prevent dismissing the preview.
    }
  }
  const dismiss = () => {
    if (key) {
      try {
        localStorage.setItem(key, '1');
      } catch {
        // Keep dismissal available for this mounted page when storage is unavailable.
      }
    }
    setDismissedKeys((previous) => new Set([...previous, memoryKey]));
  };
  return { dismissed, dismiss };
}

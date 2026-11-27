/** Share refresh triggers between the account balance and point estimates. */
export function subscribePointRefresh(refresh: () => void) {
  const visible = () => {
    if (!document.hidden) refresh();
  };
  window.addEventListener('point-estimate-invalidated', refresh);
  window.addEventListener('focus', visible);
  document.addEventListener('visibilitychange', visible);
  return () => {
    window.removeEventListener('point-estimate-invalidated', refresh);
    window.removeEventListener('focus', visible);
    document.removeEventListener('visibilitychange', visible);
  };
}

export function refreshPoints() {
  window.dispatchEvent(new Event('point-estimate-invalidated'));
}

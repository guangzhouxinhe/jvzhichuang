import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import useDismissedVideoFailure from './useDismissedVideoFailure';

beforeEach(() => localStorage.clear());
afterEach(() => { cleanup(); vi.restoreAllMocks(); });

it('remembers a dismissed task across remounts without hiding a new task', () => {
  const first = renderHook(() => useDismissedVideoFailure(1, 2, 3, 4));
  expect(first.result.current.dismissed).toBe(false);
  act(() => first.result.current.dismiss());
  first.unmount();
  const next = renderHook(({ task }) => useDismissedVideoFailure(1, 2, 3, task),
    { initialProps: { task: 4 } });
  expect(next.result.current.dismissed).toBe(true);
  next.rerender({ task: 5 });
  expect(next.result.current.dismissed).toBe(false);
});

it('isolates users, teams, and projects, including account changes on the mounted page', () => {
  const view = renderHook(({ user, tenant, project }) =>
    useDismissedVideoFailure(user, tenant, project, 4),
  { initialProps: { user: 1, tenant: 2, project: 3 } });
  act(() => view.result.current.dismiss());
  for (const props of [{ user: 9, tenant: 2, project: 3 },
    { user: 1, tenant: 9, project: 3 }, { user: 1, tenant: 2, project: 9 }]) {
    view.rerender(props);
    expect(view.result.current.dismissed).toBe(false);
  }
  view.rerender({ user: 1, tenant: 2, project: 3 });
  expect(view.result.current.dismissed).toBe(true);
});

it('still closes the preview when browser storage is unavailable', () => {
  vi.spyOn(localStorage, 'getItem').mockImplementationOnce(() => { throw new Error('blocked'); });
  vi.spyOn(localStorage, 'setItem').mockImplementationOnce(() => { throw new Error('blocked'); });
  const view = renderHook(() => useDismissedVideoFailure(1, 2, 3, 4));
  act(() => view.result.current.dismiss());
  expect(view.result.current.dismissed).toBe(true);
});

it('does not persist dismissal before the authenticated user is known', () => {
  const write = vi.spyOn(localStorage, 'setItem');
  write.mockClear();
  const view = renderHook(() => useDismissedVideoFailure(undefined, 2, 3, 4));
  act(() => view.result.current.dismiss());
  expect(view.result.current.dismissed).toBe(true);
  expect(write).not.toHaveBeenCalled();
});

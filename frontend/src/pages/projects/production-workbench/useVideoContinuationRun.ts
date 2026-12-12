import { useEffect, useMemo, useRef, useState } from 'react';
import {
  type ContinuationRun,
  type ContinuationRunInput,
  videoContinuationRunApi,
} from './video-continuation-run-service';

type State = {
  loading: boolean;
  busy: boolean;
  available?: boolean;
  canStart?: boolean;
  run?: ContinuationRun | null;
  error?: string;
};

export function useVideoContinuationRun(
  projectId: number,
  episodeNo: number,
  open: boolean,
) {
  const api = useMemo(() => videoContinuationRunApi(projectId), [projectId]);
  const [revision, setRevision] = useState(0);
  const scope = useMemo(
    () => ({ disposed: false, busy: false, loaded: false, version: 0 }),
    [api, episodeNo, open, revision],
  );
  const current = useRef(scope);
  current.current = scope;
  const [state, setState] = useState<State>({ loading: true, busy: false });
  const active = () => open && !scope.disposed && current.current === scope;

  useEffect(() => {
    scope.disposed = false;
    scope.loaded = false;
    setState({ loading: open, busy: false });
    if (open)
      void Promise.all([api.latest(episodeNo), api.availability()])
        .then(([{ data }, availability]) => {
          if (!scope.disposed && current.current === scope) {
            scope.loaded = true;
            setState({
              loading: false,
              busy: false,
              run: data,
              available: availability.data.available,
              canStart: availability.data.canStart === true,
            });
          }
        })
        .catch((error: unknown) => {
          if (!scope.disposed && current.current === scope)
            setState({
              loading: false,
              busy: false,
              error: error instanceof Error ? error.message : '加载失败',
            });
        });
    return () => {
      scope.disposed = true;
    };
  }, [api, episodeNo, open, scope]);

  const runId = state.run?.id;
  const running =
    state.run != null &&
    ['PENDING', 'RUNNING', 'CANCELING'].includes(state.run.status);
  useEffect(() => {
    if (
      !open ||
      !scope.loaded ||
      !running ||
      runId == null ||
      state.busy ||
      state.loading ||
      state.error
    )
      return;
    let live = true;
    const version = scope.version;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const poll = async () => {
      try {
        const { data } = await api.status(runId);
        if (
          !live ||
          scope.disposed ||
          current.current !== scope ||
          version !== scope.version
        )
          return;
        setState((previous) => ({ ...previous, run: data }));
        if (['PENDING', 'RUNNING', 'CANCELING'].includes(data.status))
          timer = setTimeout(poll, 2000);
      } catch (error) {
        if (
          live &&
          !scope.disposed &&
          current.current === scope &&
          version === scope.version
        )
          setState((previous) => ({
            ...previous,
            error: error instanceof Error ? error.message : '状态查询失败',
          }));
      }
    };
    void poll();
    return () => {
      live = false;
      clearTimeout(timer);
    };
  }, [
    api,
    open,
    running,
    runId,
    scope,
    state.busy,
    state.loading,
    state.error,
  ]);

  const perform = async (
    operation: () => Promise<{ data: ContinuationRun }>,
  ) => {
    if (!active() || !scope.loaded || scope.busy || state.loading) return;
    scope.busy = true;
    scope.version++;
    setState((previous) => ({ ...previous, busy: true, error: undefined }));
    try {
      const { data } = await operation();
      if (active())
        setState((previous) => ({
          ...previous,
          loading: false,
          busy: true,
          run: data,
        }));
    } catch (error) {
      if (active())
        setState((previous) => ({
          ...previous,
          error: error instanceof Error ? error.message : '操作失败',
        }));
    } finally {
      scope.busy = false;
      if (active()) setState((previous) => ({ ...previous, busy: false }));
    }
  };
  return {
    ...state,
    reload: () => {
      if (active() && !scope.busy) setRevision((value) => value + 1);
    },
    start: (input: ContinuationRunInput) =>
      state.available ? perform(() => api.start(input)) : Promise.resolve(),
    retryPreparation: (storyboardId: number) =>
      runId == null
        ? Promise.resolve()
        : perform(() => api.retryPreparation(runId, storyboardId)),
    retry: (storyboardId: number, taskId: number) =>
      runId == null
        ? Promise.resolve()
        : perform(() => api.retry(runId, storyboardId, taskId)),
    control: (action: 'PAUSE' | 'RESUME' | 'CANCEL') =>
      runId == null
        ? Promise.resolve()
        : perform(() => api.control(runId, action)),
    resolveConflict: (
      storyboardId: number,
      selected: number | null,
      acceptCandidate: boolean,
    ) =>
      runId == null
        ? Promise.resolve()
        : perform(() =>
            api.resolveConflict(runId, storyboardId, selected, acceptCandidate),
          ),
  };
}

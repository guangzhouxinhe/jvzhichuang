import { useEffect, useMemo, useRef, useState } from 'react';
import {
  type ContinuationSettings,
  type ContinuationSource,
  type TailProgress,
  videoContinuationApi,
} from './video-continuation-service';

type State = {
  loading: boolean;
  busy: boolean;
  available: boolean;
  settings?: ContinuationSettings;
  sources: ContinuationSource[];
  progress?: TailProgress;
  error?: string;
};
const initial = (): State => ({
  loading: true,
  busy: false,
  available: false,
  sources: [],
});

export function useVideoContinuation(
  projectId: number,
  storyboardId: number,
  open: boolean,
) {
  const api = useMemo(
    () => videoContinuationApi(projectId, storyboardId),
    [projectId, storyboardId],
  );
  const [loadRevision, setLoadRevision] = useState(0);
  const scope = useMemo(
    () => ({ disposed: false, busy: false, revision: loadRevision }),
    [api, open, loadRevision],
  );
  const current = useRef(scope);
  current.current = scope;
  const [state, setState] = useState<State>(initial);
  const [preparationId, setPreparationId] = useState<number>();
  const [revision, setRevision] = useState(0);
  const pollVersion = useRef(0);
  const active = () => !scope.disposed && current.current === scope;

  useEffect(() => {
    scope.disposed = false;
    setState(initial());
    setPreparationId(undefined);
    Promise.all([api.settings(), api.sources()])
      .then(async ([settings, sources]) => {
        if (scope.disposed || current.current !== scope) return;
        const { available, ...saved } = settings.data;
        setState({
          loading: true,
          busy: false,
          available,
          settings: saved,
          sources: sources.data,
        });
        if (available && saved.enabled && saved.sourceResultId != null) {
          const { data } = await api.find(
            saved.sourceResultId,
            saved.keepAudio,
          );
          if (scope.disposed || current.current !== scope) return;
          if (data) setPreparationId(data.id);
        }
        setState((previous) => ({ ...previous, loading: false }));
      })
      .catch((error: unknown) => {
        if (!scope.disposed && current.current === scope)
          setState((previous) => ({
            ...previous,
            loading: false,
            busy: false,
            error: error instanceof Error ? error.message : '加载失败',
          }));
      });
    return () => {
      scope.disposed = true;
    };
  }, [api, open, scope]);

  useEffect(() => {
    if (preparationId == null) return;
    let live = true;
    const version = pollVersion.current;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const poll = async () => {
      try {
        const progress = await api.progress(preparationId);
        if (
          !live ||
          scope.disposed ||
          current.current !== scope ||
          pollVersion.current !== version
        )
          return;
        setState((previous) => ({ ...previous, progress, error: undefined }));
        if (
          progress.preparation.status !== 'FAILED' &&
          progress.clip?.status !== 'FAILED' &&
          progress.clip?.status !== 'REGISTRATION_REQUIRED' &&
          progress.clip?.status !== 'READY'
        )
          timer = setTimeout(poll, 2000);
      } catch (error) {
        if (
          live &&
          !scope.disposed &&
          current.current === scope &&
          pollVersion.current === version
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
  }, [api, open, scope, preparationId, revision]);

  const perform = async (operation: () => Promise<void>) => {
    if (!active() || scope.busy) return;
    scope.busy = true;
    setState((previous) => ({ ...previous, busy: true, error: undefined }));
    try {
      await operation();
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
  const saveAndPrepare = (values: ContinuationSettings) =>
    perform(async () => {
      pollVersion.current++;
      setPreparationId(undefined);
      setState((previous) => ({ ...previous, progress: undefined }));
      const { data: settings } = await api.save(values);
      if (!active()) return;
      setState((previous) => ({ ...previous, settings, progress: undefined }));
      if (settings.enabled && settings.sourceResultId != null) {
        const { data } = await api.prepare(
          settings.sourceResultId,
          settings.keepAudio,
        );
        if (active()) setPreparationId(data.id);
      }
    });
  const retry = () =>
    perform(async () => {
      const progress = state.progress;
      if (progress?.clip?.status === 'FAILED')
        await api.retryClip(progress.clip.id);
      else if (progress?.preparation.status === 'FAILED')
        await api.retryPreparation(progress.preparation.id);
      if (active()) setRevision((value) => value + 1);
    });
  const reload = () => {
    if (active() && !scope.busy) setLoadRevision((value) => value + 1);
  };
  return { ...state, saveAndPrepare, retry, reload };
}

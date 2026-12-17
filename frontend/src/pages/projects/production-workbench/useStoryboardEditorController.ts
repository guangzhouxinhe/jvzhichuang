import { useEffect, useMemo, useRef } from 'react';
import { createStoryboardDraftStore, type StoryboardDraft } from './storyboard-drafts';
import { getStoryboardPrompt, getStoryboardScriptText, getStoryboardSavePayload,
  parseStoryboardScriptText, getStoryboardProps, getReferenceDisplayFields,
  preserveReferenceClientKeys, type StoryboardReferenceDisplayFields } from './storyboard-model';
import { updateStoryboard, replaceStoryboardAssetReferences,
  type StoryboardShot, type SaveStoryboardValues, type StoryboardAssetReference, type StoryboardAssetReferenceInput } from './service';

type Callbacks = {
  readShot: (id: number) => StoryboardShot | undefined;
  patchShot: (id: number, values: Partial<StoryboardShot>) => void;
  refresh: () => Promise<boolean>;
  message: { success: (text: string) => unknown; error: (text: string) => unknown };
};
export type StoryboardSaveStatus = 'idle' | 'dirty' | 'saving' | 'saved' | 'error' | 'conflict';
const conflictMessage = '分镜已在其他页面更新，当前修改未提交。请先保留修改，再刷新核对。';
function isEditConflict(error: unknown) {
  const failure = error as { info?: { errorCode?: string }; response?: { data?: { errorCode?: string } } } | undefined;
  return (failure?.info?.errorCode ?? failure?.response?.data?.errorCode) === 'SCRIPT_VERSION_CONFLICT';
}
type Queue = { version: number; lastPrompt?: Promise<unknown>; values?: SaveStoryboardValues };
type ReferenceQueue = { latestVersion: number; pendingCount: number;
  confirmedReferences: StoryboardAssetReference[]; confirmedFields: StoryboardReferenceDisplayFields };

export function createStoryboardEditor(projectId: number, callbacks: Callbacks) {
  const drafts = createStoryboardDraftStore();
  const sources = { current: {} as StoryboardDraft };
  const queues = new Map<number, Queue>();
  const referenceSaveStates = { current: new Map<number, ReferenceQueue>() };
  const statuses = new Map<number, StoryboardSaveStatus>();
  const revisions = new Map<number, number>();
  const editVersions = new Map<number, string>();
  const writes = new Map<number, Promise<unknown>>();
  const enqueue = <T,>(id: number, write: () => Promise<T>) => {
    const next = (writes.get(id) ?? Promise.resolve()).then(write, write);
    writes.set(id, next);
    const done = () => { if (writes.get(id) === next) writes.delete(id); };
    void next.then(done, done);
    return next;
  };
  const dirtyVersions = new Set<number>();
  const listeners = new Map<number, Set<() => void>>();
  let active = true;
  const publish = (id: number, status: StoryboardSaveStatus) => {
    if (statuses.get(id) === status) return;
    statuses.set(id, status);
    if (active) listeners.get(id)?.forEach((notify) => { notify(); });
  };
  const loadDrafts = (shots: StoryboardShot[]) => {
    shots = shots.filter((shot) => !writes.has(shot.id) &&
      (!dirtyVersions.has(shot.id) || !shot.editVersion || shot.editVersion === editVersions.get(shot.id)));
    for (const shot of shots) {
      if (shot.editVersion && !dirtyVersions.has(shot.id)) editVersions.set(shot.id, shot.editVersion);
    }
    const previousSources = sources.current;
    const incoming = Object.fromEntries(shots.map((shot) => [shot.id, {
      scriptText: getStoryboardScriptText(shot), videoPrompt: getStoryboardPrompt(shot), promptDocument: shot.promptDocument,
    }]));
    sources.current = { ...previousSources, ...incoming };
    drafts.set((previous) => ({ ...previous, ...Object.fromEntries(shots.map((shot) => {
      const draft = previous[shot.id];
      const source = previousSources[shot.id];
      const edited = draft && source && (draft.scriptText !== source.scriptText || draft.videoPrompt !== source.videoPrompt
        || JSON.stringify(draft.promptDocument ?? null) !== JSON.stringify(source.promptDocument ?? null));
      return [shot.id, edited ? draft : incoming[shot.id]];
    })) }));
  };
  const updateDraft = (id: number, values: Partial<StoryboardDraft[number]>) => {
    dirtyVersions.add(id);
    revisions.set(id, (revisions.get(id) || 0) + 1);
    drafts.set((previous) => ({ ...previous, [id]: {
      scriptText: previous[id]?.scriptText || '', videoPrompt: previous[id]?.videoPrompt || '',
      promptDocument: previous[id]?.promptDocument, ...values,
    } }));
    publish(id, 'dirty');
  };
  const markSnapshotEdited = (shot: StoryboardShot) => {
    if (!dirtyVersions.has(shot.id) && shot.editVersion) editVersions.set(shot.id, shot.editVersion);
    updateDraft(shot.id, {});
  };
  const persist = (id: number, values: SaveStoryboardValues) => {
    dirtyVersions.add(id);
    const queue: Queue = queues.get(id) || { version: 0 };
    queues.set(id, queue);
    const version = ++queue.version;
    const revision = revisions.get(id);
    queue.values = values;
    publish(id, 'saving');
    const next = enqueue(id, async () => {
      const editVersion = editVersions.get(id);
      const result = await (editVersion ? updateStoryboard(projectId, id, values, editVersion) : updateStoryboard(projectId, id, values));
      if (typeof result?.data === 'string') {
        editVersions.set(id, result.data);
        if (active) callbacks.patchShot(id, { editVersion: result.data });
      }
      return result;
    });
    queue.lastPrompt = next;
    void next.then(() => {
      if (queue.version === version && revisions.get(id) === revision) {
        dirtyVersions.delete(id);
        publish(id, 'saved');
      } else if (queue.version === version) publish(id, 'dirty');
    }, (error) => {
      if (queue.version === version) publish(id, isEditConflict(error) ? 'conflict' : 'error');
    });
    return next;
  };
  const saveFields = async (storyboard: StoryboardShot, values: Partial<SaveStoryboardValues>, useSnapshot = false) => {
    const shot = (!useSnapshot && active && callbacks.readShot(storyboard.id)) || storyboard;
    const previous = drafts.get(shot.id);
    const next = { ...shot, ...values };
    const source = sources.current[shot.id];
    const savedDraft = {
      scriptText: previous && previous.scriptText !== source?.scriptText ? previous.scriptText : getStoryboardScriptText(next),
      videoPrompt: values.videoPrompt ?? previous?.videoPrompt ?? getStoryboardPrompt(next),
      promptDocument: values.promptDocument ?? previous?.promptDocument ?? next.promptDocument ?? undefined,
    };
    const parsedDraft = parseStoryboardScriptText(next, savedDraft.scriptText);
    const scriptWasSubmitted = parsedDraft.scene === next.scene
      && parsedDraft.visualDescription === next.visualDescription && parsedDraft.dialogue === next.dialogue;
    // A prompt-only save can coexist with a dirty script. Confirm the submitted fields,
    // not all text currently displayed in the editor.
    const confirmedDraft = { ...savedDraft,
      scriptText: scriptWasSubmitted ? savedDraft.scriptText : getStoryboardScriptText(next),
    };
    drafts.set((all) => ({ ...all, [shot.id]: savedDraft }));
    const patch = { ...next, videoPrompt: savedDraft.videoPrompt, promptDocument: savedDraft.promptDocument };
    if (active && !useSnapshot) callbacks.patchShot(shot.id, patch);
    const payload = getStoryboardSavePayload(next, {
      videoPrompt: savedDraft.videoPrompt, promptDocument: savedDraft.promptDocument,
    });
    // A queued prompt may have captured optimistic bindings that later changed or rolled back.
    if (referenceSaveStates.current.has(shot.id)) {
      payload.characters = values.characters;
      payload.scene = values.scene;
      payload.props = values.props;
    }
    const saving = persist(shot.id, payload);
    try {
      await saving;
      if (active && useSnapshot) callbacks.patchShot(shot.id, { ...patch, editVersion: editVersions.get(shot.id) });
      sources.current[shot.id] = confirmedDraft;
      if (queues.get(shot.id)?.lastPrompt === saving) {
        const currentDraft = drafts.get(shot.id);
        const dirty = currentDraft.scriptText !== confirmedDraft.scriptText
          || currentDraft.videoPrompt !== confirmedDraft.videoPrompt
          || JSON.stringify(currentDraft.promptDocument ?? null) !== JSON.stringify(confirmedDraft.promptDocument ?? null);
        publish(shot.id, dirty ? 'dirty' : 'saved');
        if (dirty) dirtyVersions.add(shot.id);
        if (active && !dirty && currentDraft === savedDraft) callbacks.message.success('分镜已保存');
      }
      return true;
    } catch (error) {
      // The user's draft remains editable. An older failed request never rolls it back.
      if (active && queues.get(shot.id)?.lastPrompt === saving) callbacks.message.error(isEditConflict(error) ? conflictMessage : '分镜保存失败');
      return false;
    }
  };
  const saveScript = async (shot: StoryboardShot) => {
    const scriptText = drafts.get(shot.id)?.scriptText;
    if (!scriptText || scriptText === getStoryboardScriptText(shot)) return;
    if (await saveFields(shot, parseStoryboardScriptText(shot, scriptText)) && active) await callbacks.refresh();
  };
  const saveReferences = (shot: StoryboardShot, references: StoryboardAssetReferenceInput[]) =>
    enqueue(shot.id, async () => {
      const version = editVersions.get(shot.id) ?? shot.editVersion;
      try {
        const response = await (version
          ? replaceStoryboardAssetReferences(projectId, shot.id, references, version)
          : replaceStoryboardAssetReferences(projectId, shot.id, references));
        if (response.editVersion) {
          editVersions.set(shot.id, response.editVersion);
          if (active) callbacks.patchShot(shot.id, { editVersion: response.editVersion });
        }
        return response;
      } catch (error) {
        if (isEditConflict(error)) publish(shot.id, 'conflict');
        throw error;
      }
    });
  const replaceReferences = async (storyboard: StoryboardShot, references: StoryboardAssetReference[]) => {
    const previousReferences = storyboard.assetReferences || [];
    const displayFields = getReferenceDisplayFields(references);
    const applyReferences = (next: StoryboardAssetReference[], fields = displayFields) => {
      if (active) callbacks.patchShot(storyboard.id, { ...fields, assetReferences: next });
    };
    // The optimistic set is not yet a persisted binding for voice lookups.
    const pendingReferences = references.map(reference => ({ ...reference, id: undefined,
      clientKey: (reference as StoryboardAssetReference & { clientKey?: string }).clientKey
        || (reference.id ? String(reference.id) : undefined),
    }));
    applyReferences(pendingReferences);
    let saveState = referenceSaveStates.current.get(storyboard.id);
    if (!saveState) {
      saveState = { latestVersion: 0, pendingCount: 0,
        confirmedReferences: previousReferences, confirmedFields: {
          characters: storyboard.characters, scene: storyboard.scene, props: getStoryboardProps(storyboard),
        } };
      referenceSaveStates.current.set(storyboard.id, saveState);
    }
    const currentSaveState = saveState;
    const version = ++currentSaveState.latestVersion;
    currentSaveState.pendingCount += 1;
    try {
      const response = await saveReferences(storyboard, references.map((reference) => ({
        assetType: reference.assetType, assetId: reference.assetId, variantId: reference.variantId,
        referenceRole: reference.referenceRole, sortOrder: reference.sortOrder, sourceName: reference.sourceName,
      })));
      const savedReferences = preserveReferenceClientKeys(pendingReferences, response.data || references);
      currentSaveState.confirmedReferences = savedReferences;
      currentSaveState.confirmedFields = getReferenceDisplayFields(savedReferences);
      if (active && version === currentSaveState.latestVersion) {
        applyReferences(savedReferences, currentSaveState.confirmedFields);
        callbacks.message.success('素材引用已保存');
      }
    } catch (error) {
      if (active && version === currentSaveState.latestVersion) {
        applyReferences(currentSaveState.confirmedReferences, currentSaveState.confirmedFields);
        callbacks.message.error(isEditConflict(error) ? conflictMessage : '素材引用保存失败');
      }
    } finally {
      currentSaveState.pendingCount -= 1;
      if (!currentSaveState.pendingCount) referenceSaveStates.current.delete(storyboard.id);
    }
  };
  return {
    drafts, sources, loadDrafts, updateDraft, markSnapshotEdited, persist, saveFields, saveScript, replaceReferences, saveReferences,
    editVersionFor: (id: number) => editVersions.get(id),
    getStatus: (id: number): StoryboardSaveStatus => statuses.get(id) || 'idle',
    subscribeStatus: (id: number, notify: () => void) => {
      const subscriptions = listeners.get(id) || new Set<() => void>();
      subscriptions.add(notify); listeners.set(id, subscriptions);
      return () => { subscriptions.delete(notify); if (!subscriptions.size) listeners.delete(id); };
    },
    retry: async (id: number) => {
      if (!active) return;
      const shot = callbacks.readShot(id);
      if (!shot) return;
      const draft = drafts.get(id);
      await saveFields(shot, {
        ...queues.get(id)?.values,
        ...(draft ? {
          ...parseStoryboardScriptText(shot, draft.scriptText),
          videoPrompt: draft.videoPrompt, promptDocument: draft.promptDocument ?? undefined,
        } : {}),
      });
    },
    activate: () => { active = true; },
    dispose: () => { active = false; },
  };
}

export type StoryboardEditorController = ReturnType<typeof createStoryboardEditor>;

export default function useStoryboardEditorController(projectId: number, callbacks: Callbacks) {
  const scope = useMemo(() => ({ callbacks, active: true }), [projectId]);
  scope.callbacks = callbacks;
  const current = useRef(scope);
  current.current = scope;
  const isCurrent = () => current.current === scope && scope.active;
  const editor = useMemo(() => createStoryboardEditor(projectId, {
    readShot: (id) => isCurrent() ? scope.callbacks.readShot(id) : undefined,
    patchShot: (id, values) => { if (isCurrent()) scope.callbacks.patchShot(id, values); },
    refresh: () => isCurrent() ? scope.callbacks.refresh() : Promise.resolve(false),
    message: {
      success: (text) => { if (isCurrent()) scope.callbacks.message.success(text); },
      error: (text) => { if (isCurrent()) scope.callbacks.message.error(text); },
    },
  }), [projectId, scope]);
  useEffect(() => {
    scope.active = true;
    editor.activate();
    return () => { scope.active = false; editor.dispose(); };
  }, [editor, scope]);
  return editor;
}

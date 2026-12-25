import { type BoardLayout, canvasApi } from './canvas-api';

type Pending = { revision: number; data: BoardLayout };
let connection: Promise<IDBDatabase> | undefined;
function database() {
  connection ??= new Promise<IDBDatabase>((resolve, reject) => {
    const open = indexedDB.open('free-canvas-drafts', 1);
    open.onupgradeneeded = () => open.result.createObjectStore('pending');
    open.onsuccess = () => resolve(open.result);
    open.onerror = () => reject(open.error);
  });
  return connection;
}

async function cache(
  key: string,
  value?: Pending | null,
): Promise<Pending | undefined> {
  const db = await database();
  return new Promise((resolve, reject) => {
    const tx = db.transaction('pending', 'readwrite');
    const store = tx.objectStore('pending');
    const op =
      value === undefined
        ? store.get(key)
        : value
          ? store.put(value, key)
          : store.delete(key);
    tx.oncomplete = () => resolve(value === undefined ? op.result : undefined);
    tx.onabort = () => reject(tx.error);
  });
}

// Only an abandoned draft may be recovered by another editor.
function claim(key: string, signal: AbortSignal) {
  return new Promise<boolean>((resolve, reject) => {
    void navigator.locks
      .request(key, { ifAvailable: true }, (lock) => {
        if (!lock || signal.aborted) return resolve(false);
        resolve(true);
        return new Promise<void>((release) =>
          signal.addEventListener('abort', () => release(), { once: true }),
        );
      })
      .catch(reject);
  });
}

async function acquireDraft(prefix: string, signal: AbortSignal) {
  const key = `${prefix}:${crypto.randomUUID()}`;
  if (!navigator.locks) throw new Error('浏览器不支持跨窗口草稿保护');
  const db = await database();
  const keys = await new Promise<IDBValidKey[]>((resolve, reject) => {
    const request = db
      .transaction('pending')
      .objectStore('pending')
      .getAllKeys(IDBKeyRange.bound(`${prefix}:`, `${prefix}:\uffff`));
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
  for (const candidate of [...keys, key]) {
    signal.throwIfAborted();
    if (typeof candidate !== 'string' || !(await claim(candidate, signal)))
      continue;
    return candidate;
  }
  return key;
}

export async function canvasSave(
  id: number,
  scope: string,
  revision: number,
  signal: AbortSignal,
  status: (value: string) => void,
) {
  const prefix = `${scope}:${id}`;
  const key = await acquireDraft(prefix, signal).catch(() => undefined);
  let pending = key ? await cache(key) : undefined;
  let conflict = !!pending && pending.revision !== revision;
  let running: Promise<boolean> | undefined;
  let timer: ReturnType<typeof setTimeout>;
  let cached = Promise.resolve(!!pending);
  function remember() {
    if (!key) return;
    cached = cache(key, pending ?? null).then(
      () => true,
      () => false,
    );
  }
  async function drain() {
    while (pending && !signal.aborted && !conflict) {
      const current = pending;
      try {
        status('保存中…');
        revision = await canvasApi<number>(
          `/${id}/document`,
          'PUT',
          current,
          signal,
        );
        if (signal.aborted) return false;
        if (current === pending) pending = undefined;
        else pending.revision = revision;
        remember();
      } catch (error) {
        if (signal.aborted) return false;
        const code = (error as { response?: { status: number } }).response
          ?.status;
        conflict = code === 409;
        if (!conflict && (!code || code >= 500)) schedule(5000);
        const stored = await cached;
        if (signal.aborted) return false;
        status(
          conflict
            ? '版本冲突'
            : stored
              ? '保存失败，已暂存'
              : '保存失败，请勿关闭',
        );
        return false;
      }
    }
    status(conflict ? '版本冲突' : '已保存');
    return !pending;
  }
  function flush() {
    clearTimeout(timer);
    running ??= drain().finally(() => {
      running = undefined;
    });
    return running;
  }
  function schedule(ms: number) {
    clearTimeout(timer);
    timer = setTimeout(() => void flush(), ms);
  }
  function warn(e: BeforeUnloadEvent) {
    if (pending) {
      e.preventDefault();
      e.returnValue = true;
    }
  }
  if (!signal.aborted) {
    window.addEventListener('beforeunload', warn, { signal });
    window.addEventListener('online', flush, { signal });
    signal.addEventListener('abort', () => clearTimeout(timer), { once: true });
    if (pending && !conflict) schedule(500);
    status(conflict ? '版本冲突' : pending ? '恢复草稿中…' : '已保存');
  }
  return {
    flush,
    revision: () => revision,
    draft: () => pending?.data,
    discard: async (draft: BoardLayout | undefined) => {
      if (draft !== pending?.data || signal.aborted) return false;
      if (key) await cache(key, null);
      if (draft !== pending?.data || signal.aborted) return false;
      pending = undefined;
      return true;
    },
    change(data: BoardLayout) {
      if (signal.aborted) return;
      pending = {
        revision: pending?.revision ?? revision,
        data: JSON.parse(JSON.stringify(data)),
      };
      remember();
      if (!conflict) {
        status('保存中…');
        schedule(500);
      }
    },
  };
}

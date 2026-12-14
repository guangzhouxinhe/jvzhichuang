import { useEffect, useRef, useState } from 'react';

function read(key?: string) {
  if (!key) return;
  try {
    const value = JSON.parse(localStorage.getItem(key) || 'null');
    if (typeof value?.name === 'string' && typeof value?.text === 'string') {
      return { name: String(value.name), text: String(value.text) };
    }
  } catch {
    // Storage may be disabled in a private window.
  }
  return undefined;
}

export default function useStoryDraft(key?: string) {
  const [initial] = useState(() => read(key));
  const [text, setText] = useState(initial?.text ?? '');
  const [name, setName] = useState(initial?.name ?? '');
  const [status, setStatus] = useState(initial ? '已恢复本地草稿' : '');
  const saved = useRef(initial ?? { name: '', text: '' });
  const finished = useRef(false);
  const pending = useRef<(() => void) | undefined>(undefined);
  useEffect(() => () => pending.current?.(), []);
  useEffect(() => {
    pending.current = undefined;
    if (!key || finished.current) return;
    if (saved.current.name === name && saved.current.text === text) {
      setStatus(
        initial && initial.name === name && initial.text === text
          ? '已恢复本地草稿'
          : text || name
            ? '已保存到本机'
            : '',
      );
      return;
    }
    setStatus('保存中…');
    const save = () => {
      pending.current = undefined;
      if (finished.current) return;
      try {
        if (name || text)
          localStorage.setItem(key, JSON.stringify({ name, text }));
        else localStorage.removeItem(key);
        saved.current = { name, text };
        setStatus(name || text ? '已保存到本机' : '');
      } catch {
        setStatus('本机保存失败');
      }
    };
    pending.current = save;
    const timer = window.setTimeout(save, 450);
    window.addEventListener('pagehide', save);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener('pagehide', save);
    };
  }, [key, name, text, initial]);
  const clear = () => {
    finished.current = true;
    if (key) {
      try {
        localStorage.removeItem(key);
      } catch {
        /* Storage unavailable. */
      }
    }
  };
  return { name, setName, text, setText, status, clear };
}

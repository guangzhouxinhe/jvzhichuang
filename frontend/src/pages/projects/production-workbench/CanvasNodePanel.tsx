import { useLayoutEffect, useRef, type ReactNode } from 'react';

// The editor stays in screen space so that typing, menus and controls remain usable at any zoom.
export default function CanvasNodePanel({ id, children }: { id: string; children: ReactNode }) {
  const panel = useRef<HTMLElement>(null);
  useLayoutEffect(() => {
    const element = panel.current;
    if (!element) return;
    const workspace = element.closest('.toonflow-workbench');
    const selector = `.vue-flow__node[data-id="${CSS.escape(id)}"]`;
    let anchor = workspace?.querySelector(selector);
    let frame: number;
    const place = () => {
      if (!anchor?.isConnected) anchor = workspace?.querySelector(selector);
      const rect = anchor?.getBoundingClientRect();
      if (rect) {
        const { innerWidth: w, innerHeight: h } = window;
        const width = element.offsetWidth, height = element.offsetHeight;
        let x = (rect.left + rect.right - width) / 2;
        let y = rect.bottom + 16;
        if (y + height > h - 12) {
          if (rect.top - height > 124) y = rect.top - height - 84;
          else {
            if (rect.right + width + 24 <= w) x = rect.right + 12;
            else if (rect.left >= width + 24) x = rect.left - width - 12;
            y = h - height - 12;
          }
        }
        const transform = `translate(${Math.round(Math.max(12, Math.min(x, w - width - 12)))}px,${Math.round(Math.max(12,y))}px)`;
        if (element.style.transform !== transform) element.style.transform = transform;
      }
      frame = requestAnimationFrame(place);
    };
    place();
    return () => cancelAnimationFrame(frame);
  }, [id]);
  return <section ref={panel} className="canvas-node-panel" aria-label="节点生成设置">{children}</section>;
}

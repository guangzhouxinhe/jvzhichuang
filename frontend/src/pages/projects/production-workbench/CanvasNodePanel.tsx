import { useLayoutEffect, useRef, type ReactNode } from 'react';

// The editor stays in screen space so that typing, menus and controls remain usable at any zoom.
export default function CanvasNodePanel({ id, children }: { id: string; children: ReactNode }) {
  const panel = useRef<HTMLElement>(null);
  const position = useRef<{ x: number; y: number } | null>(null);
  const drag = useRef<{ pointerId: number; dx: number; dy: number } | null>(null);
  useLayoutEffect(() => {
    const element = panel.current;
    if (!element) return;
    position.current = null;
    drag.current = null;
    element.scrollTop = 0;
    const workspace = element.closest('.toonflow-workbench');
    const selector = `.vue-flow__node[data-id="${CSS.escape(id)}"]`;
    let anchor = workspace?.querySelector(selector);
    let frame: number;
    const place = () => {
      const manual = position.current;
      if (!manual && !anchor?.isConnected) anchor = workspace?.querySelector(selector);
      const rect = manual ? undefined : anchor?.getBoundingClientRect();
      if (manual || rect) {
        const { innerWidth: w, innerHeight: h } = window;
        const width = element.offsetWidth, height = element.offsetHeight;
        let x = rect ? (rect.left + rect.right - width) / 2 : manual?.x ?? 12;
        let y = rect ? rect.bottom + 16 : manual?.y ?? 12;
        if (rect && y + height > h - 12) {
          if (rect.top - height > 124) y = rect.top - height - 84;
          else {
            if (rect.right + width + 24 <= w) x = rect.right + 12;
            else if (rect.left >= width + 24) x = rect.left - width - 12;
            y = h - height - 12;
          }
        }
        x = Math.max(12, Math.min(x, w - width - 12));
        y = Math.max(12, Math.min(y, h - height - 12));
        const transform = `translate(${Math.round(x)}px,${Math.round(y)}px)`;
        if (element.style.transform !== transform) element.style.transform = transform;
      }
      frame = requestAnimationFrame(place);
    };
    place();
    return () => cancelAnimationFrame(frame);
  }, [id]);
  const endDrag = (event: { pointerId: number }) => {
    if (drag.current?.pointerId === event.pointerId) drag.current = null;
  };
  return (
    <section
      ref={panel}
      className="canvas-node-panel"
      aria-label="节点生成设置"
      onPointerDown={(event) => {
        const handle = event.target;
        if (event.button !== 0 || drag.current || !(handle instanceof HTMLElement) || !handle.matches('.canvas-panel-grip')) return;
        event.preventDefault();
        const rect = event.currentTarget.getBoundingClientRect();
        drag.current = { pointerId: event.pointerId, dx: event.clientX - rect.left, dy: event.clientY - rect.top };
        handle.setPointerCapture(event.pointerId);
      }}
      onPointerMove={(event) => {
        const active = drag.current;
        if (active?.pointerId !== event.pointerId) return;
        position.current = { x: event.clientX - active.dx, y: event.clientY - active.dy };
      }}
      onPointerUp={endDrag}
      onPointerCancel={endDrag}
      onLostPointerCapture={endDrag}
      onDoubleClick={(event) => {
        if (event.target instanceof HTMLElement && event.target.matches('.canvas-panel-grip')) position.current = null;
      }}
    >
      {children}
    </section>
  );
}

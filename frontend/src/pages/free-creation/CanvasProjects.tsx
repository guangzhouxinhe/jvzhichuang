import { AppstoreOutlined, PlusOutlined } from '@ant-design/icons';
import { Empty } from 'antd';
import { useEffect, useState } from 'react';
import styles from './canvas-projects.module.css';

type View = { drafts?: unknown[]; notes?: unknown[]; assets?: unknown[]; edges?: unknown[] };
export type BoardLayout = View & { chainLayout?: View };
type CanvasBoard = {
  name: string;
  layout?: BoardLayout;
  nodes?: { id: string; position: { x: number; y: number }; data: { video?: boolean; text?: string } }[];
  edges?: unknown[];
};

export const readBoards = (storageKey: string): CanvasBoard[] => {
  try {
    const value = JSON.parse(localStorage.getItem(storageKey) || 'null');
    return Array.isArray(value) && value.length ? value : [];
  } catch {
    return [];
  }
};

export function boardLayout(board: CanvasBoard): BoardLayout {
  if (board.layout) return board.layout;
  const drafts = board.nodes?.map(({ id, position, data }) => ({
    id, position, type: 'draft',
    data: { kind: data.video ? 'generate-video' : 'generate-image', prompt: data.text || '', ratio: '16:9' },
  }));
  return { chainLayout: { drafts, edges: board.edges } };
}

function nodeCount(board: CanvasBoard) {
  if (!board.layout) return board.nodes?.length || 0;
  return [board.layout, board.layout.chainLayout].reduce((count, view) =>
    count + (view?.drafts?.length || 0) + (view?.notes?.length || 0) + (view?.assets?.length || 0), 0);
}

export default function CanvasProjects({
  storageKey,
  onOpen,
}: {
  storageKey: string;
  onOpen: (index: number) => void;
}) {
  const [boards, setBoards] = useState<CanvasBoard[]>([]);

  useEffect(() => {
    setBoards(readBoards(storageKey));
  }, [storageKey]);

  const createBoard = () => {
    const next = [
      ...boards,
      {
        name: `未命名画布 ${boards.length + 1}`,
        nodes: [],
        edges: [],
      },
    ];
    localStorage.setItem(storageKey, JSON.stringify(next));
    setBoards(next);
    onOpen(next.length - 1);
  };

  return (
    <section className={styles.page} aria-label="画布项目">
      <header className={styles.header}>
        <div>
          <p className={styles.kicker}>
            <AppstoreOutlined aria-hidden="true" /> CANVAS SPACE
          </p>
          <h1>选择一个画布</h1>
          <p>独立于剧集项目的自由画布空间，内容只保存在当前浏览器。</p>
        </div>
        <button
          className={styles.projectLink}
          type="button"
          onClick={createBoard}
        >
          <PlusOutlined aria-hidden="true" /> 新建画布
        </button>
      </header>

      {boards.length ? (
        <div className={styles.grid}>
          {boards.map((board, index) => (
            <button
              key={board.name || 'canvas'}
              className={styles.card}
              type="button"
              onClick={() => onOpen(index)}
              aria-label={`进入${board.name}`}
            >
              <div className={styles.cover}>
                <span className={styles.canvasGlyph} aria-hidden="true">
                  {index + 1}
                </span>
                <span className={styles.status}>
                  {nodeCount(board)} 个节点
                </span>
                <span className={styles.enter}>打开画布</span>
              </div>
              <div className={styles.cardBody}>
                <strong>{board.name || `未命名画布 ${index + 1}`}</strong>
                <span>本地画布 · 最近可用</span>
              </div>
            </button>
          ))}
          <button
            className={`${styles.card} ${styles.createCard}`}
            type="button"
            onClick={createBoard}
          >
            <PlusOutlined aria-hidden="true" />
            <strong>新建画布</strong>
            <span>从一张空白画布开始</span>
          </button>
        </div>
      ) : (
        <div className={styles.state}>
          <Empty description="还没有自由画布">
            <button
              className={styles.projectLink}
              type="button"
              onClick={createBoard}
            >
              <PlusOutlined aria-hidden="true" /> 创建第一张画布
            </button>
          </Empty>
        </div>
      )}
    </section>
  );
}

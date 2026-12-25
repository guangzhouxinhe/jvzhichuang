import {
  AppstoreOutlined,
  EditOutlined,
  MoreOutlined,
  PlusOutlined,
} from '@ant-design/icons';
import {
  ModalForm,
  ProFormDatePicker,
  ProFormText,
  ProFormTextArea,
} from '@ant-design/pro-components';
import { useModel } from '@umijs/max';
import { App, Dropdown, Empty } from 'antd';
import dayjs from 'dayjs';
import { useEffect, useState } from 'react';
import {
  canvasApi,
  uploadAsset,
  type BoardFields,
  type CanvasBoard,
  type CanvasAsset,
} from './canvas-api';
import ProjectCoverPicker, {
  type ProjectCoverDraft,
} from '../projects/list/ProjectCoverPicker';
import styles from './canvas-projects.module.css';

export default function CanvasProjects({
  storageKey,
  onOpen,
}: {
  storageKey: string;
  onOpen: (id: number) => void;
}) {
  const [boards, setBoards] = useState<CanvasBoard[]>([]);
  const [board, setEditing] = useState<CanvasBoard>();
  const [trash, setTrash] = useState(false);
  const [refresh, reload] = useState(0);
  const [loading, setLoading] = useState(true);
  const [failed, setFailed] = useState(false);
  const [filter, setFilter] = useState('');
  const [order, setOrder] = useState('updated');
  const [cover, setCover] = useState<ProjectCoverDraft>({
    removed: false,
    ready: false,
  });
  const [saving, setSaving] = useState(false);
  const [legacy, setLegacy] = useState('');
  const [images, setImages] = useState<CanvasAsset[]>([]);
  useEffect(() => {
    if (!board) return;
    const abort = new AbortController();
    void canvasApi<CanvasAsset[]>('/assets', 'GET', undefined, abort.signal)
      .then((items) => {
        if (!abort.signal.aborted)
          setImages(items.filter((a) => a.kind === 'IMAGE'));
      })
      .catch(() => undefined);
    return () => abort.abort();
  }, [board?.id]);
  const { message } = App.useApp();
  const { initialState } = useModel('@@initialState');
  const owner = initialState?.currentUser?.name || '当前用户';
  useEffect(() => {
    const abort = new AbortController();
    setLoading(true);
    setFailed(false);
    void canvasApi<CanvasBoard[]>(
      `?trash=${trash}`,
      'GET',
      undefined,
      abort.signal,
    )
      .then(async (rows) => {
        if (abort.signal.aborted || !Array.isArray(rows)) throw new Error();
        try {
          setLegacy(
            /^free-canvas:\d+:\d+$/.test(storageKey) &&
              localStorage.getItem(storageKey)
              ? storageKey
              : '',
          );
        } catch {
          setLegacy('');
        }
        setBoards(rows);
        setLoading(false);
        await Promise.all(
          rows.map(async (item) => {
            if (!item.coverId) return;
            const url = await canvasApi<string>(
              `/assets/${item.coverId}`,
              'GET',
              undefined,
              abort.signal,
            ).catch(() => undefined);
            if (url && !abort.signal.aborted)
              setBoards((all) =>
                all.map((v) =>
                  v.id === item.id ? { ...v, coverUrl: url } : v,
                ),
              );
          }),
        );
      })
      .catch(() => {
        if (!abort.signal.aborted) {
          setFailed(true);
          setLoading(false);
        }
      });
    return () => abort.abort();
  }, [storageKey, trash, refresh]);

  const visible = boards.filter((b) =>
    b.name.toLowerCase().includes(filter.trim().toLowerCase()),
  );
  if (order === 'name')
    visible.sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'));
  if (order === 'created') visible.sort((a, b) => b.id - a.id);
  const createBoard = async () => {
    if (saving) return;
    setSaving(true);
    try {
      onOpen(
        await canvasApi<number>('', 'POST', {
          name: `未命名画布 ${boards.length + 1}`,
        }),
      );
    } catch {
      message.error('新建画布失败');
    } finally {
      setSaving(false);
    }
  };
  const manage = async (item: CanvasBoard, action: string) => {
    try {
      if (action === 'copy') await canvasApi(`/${item.id}/copy`, 'POST');
      else
        await canvasApi(
          `/${item.id}/trash?deleted=${!trash}&revision=${item.revision}`,
          'POST',
        );
      reload((n) => n + 1);
    } catch {
      message.error('操作失败，请刷新后重试');
    }
  };

  const saveProject = async ({
    name,
    description,
    startDate,
    endDate,
  }: BoardFields) => {
    if (!board || saving) return false;
    if (startDate && endDate && startDate > endDate) {
      message.error('结束时间不能早于开始时间');
      return false;
    }
    setSaving(true);
    try {
      const coverId = cover.file
        ? await uploadAsset(board.id, cover.file, 'IMAGE')
        : cover.removed
          ? null
          : board.coverId;
      await canvasApi(`/${board.id}`, 'PUT', {
        revision: board.revision,
        coverId,
        name: name.trim(),
        description: description?.trim(),
        startDate,
        endDate,
      });
      reload((n) => n + 1);
      return true;
    } catch {
      message.error('项目保存失败，请检查封面或刷新后重试');
      return false;
    } finally {
      setSaving(false);
    }
  };

  return (
    <section className={styles.page} aria-label="画布项目">
      <header className={styles.header}>
        <div>
          <p className={styles.kicker}>
            <AppstoreOutlined aria-hidden="true" /> CANVAS SPACE
          </p>
          <h1>{trash ? '回收站' : '我的画布'}</h1>
        </div>
        <div className={styles.actions}>
          {legacy === storageKey && legacy && (
            <button
              type="button"
              className={styles.projectLink}
              onClick={() => {
                if (
                  !window.confirm(
                    '仅清除当前账号在本浏览器的旧测试画布？此操作无法撤销。',
                  )
                )
                  return;
                try {
                  localStorage.removeItem(legacy);
                  localStorage.removeItem(`${legacy}-index`);
                  setLegacy('');
                } catch {
                  message.error('浏览器不允许清理本地数据');
                }
              }}
            >
              清除旧测试画布
            </button>
          )}
          <input
            type="search"
            aria-label="搜索画布"
            placeholder="搜索画布"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
          />
          <select
            aria-label="画布排序"
            value={order}
            onChange={(e) => setOrder(e.target.value)}
          >
            <option value="updated">最近编辑</option>
            <option value="created">创建时间</option>
            <option value="name">名称</option>
          </select>
          <button
            className={styles.projectLink}
            type="button"
            onClick={() => {
              setTrash(!trash);
              setFilter('');
            }}
          >
            {trash ? '返回画布' : '回收站'}
          </button>
          {!trash && (
            <button
              disabled={saving || loading || failed}
              className={styles.projectLink}
              type="button"
              onClick={createBoard}
            >
              <PlusOutlined aria-hidden="true" /> 新建画布
            </button>
          )}
        </div>
      </header>

      {loading ? (
        <div className={styles.state}>正在加载画布…</div>
      ) : failed ? (
        <div className={styles.state}>
          <button
            className={styles.projectLink}
            type="button"
            onClick={() => reload((n) => n + 1)}
          >
            加载失败，重试
          </button>
        </div>
      ) : visible.length ? (
        <div className={styles.grid}>
          {visible.map((board, index) => (
            <article key={board.id} className={styles.card}>
              <button
                className={styles.entry}
                type="button"
                onClick={() =>
                  trash ? void manage(board, 'restore') : onOpen(board.id)
                }
                aria-label={`${trash ? '恢复' : '进入'}${board.name}`}
              >
                <div className={styles.cover}>
                  {board.coverUrl ? (
                    <img src={board.coverUrl} alt={`${board.name}封面`} />
                  ) : (
                    <span className={styles.canvasGlyph} aria-hidden="true">
                      {index + 1}
                    </span>
                  )}
                  <span className={styles.status}>
                    {board.nodeCount} 个节点
                  </span>
                  <span className={styles.enter}>
                    {trash ? '恢复画布' : '打开画布'}
                  </span>
                </div>
                <div className={styles.cardBody}>
                  <strong title={board.name}>
                    {board.name || `未命名画布 ${index + 1}`}
                  </strong>
                  <div className={styles.metadata}>
                    <span>{owner}</span>
                    <span>
                      {trash ? '删除于' : '更新于'}{' '}
                      {dayjs(trash ? board.deletedAt : board.updatedAt).format(
                        'YYYY-MM-DD',
                      )}
                    </span>
                  </div>
                </div>
              </button>
              {!trash && (
                <Dropdown
                  trigger={['click']}
                  placement="bottomRight"
                  menu={{
                    items: [
                      { key: 'edit', icon: <EditOutlined />, label: '编辑' },
                      { key: 'open', label: '打开画布' },
                      { key: 'copy', label: '创建副本' },
                      { key: 'trash', label: '移入回收站', danger: true },
                    ],
                    onClick: ({ key }) => {
                      if (key === 'open') return onOpen(board.id);
                      if (key !== 'edit') return void manage(board, key);
                      setCover({ removed: false, ready: false });
                      setEditing(board);
                    },
                  }}
                >
                  <button
                    type="button"
                    className={styles.more}
                    title="更多操作"
                    aria-label={`${board.name}更多操作`}
                  >
                    <MoreOutlined />
                  </button>
                </Dropdown>
              )}
            </article>
          ))}
          {!trash && (
            <button
              className={`${styles.card} ${styles.createCard}`}
              type="button"
              onClick={createBoard}
            >
              <PlusOutlined aria-hidden="true" />
              <strong>新建画布</strong>
              <span>从一张空白画布开始</span>
            </button>
          )}
        </div>
      ) : (
        <div className={styles.state}>
          <Empty
            description={
              filter
                ? '没有匹配的画布'
                : trash
                  ? '回收站为空'
                  : '还没有自由画布'
            }
          >
            {!trash && !filter && (
              <button
                className={styles.projectLink}
                type="button"
                onClick={createBoard}
              >
                <PlusOutlined aria-hidden="true" /> 创建第一张画布
              </button>
            )}
          </Empty>
        </div>
      )}
      {board && (
        <ModalForm<BoardFields>
          title="编辑项目"
          open
          width={680}
          initialValues={{
            name: board.name,
            description: board.description,
            startDate: board.startDate,
            endDate: board.endDate,
          }}
          modalProps={{
            centered: true,
            closable: !saving,
            keyboard: !saving,
            maskClosable: !saving,
            styles: {
              body: { maxHeight: 'calc(100dvh - 180px)', overflowY: 'auto' },
            },
          }}
          submitter={{
            resetButtonProps: { disabled: saving },
            submitButtonProps: {
              disabled: saving || (!!cover.file && !cover.ready),
            },
          }}
          onOpenChange={(open) => {
            if (!open) setEditing(undefined);
          }}
          onFinish={saveProject}
        >
          <ProFormText
            name="name"
            label="项目名称"
            rules={[
              { required: true, whitespace: true, message: '请输入项目名称' },
            ]}
          />
          <ProFormText label="负责人" disabled fieldProps={{ value: owner }} />
          <ProFormTextArea name="description" label="项目描述" />
          <ProjectCoverPicker
            project={{ coverUrl: board.coverUrl, coverStatus: 'READY' }}
            value={cover}
            onChange={setCover}
            disabled={saving}
          />
          {images.length > 0 && (
            <select
              aria-label="从素材库选择封面"
              disabled={saving}
              value={cover.file || cover.removed ? '' : (board.coverId ?? '')}
              onChange={async (e) => {
                const coverId = Number(e.target.value);
                if (!coverId) return;
                setSaving(true);
                try {
                  const coverUrl = await canvasApi<string>(
                    `/assets/${coverId}`,
                  );
                  setEditing({ ...board, coverId, coverUrl });
                  setCover({ removed: false, ready: true });
                } catch {
                  message.error('封面读取失败');
                } finally {
                  setSaving(false);
                }
              }}
            >
              <option value="" disabled>
                从素材库选择封面
              </option>
              {images.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.name} · #{a.id}
                </option>
              ))}
            </select>
          )}
          <div className={styles.dates}>
            <ProFormDatePicker name="startDate" label="开始时间" />
            <ProFormDatePicker name="endDate" label="结束时间" />
          </div>
        </ModalForm>
      )}
    </section>
  );
}

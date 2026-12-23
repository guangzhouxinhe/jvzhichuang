import {
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  SearchOutlined,
} from '@ant-design/icons';
import { useModel } from '@umijs/max';
import {
  App,
  Button,
  Dropdown,
  Empty,
  Input,
  Modal,
  Popover,
  Spin,
  Tabs,
} from 'antd';
import { useEffect, useRef, useState } from 'react';
import LazyMediaImage from '@/components/LazyMediaImage';
import styles from '@/pages/short-drama-creation/index.module.css';
import usePlatformStyleGallery from '@/pages/short-drama-creation/usePlatformStyleGallery';
import {
  type PublicStyle,
  queryStyleCategories,
} from '@/pages/style-library/service';
import css from './index.module.css';
import StyleEditor from './StyleEditor';
import { getStyleRules, type Rules, removeStyle } from './service';

export type ArtStyleSelection = {
  visualStyleVersion?: 'V1' | 'V2';
  visualStyleCode?: string;
  visualStyle?: string;
};

export default function ProjectArtStylePicker({
  value,
  onChange,
  open,
  onClose,
}: {
  value: ArtStyleSelection;
  onChange: (selection: ArtStyleSelection, style?: PublicStyle) => void;
  open?: boolean;
  onClose?: () => void;
}) {
  const { initialState } = useModel('@@initialState');
  const bootstrap = initialState?.bootstrap;
  const admin =
    bootstrap?.platform?.roles?.includes('PLATFORM_ADMIN') &&
    !bootstrap.session?.impersonation;
  const { message, modal } = App.useApp();
  const [visible, setVisible] = useState(false);
  const active = open ?? visible;
  const [search, setSearch] = useState('');
  const [categories, setCategories] = useState<string[]>([]);
  const [editing, setEditing] = useState<(PublicStyle & Rules) | 'new'>();
  const [selected, setSelected] = useState<PublicStyle>();
  const initial = useRef(true);
  const gallery = usePlatformStyleGallery(active);
  const { category, changeCategory, setKeyword } = gallery;
  const current =
    selected?.externalId === value.visualStyleCode
      ? selected
      : gallery.gallery.find(
          (item) => item.externalId === value.visualStyleCode,
        );
  function choose(style?: PublicStyle) {
    setSelected(style);
    onChange(
      {
        visualStyleVersion: 'V2',
        visualStyleCode: style?.externalId || '',
        visualStyle: style?.name || '',
      },
      style,
    );
  }
  useEffect(() => {
    if (open !== undefined && initial.current && gallery.gallery.length) {
      initial.current = false;
      if (!value.visualStyle && category === '全部' && !search)
        choose(gallery.gallery[0]);
    }
  }, [gallery.gallery]);
  useEffect(() => {
    const timer = setTimeout(() => setKeyword(search.trim()), 250);
    return () => clearTimeout(timer);
  }, [search, setKeyword]);
  useEffect(() => {
    let live = true;
    queryStyleCategories()
      .then((r) => {
        if (live) setCategories(r.data || []);
      })
      .catch(() => {
        if (live) setCategories([]);
      });
    return () => {
      live = false;
    };
  }, [editing, active, gallery.revision]);
  function refresh(next: string) {
    setSearch('');
    setKeyword('');
    changeCategory(next);
    gallery.refresh();
  }
  async function manage(style: PublicStyle, action: string) {
    try {
      const { data } = await getStyleRules(style.externalId);
      if (action === 'edit') {
        setEditing({ ...style, ...data });
        return;
      }
      modal.confirm({
        title: `删除「${style.name}」？`,
        okText: '删除风格',
        cancelText: '取消',
        okButtonProps: { danger: true },
        content: (
          <>
            <img
              src={style.imageUrl}
              alt={style.name}
              style={{ width: '100%', maxHeight: 180, objectFit: 'contain' }}
            />
            <p>
              已有 {data.projectCount}{' '}
              个项目使用该风格。删除后新项目不可选，已有项目保留原画风。
            </p>
          </>
        ),
        onOk: async () => {
          const result = await removeStyle(style.externalId);
          if (!result.success) throw new Error(result.errorMessage);
          if (
            value.visualStyleCode === style.externalId &&
            (open !== undefined || selected)
          )
            choose();
          refresh('全部');
        },
      });
    } catch {
      message.error('无法读取风格，请刷新重试');
    }
  }
  function card(style: PublicStyle, featured = false) {
    const pressed = style.externalId === value.visualStyleCode;
    const tile = (
      <button
        type="button"
        className={
          featured
            ? styles.selectedStyleCard
            : pressed
              ? styles.styleCardActive
              : styles.styleCard
        }
        aria-label={style.name}
        aria-pressed={featured ? undefined : pressed}
        onClick={() => choose(style)}
      >
        <LazyMediaImage
          native
          height="100%"
          alt={style.name}
          src={style.imageUrl}
        />
        <span>{style.name}</span>
      </button>
    );
    const preview = (
      <Popover
        key={style.id}
        mouseEnterDelay={0.55}
        content={
          <img
            className={css.preview}
            src={style.imageUrl}
            alt={`${style.name}预览`}
          />
        }
      >
        {tile}
      </Popover>
    );
    return admin ? (
      <Dropdown
        key={style.id}
        trigger={['contextMenu']}
        menu={{
          items: [
            { key: 'edit', label: '修改风格', icon: <EditOutlined /> },
            {
              key: 'delete',
              label: '删除风格',
              danger: true,
              icon: <DeleteOutlined />,
            },
          ],
          onClick: ({ key }) => void manage(style, key),
        }}
      >
        {preview}
      </Dropdown>
    ) : (
      preview
    );
  }
  const close = () => (onClose ? onClose() : setVisible(false));
  return (
    <>
      {open === undefined && (
        <Button aria-label="选择画风" onClick={() => setVisible(true)}>
          {value.visualStyle || '选择画风'}
        </Button>
      )}
      <Modal
        forceRender
        open={active}
        onCancel={close}
        width={1040}
        centered
        title={
          <div className={css.header}>
            <strong>选择画风</strong>
            <Input
              aria-label="搜索画风"
              placeholder="搜索画风"
              prefix={<SearchOutlined />}
              allowClear
              style={{ width: 240 }}
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
            {admin && (
              <Button icon={<PlusOutlined />} onClick={() => setEditing('new')}>
                新增风格
              </Button>
            )}
          </div>
        }
        styles={{ body: { height: '68vh', overflowY: 'auto' } }}
        footer={
          <Button type="primary" onClick={close}>
            完成选择
          </Button>
        }
      >
        <div className={css.selection}>
          {current && card(current, true)}
          <div>
            已选风格
            {!current && <strong>：{value.visualStyle || '未选择'}</strong>}
            {current && (
              <p>
                {current.category} · {current.description}
              </p>
            )}
          </div>
        </div>
        <strong>平台风格</strong>
        <Tabs
          activeKey={category}
          onChange={changeCategory}
          animated={false}
          items={['全部', ...categories].map((key) => ({ key, label: key }))}
        />
        <div className={styles.styleStrip} aria-busy={gallery.loading}>
          {gallery.gallery.map((item) => card(item))}
        </div>
        <section
          ref={gallery.bottomRef}
          className={styles.styleLoadMore}
          aria-label="风格加载状态"
          aria-live="polite"
        >
          {gallery.loading ? (
            <>
              <Spin size="small" /> 正在加载风格...
            </>
          ) : gallery.error ? (
            <div role="alert">
              风格加载失败 <Button onClick={gallery.retry}>重试加载风格</Button>
            </div>
          ) : gallery.hasMore ? (
            <Button onClick={gallery.loadMore}>加载更多风格</Button>
          ) : gallery.gallery.length ? (
            '已展示全部风格'
          ) : (
            <Empty
              description={search ? '未找到匹配画风' : '当前分类暂无平台风格'}
              image={Empty.PRESENTED_IMAGE_SIMPLE}
            />
          )}
        </section>
      </Modal>
      {admin && editing && (
        <StyleEditor
          item={editing === 'new' ? undefined : editing}
          categories={categories}
          category={category}
          onCancel={() => setEditing(undefined)}
          onSaved={(item) => {
            if (
              editing === 'new' ||
              (editing.externalId === value.visualStyleCode &&
                (open !== undefined || selected))
            )
              choose(item);
            setEditing(undefined);
            refresh(item.category);
          }}
        />
      )}
    </>
  );
}

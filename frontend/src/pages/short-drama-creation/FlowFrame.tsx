import { history, useAccess } from '@umijs/max';
import { App, ConfigProvider, Modal, theme } from 'antd';
import { type ReactNode, useEffect, useRef, useState } from 'react';
import type { AppInitialState } from '@/app';
import SidebarAccount from '@/components/SidebarAccount';
import DownloadCenterEntry from '@/components/SidebarAccount/DownloadCenterEntry';
import MessageCenterEntry from '@/components/SidebarAccount/MessageCenterEntry';
import TeamSwitcher from '@/components/TeamSwitcher';
import { brand } from './examples';
import FlowIcon from './FlowIcon';
import { attachTide } from './tide';
import './flow.css';

type Props = {
  state: AppInitialState;
  onChange: (id: number) => Promise<void>;
  children: ReactNode;
};

function Navigation({
  onNavigate,
  expand,
}: {
  onNavigate: () => void;
  expand: () => void;
}) {
  const a = useAccess();
  const [opened, setOpened] = useState<string[]>([]);
  const groups = [
    {
      title: '创作',
      links: [
        [
          a.canUseShortDramaCreation,
          '短剧创作',
          '/short-drama-creation',
          'drama',
        ],
        [a.canUseFreeCreation, '自由创作', '/free-creation', 'free'],
        [
          a.canUseVideoScriptDecomposition,
          '视频拆剧',
          '/video-script-decomposition',
          'video',
        ],
        [a.canViewScriptReview, '剧本审核', '/script-review-library', 'review'],
      ],
    },
    {
      title: '我的',
      links: [
        [a.canViewProjects, '项目列表', '/projects/list', 'projects'],
        [a.canViewAssetLibrary, '资产库', '/asset-library', 'assets'],
        [a.canViewProductionTasks, '任务中心', '/tasks', 'tasks'],
      ],
    },
    {
      title: '管理',
      icon: 'admin',
      links: [
        [a.canViewDramas, '剧集管理', '/drama-library'],
        [a.canViewTeamManagement, '团队管理', '/team/my'],
        [
          a.canViewAiManagement,
          '管理后台',
          '/ai-service-management/model-management',
        ],
      ],
    },
    {
      title: '商业',
      icon: 'business',
      links: [
        [
          a.canViewCommercialPackages,
          '套餐管理',
          '/commercial-management/packages',
        ],
        [
          a.canViewCommercialOrders,
          '订单管理',
          '/commercial-management/orders',
        ],
        [
          a.canViewPlatformTenants,
          '租户管理',
          '/commercial-management/tenants',
        ],
        [a.canViewModelBilling, 'AI运维', '/ai-service-management/operations'],
      ],
    },
  ] as const;
  return (
    <nav aria-label="工作台导航">
      {groups.map((group) => {
        const { title, links } = group;
        const icon = 'icon' in group ? group.icon : undefined;
        const open = opened.includes(title);
        if (!links.some(([allowed]) => allowed)) return null;
        return (
          <div key={title}>
            {icon ? (
              <>
                {icon === 'admin' && <hr />}
                <button
                  type="button"
                  className="group"
                  title={title}
                  aria-expanded={open}
                  onClick={() => {
                    expand();
                    setOpened(
                      open
                        ? opened.filter((t) => t !== title)
                        : [...opened, title],
                    );
                  }}
                >
                  <FlowIcon name={icon} />
                  <span>{title}</span>
                  <FlowIcon name="down" />
                </button>
              </>
            ) : (
              <div className="caption">{title}</div>
            )}
            <div className={icon ? 'children' : ''} hidden={!!icon && !open}>
              {links.map(([allowed, label, path, glyph]) => {
                if (!allowed) return null;
                const active = path === '/short-drama-creation';
                return (
                  <button
                    type="button"
                    key={path}
                    title={label}
                    className={active ? 'active' : ''}
                    aria-current={active ? 'page' : undefined}
                    onClick={() => {
                      onNavigate();
                      if (active)
                        document
                          .querySelector<HTMLTextAreaElement>(
                            '.story-flow textarea',
                          )
                          ?.focus();
                      else history.push(path);
                    }}
                  >
                    {glyph && <FlowIcon name={glyph} />}
                    <span>{label}</span>
                  </button>
                );
              })}
            </div>
          </div>
        );
      })}
    </nav>
  );
}

export default function FlowFrame({ state, onChange, children }: Props) {
  const [small, setSmall] = useState(
    () => matchMedia('(max-width:860px)').matches,
  );
  const [toggled, setToggled] = useState(false);
  const [help, setHelp] = useState(false);
  const [playing, setPlaying] = useState(
    () => !matchMedia('(prefers-reduced-motion: reduce)').matches,
  );
  const canvas = useRef<HTMLCanvasElement>(null);
  const tide = useRef<ReturnType<typeof attachTide>>(undefined);
  useEffect(() => {
    const narrow = matchMedia('(max-width:860px)');
    const reduced = matchMedia('(prefers-reduced-motion: reduce)');
    const resize = () => {
      setSmall(narrow.matches);
      setToggled(false);
    };
    const motion = () => setPlaying(!reduced.matches);
    const handleEscape = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && narrow.matches) setToggled(false);
    };
    narrow.addEventListener('change', resize);
    reduced.addEventListener('change', motion);
    document.addEventListener('keydown', handleEscape);
    if (canvas.current) tide.current = attachTide(canvas.current);
    return () => {
      narrow.removeEventListener('change', resize);
      reduced.removeEventListener('change', motion);
      document.removeEventListener('keydown', handleEscape);
      tide.current?.dispose();
    };
  }, []);
  useEffect(() => tide.current?.play(playing), [playing]);
  const motionLabel = playing ? '暂停背景动效' : '播放背景动效';
  return (
    <ConfigProvider
      theme={{
        algorithm: theme.darkAlgorithm,
        token: {
          colorPrimary: '#50e3dc',
          colorBgContainer: '#111b25',
          colorBgElevated: '#161f29',
          colorText: '#edf4fa',
          colorTextSecondary: '#9eafbf',
          colorPrimaryText: '#7bf8df',
          colorTextLightSolid: '#06252b',
          borderRadius: 8,
        },
      }}
    >
      <App>
        <div
          className={`story-flow ${toggled ? (small ? 'drawer' : 'compact') : ''}`}
        >
          {small && toggled && (
            <div className="shade" onClick={() => setToggled(false)} />
          )}
          <aside className="side" inert={small && !toggled}>
            <div className="brand">
              <img src={brand} alt="" />
              <span>剧智创</span>
            </div>
            <TeamSwitcher
              currentTenantId={state.currentTenantId}
              tenants={state.tenants}
              onChange={onChange}
            />
            <Navigation
              onNavigate={() => setToggled(false)}
              expand={() => setToggled(small)}
            />
            <div className="account">
              <SidebarAccount
                hideUtilities
                currentUser={state.currentUser}
                currentTenantId={state.currentTenantId}
              />
            </div>
          </aside>
          <main className="story-main">
            <div className="land" aria-hidden="true">
              <div className={playing ? 'still running' : 'still'} />
              <canvas ref={canvas} />
            </div>
            <header className="top">
              <div className="crumbs">
                <button
                  type="button"
                  className="square"
                  title="切换侧栏"
                  aria-label="切换侧栏"
                  aria-expanded={small ? toggled : !toggled}
                  onClick={() => setToggled(!toggled)}
                >
                  <FlowIcon name="menu" />
                </button>
                <span>创作</span>
                <FlowIcon name="right" />
                <b>短剧创作</b>
              </div>
              <div className="utilities">
                <button
                  type="button"
                  className="square"
                  aria-label={motionLabel}
                  title={motionLabel}
                  onClick={() => setPlaying(!playing)}
                >
                  <FlowIcon name={playing ? 'pause' : 'play'} />
                </button>
                <button
                  type="button"
                  className="small"
                  aria-label="帮助中心"
                  title="帮助中心"
                  onClick={() => setHelp(true)}
                >
                  <FlowIcon name="help" />
                  <span>帮助中心</span>
                </button>
                <span className="sep" />
                <DownloadCenterEntry />
                <MessageCenterEntry />
              </div>
            </header>
            {children}
          </main>
        </div>
        <Modal
          title="帮助中心"
          open={help}
          onCancel={() => setHelp(false)}
          footer={null}
        >
          <p>
            输入故事名称和正文，或拖入 TXT、MD、DOCX 文件，正文最多 200,000
            字。也可以从审核剧本中引用已保存的版本。
          </p>
          <p>
            选择画风、比例和创作设置后，点击「开始创作」进入项目。标题和正文会自动保存在这台设备的当前浏览器中。
          </p>
        </Modal>
      </App>
    </ConfigProvider>
  );
}

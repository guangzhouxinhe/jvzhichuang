import { history, useAccess } from '@umijs/max';
import { type ReactNode, useEffect, useRef, useState } from 'react';
import type { AppInitialState } from '@/app';
import SidebarAccount from '@/components/SidebarAccount';
import DownloadCenterEntry from '@/components/SidebarAccount/DownloadCenterEntry';
import MessageCenterEntry from '@/components/SidebarAccount/MessageCenterEntry';
import TeamSwitcher from '@/components/TeamSwitcher';
import FlowIcon from './FlowIcon';
import { attachTide } from './tide';
import './flow.css';

type Props = {
  pathname: string;
  state: AppInitialState;
  onChange: (id: number) => Promise<void>;
  children: ReactNode;
};

function useNavigation(pathname: string, noTeams: boolean) {
  const a = useAccess();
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
        [a.canUseVideoScriptDecomposition, '爆款复刻', '/viral-recreation', 'spark'],
        [a.canViewScriptReview, '剧本审核', '/script-review-library', 'review'],
      ],
    },
    {
      title: '我的',
      links: [
        [a.canViewProjects, '项目列表', '/projects/list', 'projects'],
        [a.canViewAssetLibrary, '资产库', '/asset-library', 'assets'],
        [a.canViewAssetLibrary, '产品库', '/product-library', 'ratio'],
        [a.canViewProductionTasks, '任务中心', '/tasks', 'tasks'],
      ],
    },
    {
      title: '管理',
      icon: 'admin',
      links: [
        [a.canViewDramas, '剧集管理', '/drama-library'],
        [
          a.canViewTeamManagement,
          noTeams ? '开始使用' : '团队管理',
          '/team/my',
        ],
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
  const activePath = pathname.startsWith('/script-review/')
    ? '/script-review-library'
    : pathname.startsWith('/team/')
      ? '/team/my'
      : pathname.replace(/\/$/, '');
  const matches = (path: string) =>
    activePath === path || activePath.startsWith(`${path}/`);
  const group = groups.find((g) => g.links.some(([, , path]) => matches(path)));
  const label =
    group?.links.find(([, , path]) => matches(path))?.[1] ??
    (
      {
        '/downloads': '下载中心',
        '/messages': '消息中心',
        '/system-audio': '系统音频',
        '/style-library': '画风库',
        '/operations': '运营管理',
      } as Record<string, string>
    )[activePath] ??
    '工作台';
  return { groups, matches, title: group?.title ?? '我的', label };
}

function Navigation({
  onNavigate,
  expand,
  navigation,
}: {
  onNavigate: () => void;
  expand: () => void;
  navigation: ReturnType<typeof useNavigation>;
}) {
  const { groups, matches } = navigation;
  const [opened, setOpened] = useState<string[]>([navigation.title]);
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
                const active = matches(path);
                return (
                  <button
                    type="button"
                    key={path}
                    title={label}
                    className={active ? 'active' : ''}
                    aria-current={active ? 'page' : undefined}
                    onClick={() => {
                      onNavigate();
                      if (history.location.pathname !== path)
                        history.push(path);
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

export default function FlowFrame({
  state,
  onChange,
  children,
  pathname,
}: Props) {
  const navigation = useNavigation(pathname, state.tenants?.length === 0);
  const creation = pathname.replace(/\/$/, '') === '/short-drama-creation';
  const [small, setSmall] = useState(
    () => matchMedia('(max-width:860px)').matches,
  );
  const [toggled, setToggled] = useState(false);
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
    if (creation && canvas.current) tide.current = attachTide(canvas.current);
    return () => {
      narrow.removeEventListener('change', resize);
      reduced.removeEventListener('change', motion);
      document.removeEventListener('keydown', handleEscape);
      tide.current?.dispose();
      tide.current = undefined;
    };
  }, [creation]);
  useEffect(() => tide.current?.play(playing && creation), [playing, creation]);
  return (
    <div
      className={`story-flow ${creation ? 'story-home' : 'flow-shell'} ${toggled ? (small ? 'drawer' : 'compact') : ''}`}
    >
      {small && toggled && (
        <div className="shade" onClick={() => setToggled(false)} />
      )}
      <aside className="side" inert={small && !toggled}>
        <div className="brand">
          <img src="/juxiaozhu-mark.png" alt="" />
          <span>剧小助</span>
        </div>
        <TeamSwitcher
          currentTenantId={state.currentTenantId}
          tenants={state.tenants}
          onChange={onChange}
        />
        <Navigation
          key={navigation.title}
          navigation={navigation}
          onNavigate={() => {
            if (small) setToggled(false);
          }}
          expand={() => setToggled(small)}
        />
        <div className="account">
          <SidebarAccount
            hideUtilities
            currentUser={state.currentUser}
            currentTenantId={state.selectedTenant?.membership === null ? undefined : state.currentTenantId}
          />
        </div>
      </aside>
      <main className="story-main">
        <div className="land" aria-hidden="true">
          <div className={playing && creation ? 'still running' : 'still'} />
          {creation && <canvas ref={canvas} />}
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
            <span>{navigation.title}</span>
            <FlowIcon name="right" />
            <b>{navigation.label}</b>
          </div>
          <div className="utilities">
            <DownloadCenterEntry />
            <MessageCenterEntry />
          </div>
        </header>
        {creation ? (
          children
        ) : (
          <div className="flow-content" data-page={pathname.split('/')[1]}>
            {children}
          </div>
        )}
      </main>
    </div>
  );
}

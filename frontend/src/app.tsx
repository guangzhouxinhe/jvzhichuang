import type { Settings as LayoutSettings } from '@ant-design/pro-components';
import type { RequestConfig, RunTimeLayoutConfig } from '@umijs/max';
import { history, Link } from '@umijs/max';
import { App as AntdApp, ConfigProvider } from 'antd';
import { flowTheme } from './flowTheme';
import './flow-theme.css';
import dayjs from 'dayjs';
import relativeTime from 'dayjs/plugin/relativeTime';
import React from 'react';
import SystemMonitoring from '@/components/SystemMonitoring';
import ImpersonationBanner from '@/components/ImpersonationBanner';
import { PointEstimateProvider } from '@/services/point-estimate';

// Initialize dayjs plugins globally
dayjs.extend(relativeTime);

import { ErrorBoundary, Footer, OfflineBanner, SidebarAccount, TeamSwitcher } from '@/components';
import {
  getCurrentTenantId,
  queryAuthBootstrap,
  setCurrentTenantId,
} from '@/services/account-team/auth';
import { toBootstrapState } from '@/services/account-team/bootstrap';
import type {
  AuthBootstrap,
  LayoutCurrentUser,
  SelectedTenantAccess,
  TenantSummary,
} from '@/services/account-team/types';
import defaultSettings from '../config/defaultSettings';
import { errorConfig } from './requestErrorConfig';

const loginPath = '/user/login';
const FlowFrame = React.lazy(() => import('@/pages/short-drama-creation/FlowFrame'));
const publicPaths = [loginPath, '/user/register', '/user/register-result', '/docs/user-agreement'];
const isPublicPath = (pathname: string) =>
  publicPaths.some(
    (path) => pathname === path || pathname === `${path}/`,
  );

export type AppInitialState = {
  settings?: Partial<LayoutSettings>;
  currentUser?: LayoutCurrentUser;
  currentTenantId?: number;
  tenants?: TenantSummary[];
  selectedTenant?: SelectedTenantAccess | null;
  tenantPermissions?: string[];
  platformPermissions?: string[];
  bootstrap?: AuthBootstrap;
  loading?: boolean;
  fetchUserInfo?: () => Promise<LayoutCurrentUser | undefined>;
};

/**
 * @see https://umijs.org/docs/api/runtime-config#getinitialstate
 * */
export async function getInitialState(): Promise<AppInitialState> {
  const fetchUserInfo = async () => {
    try {
      const response = await queryAuthBootstrap(getCurrentTenantId(), {
        skipErrorHandler: true,
      });
      return toBootstrapState(response.data).currentUser;
    } catch (_error) {
      const { pathname, search, hash } = history.location;
      history.replace(
        `${loginPath}?redirect=${encodeURIComponent(pathname + search + hash)}`,
      );
    }
    return undefined;
  };
  const { location } = history;
  if (!isPublicPath(location.pathname)) {
    try {
      const response = await queryAuthBootstrap(getCurrentTenantId(), {
        skipErrorHandler: true,
      });
      return {
        ...toBootstrapState(response.data),
        fetchUserInfo,
        settings: defaultSettings as Partial<LayoutSettings>,
      };
    } catch (_error) {
      const { pathname, search, hash } = history.location;
      history.replace(
        `${loginPath}?redirect=${encodeURIComponent(pathname + search + hash)}`,
      );
    }
    return {
      fetchUserInfo,
      settings: defaultSettings as Partial<LayoutSettings>,
    };
  }
  return {
    fetchUserInfo,
    settings: defaultSettings as Partial<LayoutSettings>,
  };
}

// ProLayout 支持的api https://procomponents.ant.design/components/layout
export const layout: RunTimeLayoutConfig = ({
  initialState,
  setInitialState,
}) => {
  const refreshTenantContext = async (tenantId: number) => {
    const response = await queryAuthBootstrap(tenantId, {
      skipErrorHandler: true,
    });
    if (response.data.selectedTenant?.tenant.id !== tenantId) {
      throw new Error(
        response.data.unavailableSelectionReason || 'Selected tenant is unavailable',
      );
    }
    await setInitialState((state) => ({
      ...state,
      ...toBootstrapState(response.data),
    }));
    setCurrentTenantId(tenantId);
    if (response.data.selectedTenant.membership === null) {
      history.replace('/projects/list');
    } else if (initialState?.selectedTenant?.membership === null) {
      history.replace('/');
    }
  };

  const hasNoTeams = Boolean(initialState?.currentUser) && initialState?.tenants?.length === 0;

  return {
    menuDataRender: (menuData) => {
      const find = (path: string, items: any[]): any | undefined => {
        for (const item of items) {
          if (item.unaccessible || item.hideInMenu) continue;
          if (item.path === path) return item;
          const nested = item.children ? find(path, item.children) : undefined;
          if (nested) return nested;
        }
        return undefined;
      };
      const pick = (path: string) => {
        const item = find(path, menuData as any[]);
        return item ? {
          ...item,
          name: hasNoTeams && path === '/team/my' ? '开始使用' : item.name,
          locale: hasNoTeams && path === '/team/my' ? false : item.locale,
          children: undefined,
        } : undefined;
      };
      const group = (key: string, name: string, paths: string[]) => ({
        key,
        name,
        children: paths.map(pick).filter(Boolean),
      });
      return [
        group('creation', '创作', [
          '/short-drama-creation',
          '/free-creation',
          '/video-script-decomposition',
          '/viral-recreation',
          '/script-review-library',
        ]),
        group('mine', '我的', ['/projects/list', '/asset-library', '/product-library', '/system-audio', '/tasks']),
        group('management', hasNoTeams ? '工作空间' : '管理', [
          '/drama-library',
          '/team/my',
          '/ai-service-management/model-management',
        ]),
        group('commercial', '商业', [
          '/commercial-management/packages',
          '/commercial-management/orders',
          '/commercial-management/tenants',
          '/ai-service-management/operations',
        ]),
      ].filter((item) => item.children.length > 0 && (!hasNoTeams || !['creation', 'mine'].includes(item.key)));
    },
    menuItemRender: (item, dom) => {
      if (item.path) {
        return (
          <Link to={item.path} prefetch>
            {dom}
          </Link>
        );
      }
      return dom;
    },
    actionsRender: () => {
      return [];
    },
    // waterMarkProps: {
    //   content: initialState?.currentUser?.name,
    // },
    footerRender: () => <Footer />,
    onPageChange: () => {
      const { location } = history;
      // 如果没有登录，重定向到 login
      if (
        !initialState?.currentUser &&
        !isPublicPath(location.pathname)
      ) {
        history.replace(
          `${loginPath}?redirect=${encodeURIComponent(location.pathname + location.search + location.hash)}`,
        );
        return;
      }
      if (hasNoTeams && [
        '/projects', '/asset-library', '/tasks', '/short-drama-creation', '/video-script-decomposition',
        '/viral-recreation', '/product-library',
        '/script-review-library', '/free-creation', '/recharge', '/team/settings', '/team/select',
      ].some((path) => location.pathname === path || location.pathname.startsWith(`${path}/`))) {
        history.replace('/team/my');
      }
    },
    bgLayoutImgList: [
      {
        src: 'https://mdn.alipayobjects.com/yuyan_qk0oxh/afts/img/D2LWSqNny4sAAAAAAAAAAAAAFl94AQBr',
        left: 85,
        bottom: 100,
        height: '303px',
      },
      {
        src: 'https://mdn.alipayobjects.com/yuyan_qk0oxh/afts/img/C2TWRpJpiC0AAAAAAAAAAAAAFl94AQBr',
        bottom: -68,
        right: -45,
        height: '303px',
      },
      {
        src: 'https://mdn.alipayobjects.com/yuyan_qk0oxh/afts/img/F6vSTbj8KpYAAAAAAAAAAAAAFl94AQBr',
        bottom: 0,
        left: 0,
        width: '331px',
      },
    ],
    links: [],
    menuExtraRender: (props) =>
      props.collapsed || !initialState?.currentUser ? null : (
        <div className="ant-short-team-switcher-shell">
          <TeamSwitcher
            currentTenantId={initialState.currentTenantId}
            tenants={initialState.tenants}
            onChange={refreshTenantContext}
          />
        </div>
      ),
    menuFooterRender: (props) =>
      props?.collapsed ? null : (
        <SidebarAccount currentUser={initialState?.currentUser} currentTenantId={
          initialState?.selectedTenant?.membership === null ? undefined : initialState?.currentTenantId
        } />
      ),
    // Replace ProLayout's default ErrorBoundary with our offline-aware version,
    // so chunk load errors show friendly messages instead of "Something went wrong."
    ErrorBoundary,
    menuHeaderRender: undefined,
    // 自定义 403 页面
    // unAccessible: <div>unAccessible</div>,
    ...initialState?.settings,
    ...(initialState?.currentUser && !isPublicPath(history.location.pathname) && {
        menuRender: false as const,
        headerRender: false as const,
        footerRender: false as const,
        bgLayoutImgList: [],
        contentStyle: { padding: 0, margin: 0 },
        childrenRender: (children: React.ReactNode) => (
          <React.Suspense fallback={null}>
            <FlowFrame
              pathname={history.location.pathname}
              key={`${initialState.currentUser?.userid}:${initialState.currentTenantId}`}
              state={initialState}
              onChange={refreshTenantContext}
            >
              {children}
            </FlowFrame>
          </React.Suspense>
        ),
      }),
  };
};

/**
 * @name request 配置，可以配置错误处理
 * 它基于 axios 提供了一套统一的网络请求和错误处理方案。
 * @doc https://umijs.org/docs/max/request#配置
 */
export const request: RequestConfig = {
  baseURL: process.env.API_BASE_URL || '',
  ...errorConfig,
};

export function rootContainer(container: React.ReactNode) {
  return (
    <>
      <SystemMonitoring />
      <OfflineBanner />
      <ConfigProvider theme={flowTheme}>
        <AntdApp>
          <ImpersonationBanner />
          <PointEstimateProvider>
            <ErrorBoundary>{container}</ErrorBoundary>
          </PointEstimateProvider>
        </AntdApp>
      </ConfigProvider>
    </>
  );
}

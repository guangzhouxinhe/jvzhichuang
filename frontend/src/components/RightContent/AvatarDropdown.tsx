import {
  FileTextOutlined,
  LogoutOutlined,
  SettingOutlined,
  TeamOutlined,
} from '@ant-design/icons';
import { history, useAccess, useModel } from '@umijs/max';
import type { MenuProps } from 'antd';
import { Avatar, Spin } from 'antd';
import React, { startTransition, useState } from 'react';
import { logout } from '@/services/account-team/auth';
import HeaderDropdown from '../HeaderDropdown';
import PersonalSettings from './PersonalSettings';

type GlobalHeaderRightProps = {
  children?: React.ReactNode;
  overlayClassName?: string;
  placement?: 'bottomRight' | 'topLeft';
  triggerClassName?: string;
};

const loginOut = async () => {
  try {
    await logout();
  } catch {
    // Local logout has already cleared user state; redirect should still proceed.
  }
  const { search, pathname } = window.location;
  const urlParams = new URL(window.location.href).searchParams;
  const searchParams = new URLSearchParams({
    redirect: pathname + search,
  });
  const redirect = urlParams.get('redirect');
  if (window.location.pathname !== '/user/login' && !redirect) {
    history.replace({
      pathname: '/user/login',
      search: searchParams.toString(),
    });
  }
};

export const AvatarDropdown: React.FC<GlobalHeaderRightProps> = ({
  children,
  overlayClassName,
  placement = 'bottomRight',
  triggerClassName = 'ant-short-account-trigger',
}) => {
  const { initialState, setInitialState } = useModel('@@initialState');
  const { canViewTeamManagement } = useAccess();
  const [editing, setEditing] = useState(false);
  const impersonating = initialState?.bootstrap?.session?.impersonation;
  const menuItems: MenuProps['items'] = [];
  if (!impersonating) {
    menuItems.push({
      key: 'personal',
      icon: <SettingOutlined />,
      label: '个人设置',
    });
  }
  if (initialState?.currentTenantId && canViewTeamManagement) {
    menuItems.push({ key: 'team', icon: <TeamOutlined />, label: '团队设置' });
  }
  menuItems.push({
    key: 'agreement',
    icon: <FileTextOutlined />,
    label: '使用协议',
  });
  menuItems.push({ type: 'divider' });
  menuItems.push({
    key: 'logout',
    icon: <LogoutOutlined />,
    label: '退出登录',
  });

  const onMenuClick: MenuProps['onClick'] = (event) => {
    const { key } = event;
    if (key === 'agreement') {
      window.open('/docs/user-agreement', '_blank', 'noopener,noreferrer');
      return;
    }
    if (key === 'logout') {
      startTransition(() => {
        setInitialState((s) => ({ ...s, currentUser: undefined }));
      });
      loginOut();
      return;
    }
    if (key === 'personal') setEditing(true);
    if (key === 'team') {
      history.push('/team/settings');
    }
  };

  if (!initialState) {
    return <Spin size="small" />;
  }

  const { currentUser } = initialState;

  if (!currentUser) {
    return <Spin size="small" />;
  }

  return (
    <>
      <HeaderDropdown
        overlayClassName={overlayClassName}
        placement={placement}
        menu={{
          selectedKeys: [],
          onClick: onMenuClick,
          items: menuItems,
        }}
        arrow
      >
        <span className={triggerClassName}>
          <Avatar
            size={22}
            src={currentUser.avatar}
            alt={currentUser.name || '当前用户'}
          >
            {Array.from(currentUser.name ?? '')[0]}
          </Avatar>
          <span className="ant-short-account-name">
            {currentUser.name || children}
          </span>
        </span>
      </HeaderDropdown>
      {editing && !impersonating && (
        <PersonalSettings
          key={currentUser.userid}
          user={currentUser}
          onClose={() => setEditing(false)}
          onSaved={(nickname) => {
            setInitialState((state) => {
              if (
                !state?.currentUser ||
                state.currentUser.userid !== currentUser.userid
              )
                return state;
              const { bootstrap } = state;
              return {
                ...state,
                currentUser: { ...state.currentUser, name: nickname },
                bootstrap: bootstrap && {
                  ...bootstrap,
                  user: { ...bootstrap.user, nickname },
                },
              };
            });
            setEditing(false);
          }}
        />
      )}
    </>
  );
};

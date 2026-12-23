import { Helmet, Link, history, useIntl, useModel } from '@umijs/max';
import { App, Button, Form, Input } from 'antd';
import React, { useState } from 'react';
import {
  loginByMobile,
  queryAuthBootstrap,
  setCurrentTenantId,
} from '@/services/account-team/auth';
import { toBootstrapState } from '@/services/account-team/bootstrap';
import type {
  AuthBootstrap,
  AuthSession,
  TenantSummary,
} from '@/services/account-team/types';
import RegistrationEntry from '@/components/RegistrationEntry';
import Settings from '../../../../config/defaultSettings';
import AuthPageLayout from '../components/AuthPageLayout';

const loginPath = '/user/login';

const getSafeRedirectUrl = (redirect: string | null): string => {
  if (!redirect?.startsWith('/') || redirect.startsWith('//'))
    return '/';

  try {
    const parsed = new URL(redirect, window.location.origin);
    if (parsed.origin !== window.location.origin) return '/';
    return `${parsed.pathname}${parsed.search}${parsed.hash}`;
  } catch {
    return '/';
  }
};

const isInvitationRedirect = (path: string) => /^\/team\/invitations\/[^/?#]+\/?(?:[?#]|$)/.test(path);

const nextPathForSession = (session: Pick<AuthSession, 'nextAction'>, redirectUrl: string) => {
  if (isInvitationRedirect(redirectUrl)) return redirectUrl;
  if (session.nextAction === 'SELECT_TENANT') {
    return '/team/select';
  }
  if (session.nextAction === 'CREATE_OR_JOIN_TEAM') {
    return '/team/my';
  }
  return redirectUrl === loginPath ? '/' : redirectUrl;
};

const Login: React.FC = () => {
  const { setInitialState } = useModel('@@initialState');
  const { message } = App.useApp();
  const intl = useIntl();
  const [pendingSession, setPendingSession] = useState<AuthBootstrap>();
  const [selectedTenantId, setSelectedTenantId] = useState<number>();
  const [selectingTenant, setSelectingTenant] = useState(false);

  const applyAuthenticatedState = async (
    bootstrap: AuthBootstrap,
    expectedTenantId?: number,
  ) => {
    const selectedTenantId = bootstrap.selectedTenant?.tenant.id;
    if (expectedTenantId && selectedTenantId !== expectedTenantId) {
      throw new Error(
        bootstrap.unavailableSelectionReason || 'Selected tenant is unavailable',
      );
    }
    await setInitialState((state) => ({
      ...state,
      ...toBootstrapState(bootstrap),
    }));
    if (selectedTenantId) setCurrentTenantId(selectedTenantId);
  };

  const handleSubmit = async (values: { mobile: string; password: string }) => {
    const response = await loginByMobile({
      mobile: values.mobile,
      password: values.password,
    });
    void response;
    const bootstrap = (
      await queryAuthBootstrap(undefined, { skipErrorHandler: true })
    ).data;
    const urlParams = new URL(window.location.href).searchParams;
    const redirectUrl = getSafeRedirectUrl(urlParams.get('redirect'));
    if (bootstrap.nextAction === 'SELECT_TENANT' && bootstrap.tenants.length > 1 && !isInvitationRedirect(redirectUrl)) {
      setPendingSession(bootstrap);
      setSelectedTenantId(bootstrap.tenants[0].id);
      message.success('登录成功');
      return;
    }
    await applyAuthenticatedState(bootstrap);
    message.success('登录成功');

    history.replace(nextPathForSession(bootstrap, redirectUrl));
  };

  const handleEnterSelectedTenant = async () => {
    if (!pendingSession || !selectedTenantId) return;

    setSelectingTenant(true);
    try {
      const bootstrap = (
        await queryAuthBootstrap(selectedTenantId, { skipErrorHandler: true })
      ).data;
      await applyAuthenticatedState(bootstrap, selectedTenantId);
      message.success('登录成功');

      const urlParams = new URL(window.location.href).searchParams;
      const redirectUrl = getSafeRedirectUrl(urlParams.get('redirect'));
      history.replace(redirectUrl === loginPath ? '/' : redirectUrl);
    } finally {
      setSelectingTenant(false);
    }
  };

  const renderTenantCard = (tenant: TenantSummary) => {
    const active = tenant.id === selectedTenantId;
    return (
      <button
        key={tenant.id}
        type="button"
        onClick={() => setSelectedTenantId(tenant.id)}
        style={{
          width: '100%',
          minHeight: 86,
          padding: '18px 22px',
          border: active ? '1px solid var(--app-color-primary)' : '1px solid var(--app-color-border)',
          borderRadius: 8,
          background: active
            ? 'var(--app-color-primary-bg)'
            : 'var(--app-color-bg-container)',
          color: active ? 'var(--app-color-primary)' : 'var(--app-color-text)',
          cursor: 'pointer',
          textAlign: 'left',
          boxShadow: active ? '0 8px 20px #3cded61a' : 'none',
        }}
      >
        <div
          style={{
            marginBottom: 12,
            fontSize: 16,
            fontWeight: 700,
            lineHeight: 1.2,
          }}
        >
          {tenant.name}
        </div>
        <div
          style={{
            color: 'var(--app-color-text-secondary)',
            fontSize: 14,
            lineHeight: 1.2,
          }}
        >
          租户码: {tenant.code}
        </div>
      </button>
    );
  };

  if (pendingSession) {
    return (
      <AuthPageLayout>
        <Helmet>
          <title>
            选择团队
            {Settings.title && ` - ${Settings.title}`}
          </title>
        </Helmet>

        <button
          type="button"
          onClick={() => setPendingSession(undefined)}
          style={{
            display: 'inline-flex',
            alignItems: 'center',
            gap: 6,
            marginBottom: 28,
            padding: 0,
            border: 0,
            background: 'transparent',
            color: 'var(--app-color-text-secondary)',
            cursor: 'pointer',
            fontSize: 14,
            lineHeight: 1.5,
          }}
        >
          <span style={{ fontSize: 22, lineHeight: 1 }}>‹</span>
          返回
        </button>

        <h1
          style={{
            margin: '0 0 14px',
            color: 'var(--app-color-text)',
            fontSize: 20,
            fontWeight: 700,
            lineHeight: 1.4,
            letterSpacing: 0,
          }}
        >
          请选择登录团队
        </h1>
        <p
          style={{
            margin: '0 0 28px',
            color: 'var(--app-color-text-secondary)',
            fontSize: 14,
            lineHeight: 1.6,
          }}
        >
          当前登录账号可访问{pendingSession.tenants.length}个团队空间，请选择
        </p>

        <div
          style={{
            minHeight: 356,
            marginBottom: 24,
            padding: 16,
            borderRadius: 8,
            background: 'var(--app-color-bg-container)',
          }}
        >
          <div style={{ display: 'grid', gap: 12 }}>
            {pendingSession.tenants.map(renderTenantCard)}
          </div>
        </div>

        <Button
          type="primary"
          block
          size="large"
          loading={selectingTenant}
          onClick={handleEnterSelectedTenant}
          style={{
            height: 48,
            borderRadius: 8,
            border: 0,
            background: 'var(--flow-shine)',
            boxShadow: 'none',
            fontSize: 16,
            fontWeight: 700,
          }}
        >
          立即登录
        </Button>
      </AuthPageLayout>
    );
  }

  return (
    <AuthPageLayout>
      <Helmet>
        <title>
          {intl.formatMessage({ id: 'menu.login', defaultMessage: '登录' })}
          {Settings.title && ` - ${Settings.title}`}
        </title>
      </Helmet>

      <h1
        style={{
          margin: '0 0 28px',
          textAlign: 'center',
          color: 'var(--app-color-text)',
          fontSize: 28,
          fontWeight: 700,
          lineHeight: 1.35,
          letterSpacing: 0,
        }}
      >
        开启您的AI创作之旅
      </h1>

      <div
        style={{
          marginBottom: 24,
          color: 'var(--app-color-text)',
          fontSize: 16,
          lineHeight: 1.5,
          fontWeight: 500,
        }}
      >
        手机登录
      </div>

      <Form
        layout="vertical"
        requiredMark={false}
        onFinish={handleSubmit}
        style={{ width: '100%' }}
      >
        <Form.Item
          name="mobile"
          rules={[
            { required: true, message: '请输入手机号' },
            { pattern: /^1\d{10}$/, message: '手机号格式错误' },
          ]}
          style={{ marginBottom: 20 }}
        >
          <Input
            size="large"
            placeholder="请输入手机号"
            prefix={
              <span style={{ color: 'var(--app-color-text)', marginRight: 8 }}>手机号:</span>
            }
            style={{
              height: 48,
              borderRadius: 8,
              background: 'var(--app-color-bg-container)',
              borderColor: 'var(--app-color-border)',
              boxShadow: 'none',
              fontSize: 14,
            }}
          />
        </Form.Item>

        <Form.Item
          name="password"
          rules={[{ required: true, message: '请输入密码' }]}
          style={{ marginBottom: 24 }}
        >
          <Input.Password
            size="large"
            placeholder="请输入密码"
            prefix={
              <span style={{ color: 'var(--app-color-text)', marginRight: 8 }}>密码:</span>
            }
            style={{
              height: 48,
              borderRadius: 8,
              background: 'var(--app-color-bg-container)',
              borderColor: 'var(--app-color-border)',
              boxShadow: 'none',
              fontSize: 14,
            }}
          />
        </Form.Item>

        <Button
          type="primary"
          htmlType="submit"
          block
          size="large"
          style={{
            height: 48,
            borderRadius: 8,
            border: 0,
            background: 'var(--flow-shine)',
            boxShadow: 'none',
            fontSize: 16,
            fontWeight: 600,
          }}
        >
          登录
        </Button>

        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 12,
            marginTop: 10,
            color: '#8f949e',
            fontSize: 12,
            lineHeight: 1.7,
          }}
        >
          <span>
            登录前请阅读&nbsp;
            <a
              href="/docs/user-agreement"
              target="_blank"
              rel="noopener noreferrer"
              style={{ color: 'var(--app-color-primary)' }}
            >
              《剧小助用户服务协议》
            </a>
            &nbsp;和&nbsp;
            <Link to="/docs/privacy-policy" style={{ color: 'var(--app-color-primary)' }}>
              《隐私政策》
            </Link>
          </span>
        </div>

        <div style={{ marginTop: 16, textAlign: 'right' }}>
          {/* Availability is supplied by the backend; password login remains independent. */}
          <RegistrationEntry />
        </div>
      </Form>
    </AuthPageLayout>
  );
};

export default Login;

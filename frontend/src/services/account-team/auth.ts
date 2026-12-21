import { request } from '@umijs/max';
import type { ApiResponse, AuthBootstrap, AuthSession } from './types';
import { setExpectedSessionId, setImpersonationDisplay } from './sessionIdentity';

const CURRENT_TENANT_ID_KEY = 'currentTenantId';

export type LoginByMobileParams = {
  mobile: string;
  password: string;
};

export type RegisterParams = LoginByMobileParams & {
  verificationCode: string;
  nickname: string;
};

export async function sendRegistrationVerificationCode(mobile: string) {
  return request<ApiResponse<void>>('/api/auth/verification-code/register', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: { mobile },
  });
}

export function saveAuthSession(session: {
  currentTenantId?: number;
}) {
  if (session.currentTenantId) {
    setCurrentTenantId(session.currentTenantId);
  }
}

export function getCurrentTenantId() {
  const value = localStorage.getItem(CURRENT_TENANT_ID_KEY);
  return value ? Number(value) : undefined;
}

export function setCurrentTenantId(tenantId: number) {
  localStorage.setItem(CURRENT_TENANT_ID_KEY, String(tenantId));
  window.dispatchEvent(new Event('current-tenant-changed'));
}

export function clearCurrentTenantId() {
  localStorage.removeItem(CURRENT_TENANT_ID_KEY);
  window.dispatchEvent(new Event('current-tenant-changed'));
}

export function clearAuthSession() {
  setExpectedSessionId(undefined);
  setImpersonationDisplay(undefined);
  localStorage.removeItem('accessToken');
  clearCurrentTenantId();
}

export async function loginByMobile(params: LoginByMobileParams) {
  const response = await request<ApiResponse<AuthSession>>('/api/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    data: params,
  });
  setExpectedSessionId(undefined);
  setImpersonationDisplay(undefined);
  return response;
}

export async function registerByMobile(params: RegisterParams) {
  const response = await request<ApiResponse<AuthSession>>(
    '/api/auth/register',
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      data: params,
    },
  );
  setExpectedSessionId(undefined);
  setImpersonationDisplay(undefined);
  return response;
}

export async function updateMyNickname(nickname: string) {
  return request<ApiResponse<{ nickname: string }>>('/api/auth/nickname', {
    method: 'PUT',
    data: { nickname },
  });
}

export async function logout() {
  try {
    await request<ApiResponse<void>>('/api/auth/logout', { method: 'POST' });
  } finally {
    clearAuthSession();
  }
}

export async function queryAuthBootstrap(
  tenantId?: number,
  options?: Record<string, unknown>,
) {
  return request<ApiResponse<AuthBootstrap>>('/api/auth/bootstrap', {
    ...(options || {}),
    headers: {
      ...((options?.headers as Record<string, string> | undefined) || {}),
      ...(tenantId ? { 'X-Tenant-Id': String(tenantId) } : {}),
    },
  });
}

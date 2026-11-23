import { request } from '@umijs/max';
import type { ApiResponse } from './service';

export type ProvisionedAccount = { id: number; mobile: string; nickname: string; status: string };
export type ProvisionAccount = {
  mobile: string;
  nickname: string;
  password: string;
  tenant?: { name: string; type: 'STUDIO' | 'PERSONAL' };
};

// Use the normal session/CSRF request pipeline; provisioning never changes the active account.
export const provisionAccount = (data: ProvisionAccount) =>
  request<ApiResponse<{ account: ProvisionedAccount; tenant?: { id: number } }>>('/api/platform/accounts', {
    method: 'POST', data, skipErrorHandler: true,
  });

export const findProvisionedAccount = (mobile: string) =>
  request<ApiResponse<ProvisionedAccount>>('/api/platform/accounts', {
    params: { mobile }, skipErrorHandler: true,
  });

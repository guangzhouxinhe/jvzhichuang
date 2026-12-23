import { request } from '@umijs/max';
import type { ApiResponse, PublicStyle } from '@/pages/style-library/service';

export type Rules = Record<'common' | 'character' | 'scene' | 'prop', string>;
const path = '/api/platform/styles';
export const getStyleRules = (code: string) =>
  request<ApiResponse<Rules & { projectCount: number }>>(`${path}/${code}`);
export const saveStyle = (data: FormData) =>
  request<ApiResponse<PublicStyle>>(path, { method: 'POST', data });
export const removeStyle = (code: string) =>
  request<ApiResponse<void>>(`${path}/${code}`, { method: 'DELETE' });

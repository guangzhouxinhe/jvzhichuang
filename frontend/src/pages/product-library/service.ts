import { request } from '@umijs/max';
import { startMediaUpload } from '@/services/mediaUpload';

export type ProductView = { viewType: 'FRONT' | 'SIDE' | 'BACK'; imageUrl?: string; objectKey: string; version: number };
export type ProductSku = { id: number; skuCode: string; name: string; version: number; views: ProductView[] };
export type ProductRecord = { id: number; name: string; description?: string; skus: ProductSku[] };
type ApiResponse<T> = { data: T };
export const queryProductLibrary = () => request<ApiResponse<ProductRecord[]>>('/api/product-library/products');
export const createProduct = (data: { name: string; description?: string }) => request<ApiResponse<ProductRecord>>('/api/product-library/products', { method: 'POST', data });
export const createProductSku = (productId: number, data: { skuCode: string; name: string }) => request<ApiResponse<ProductSku>>(`/api/product-library/products/${productId}/skus`, { method: 'POST', data });
export const uploadProductView = async (productId: number, skuId: number, viewType: ProductView['viewType'], file: File) => {
  const uploaded = await startMediaUpload(file);
  const verified = await uploaded.attempt;
  return request<ApiResponse<ProductSku>>(`/api/product-library/products/${productId}/skus/${skuId}/views`, { method: 'POST', data: { viewType, sessionToken: verified.sessionToken } });
};

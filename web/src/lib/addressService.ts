import apiClient from "./apiClient";

export interface AddressInput {
  label: string;
  recipientName: string;
  phone: string;
  addressLine: string;
}
export interface Address extends AddressInput { id: string; latitude: number; longitude: number }
export interface AddressPage {
  items: Address[];
  page: number;
  pageSize: number;
  total: number;
}
export const addressService = {
  // Tìm tọa độ của địa chỉ khách gõ (không lưu gì). 422: không tìm thấy, 503: dịch vụ bản đồ tạm lỗi.
  geocode: async (q: string) =>
    (await apiClient.get<{ latitude: number; longitude: number }>('/v1/addresses/geocode', { params: { q } })).data,
  list: async (page = 1, pageSize = 20) =>
    (await apiClient.get<AddressPage>("/v1/addresses", { params: { page, pageSize } })).data,
  create: async (input: AddressInput) =>
    (await apiClient.post<Address>("/v1/addresses", input)).data,
  update: async (id: string, input: AddressInput) =>
    (await apiClient.put<Address>(`/v1/addresses/${id}`, input)).data,
  remove: async (id: string) => { await apiClient.delete(`/v1/addresses/${id}`); },
};

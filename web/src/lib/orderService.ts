import apiClient from "./apiClient";
import type { PackageView } from "./packageService";
import type { OrderRequestBody } from "./orderForm";

export interface OrderSummary {
  id: string;
  status: string;
  statusLabel: string;
  pickupStationId: string | null;
  dropoffStationId: string | null;
  recipientName: string;
  recipientAddressLine: string;
  packageDescription: string | null;
  packageWeightGrams: number | null;
  createdAt: string;
  updatedAt: string;
}
export interface OrderPage {
  items: OrderSummary[];
  page: number;
  pageSize: number;
  total: number;
}
export interface StatusHistory {
  eventId: string;
  orderVersion: number;
  fromStatus: string | null;
  toStatus: string;
  action: string | null;
  actorId: string | null;
  actorRole: string | null;
  source: string;
  reason: string | null;
  reasonCode?: string | null;
  occurredAt: string;
}
// Nơi lấy hàng (nhà khách). Null với đơn tạo trước khi có địa chỉ lấy hàng.
export interface OrderPickup {
  name: string;
  phone: string;
  addressLine: string;
  latitude: number | null;
  longitude: number | null;
}

export interface StationCandidate {
  stationId: string;
  name: string;
  address: string | null;
  distanceKm: number | null; // null: trạm chưa có tọa độ
}

// Trạm gợi ý cho điều phối viên, gần nhất trước.
export interface StationSuggestions {
  currentPickupStationId: string | null;
  currentDropoffStationId: string | null;
  suggestedPickupStationId: string | null;
  suggestedDropoffStationId: string | null;
  forPickup: StationCandidate[];
  forDropoff: StationCandidate[];
}

// Một cặp trạm đã tính sẵn; label A là phương án hệ thống đề xuất.
export interface DispatchOption {
  label: string;
  pickupStationId: string;
  pickupStationName: string;
  dropoffStationId: string;
  dropoffStationName: string;
  pickupDistanceKm: number | null; // đường chim bay từ nơi lấy hàng; null: không rõ tọa độ
  dropoffDistanceKm: number | null;
  flightKm: number;
  flightMinutes: number;
  detour: boolean;
  estimatedDeliveryAt: string;
  price: number | null; // null: đơn cũ chưa có giá
  priceChange: number | null;
  needsCustomerConsent: boolean;
  loadPercent: number;
  current: boolean;
}

export interface DispatchOptions {
  groundSpeedKmh: number;
  options: DispatchOption[]; // tốt nhất trước
  rejected: { pickupStationName: string; dropoffStationName: string; reason: string }[];
}

export interface PriceQuote {
  tier: 'SMALL' | 'MEDIUM' | 'BULKY';
  distanceKm: number;
  pickupStationName: string | null;
  dropoffStationName: string | null;
  baseFee: number;
  categoryFee: number;
  distanceFee: number;
  totalFee: number;
  perKmFee: number;
  policyRevision: number;
  approximate: boolean;
}

export interface OrderDetail {
  etag?: string;
  id: string;
  version: number;
  status: string;
  statusLabel: string;
  pickupStationId: string | null;
  dropoffStationId: string | null;
  price: PriceQuote | null;
  proposedPrice: PriceQuote | null;
  proposedPriceAccepted: boolean;
  proposedPickupStationId: string | null;
  proposedDropoffStationId: string | null;
  pickup: OrderPickup | null;
  recipient: {
    name: string;
    phone: string;
    addressLine: string;
    latitude: number;
    longitude: number;
  };
  package: PackageView | null;
  // Cách kiện tới trạm gửi: khách tự mang tới, hoặc nhân viên tới lấy tại nhà.
  pickupMethod?: 'DROP_OFF' | 'HOME_PICKUP';
  // Trạm gửi gợi ý khi đơn chờ duyệt: trạm khách chọn mang kiện tới, hoặc trạm gần nhất.
  suggestedPickupStationId?: string | null;
  history: StatusHistory[];
  createdAt: string;
  updatedAt: string;
}

export interface OrderCreated {
  id: string;
  version: number;
  status: string;
  statusLabel: string;
}

export interface OrderFilters {
  code: string;
  status: string;
  from: string;
  to: string;
  stationId: string;
  sort: string;
  q?: string; // tìm tự do: mã đơn rút gọn, tên / số điện thoại / địa chỉ người nhận
  customerId?: string; // chỉ đơn của một khách (điều phối tra cứu khách hàng)
}

// Trạng thái theo backend (OrderStatus), khác danh sách cũ trong deliveryStatus.ts.
export const ORDER_STATUS_OPTIONS: [string, string][] = [
  ["PENDING", "Chờ duyệt"],
  ["APPROVED", "Đã duyệt"],
  ["REJECTED", "Bị từ chối"],
  ["CANCELLED", "Đã hủy"],
  ["SCHEDULED", "Đã lên lịch"],
  ["PREPARING", "Đang chuẩn bị"],
  ["IN_TRANSIT", "Đang giao"],
  ["AWAITING_PICKUP", "Chờ nhận hàng"],
  ["DELIVERED", "Đã giao"],
  ["FAILED", "Giao thất bại"],
  ["RETURNING", "Đang hoàn hàng"],
  ["RETURNED", "Đã hoàn hàng"],
];

// If-Match: ưu tiên ETag server trả (đã có dấu nháy kép), không có thì dựng từ version.
export function ifMatchOf(
  order: Pick<OrderDetail, "etag" | "version">,
): string {
  return order.etag ?? `"${order.version}"`;
}

export const orderService = {
  list: async (f: OrderFilters, page: number, pageSize: number) => {
    const params: Record<string, string | number> = { page, pageSize };
    (Object.keys(f) as (keyof OrderFilters)[]).forEach((k) => {
      if (f[k]) params[k] = f[k];
    });
    return (await apiClient.get<OrderPage>("/v1/orders", { params })).data;
  },
  get: async (id: string): Promise<OrderDetail> => {
    const response = await apiClient.get<OrderDetail>(`/v1/orders/${id}`);
    return { ...response.data, etag: response.headers.etag };
  },
  quote: async (body: OrderRequestBody): Promise<PriceQuote> =>
    (await apiClient.post<PriceQuote>('/v1/orders/quote', body)).data,
  pricePreview: async (id: string, pickupStationId: string, dropoffStationId: string): Promise<PriceQuote | null> =>
    (await apiClient.get<PriceQuote | null>(`/v1/orders/${id}/price-preview`,
      { params: { pickupStationId, dropoffStationId } })).data,
  proposePrice: async (id: string, etag: string, pickupStationId: string, dropoffStationId: string): Promise<OrderDetail> => {
    const response = await apiClient.post<OrderDetail>(`/v1/orders/${id}/price-proposal`,
      { pickupStationId, dropoffStationId }, { headers: { 'If-Match': etag } });
    return { ...response.data, etag: response.headers.etag };
  },
  acceptPrice: async (id: string, etag: string) =>
    (await apiClient.post(`/v1/orders/${id}/accept-price`, undefined, { headers: { 'If-Match': etag } })).data,
  review: async (
    id: string,
    action: "approve" | "reject",
    etag: string,
    reason: string,
    stations?: { pickupStationId: string; dropoffStationId: string },
  ): Promise<OrderDetail> => {
    // Duyệt không kèm trạm = giữ trạm gợi ý; có thì phải gửi đủ cả hai.
    const body = action === "reject" ? { reason } : stations;
    const response = await apiClient.post<OrderDetail>(
      `/v1/orders/${id}/${action}`,
      body,
      { headers: { "If-Match": etag } },
    );
    return { ...response.data, etag: response.headers.etag };
  },
  // Điều phối viên: trạm gợi ý gần nơi lấy hàng và nơi giao hàng.
  /** Đổi trạm cho đơn đã duyệt, đã lên lịch hoặc giao thất bại (điều phối viên). */
  changeStations: async (id: string, etag: string, pickupStationId: string, dropoffStationId: string): Promise<OrderDetail> => {
    const r = await apiClient.post<OrderDetail>(`/v1/orders/${id}/stations`,
      { pickupStationId, dropoffStationId }, { headers: { 'If-Match': etag } });
    return { ...r.data, etag: r.headers.etag };
  },
  suggestions: async (id: string) =>
    (await apiClient.get<StationSuggestions>(`/v1/orders/${id}/station-suggestions`)).data,
  // Điều phối viên: các cặp trạm đã tính và xếp hạng cho đơn PENDING.
  dispatchOptions: async (id: string) =>
    (await apiClient.get<DispatchOptions>(`/v1/orders/${id}/dispatch-options`)).data,
  // Khách sửa đơn PENDING của mình (thay toàn bộ nội dung). Sai phiên bản: 412; đơn không còn PENDING: 409.
  update: async (id: string, etag: string, body: OrderRequestBody) =>
    (
      await apiClient.put<OrderCreated>(`/v1/orders/${id}`, body, {
        headers: { "If-Match": etag },
      })
    ).data,
  // Khách hủy đơn PENDING của mình.
  cancel: async (id: string, etag: string) =>
    (
      await apiClient.post<OrderCreated>(`/v1/orders/${id}/cancel`, undefined, {
        headers: { "If-Match": etag },
      })
    ).data,
  // Người gửi báo sự cố khi kiện chờ nhận (người nhận không đến, sai thông tin...): AWAITING_PICKUP → FAILED, điều phối xử lý tiếp.
  reportIssue: async (id: string, etag: string, note: string) =>
    (
      await apiClient.post<OrderCreated>(`/v1/orders/${id}/issues`, { note }, {
        headers: { "If-Match": etag },
      })
    ).data,
  // Idempotency-Key bắt buộc: gửi lại cùng key và cùng nội dung thì không tạo đơn thứ hai.
  create: async (body: OrderRequestBody, idempotencyKey: string) =>
    (
      await apiClient.post<OrderCreated>("/v1/orders", body, {
        headers: { "Idempotency-Key": idempotencyKey },
      })
    ).data,
};

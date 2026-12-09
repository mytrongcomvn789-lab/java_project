// Hàm dùng chung cho các trang của khách hàng (trang chủ, đơn của tôi, chi tiết đơn, tạo đơn, sổ địa chỉ).
import type { DispatchView } from "./dispatchService";
import type { Tracking } from "./trackingService";

/** Mã đơn rút gọn, cùng kiểu với thông báo của hệ thống: #A1F3C2D0. */
export const shortCode = (id: string) => `#${id.slice(0, 8).toUpperCase()}`;
export const money = (v: number) => `${v.toLocaleString("vi-VN")} ₫`;
export const hhmm = (iso: string) =>
  new Date(iso).toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" });
export const ddmmyyyy = (iso: string) => new Date(iso).toLocaleDateString("vi-VN");
export const firstName = (full: string) => full.trim().split(/\s+/).pop() ?? full;

// ---------------------------------------------------------------- nhóm trạng thái (màu nhãn, bộ lọc)

export type Tone = "wait" | "going" | "ready" | "done" | "bad";
const TONE: Record<string, Tone> = {
  PENDING: "wait",
  APPROVED: "wait",
  SCHEDULED: "going",
  PREPARING: "going",
  IN_TRANSIT: "going",
  AWAITING_PICKUP: "ready",
  DELIVERED: "done",
  FAILED: "bad",
  RETURNING: "bad",
  RETURNED: "bad",
  REJECTED: "bad",
  CANCELLED: "bad",
};
export const toneOf = (status: string): Tone => TONE[status] ?? "wait";

export const STATUS_FILTERS: { key: string; label: string; match: (s: string) => boolean }[] = [
  { key: "all", label: "Tất cả", match: () => true },
  { key: "going", label: "Đang giao", match: (s) => toneOf(s) === "going" || toneOf(s) === "ready" },
  { key: "wait", label: "Chờ duyệt", match: (s) => toneOf(s) === "wait" },
  { key: "done", label: "Đã giao", match: (s) => toneOf(s) === "done" },
  { key: "bad", label: "Có vấn đề", match: (s) => toneOf(s) === "bad" },
];

// ---------------------------------------------------------------- cách kiện tới trạm gửi

export type PickupMethod = "DROP_OFF" | "HOME_PICKUP";
export const PICKUP_METHODS: { value: PickupMethod; label: string; hint: string }[] = [
  { value: "DROP_OFF", label: "Tự mang đến trạm", hint: "Bạn mang kiện tới trạm đã chọn trước khung giờ giao." },
  { value: "HOME_PICKUP", label: "Nhân viên đến lấy", hint: "Nhân viên trạm tới địa chỉ người gửi để nhận kiện." },
];
export const pickupMethodLabel = (m: PickupMethod | null | undefined) =>
  PICKUP_METHODS.find((x) => x.value === (m ?? "DROP_OFF"))!.label;

// ---------------------------------------------------------------- các mốc hành trình

export const TRACK_STEPS: { status: string; label: string }[] = [
  { status: "PENDING", label: "Đặt đơn" },
  { status: "APPROVED", label: "Điều phối đã duyệt" },
  { status: "SCHEDULED", label: "Đã lên lịch giao" },
  { status: "PREPARING", label: "Trạm đã nhận kiện" },
  { status: "IN_TRANSIT", label: "Drone đang bay" },
  { status: "AWAITING_PICKUP", label: "Chờ nhận tại trạm" },
  { status: "DELIVERED", label: "Đã giao cho người nhận" },
];

/** Câu ngắn về mốc giờ quan trọng nhất của đơn lúc này. */
export function etaText(status: string, t: Tracking, d: DispatchView | null): string {
  switch (status) {
    case "PENDING": return "Chờ điều phối viên duyệt";
    case "APPROVED": return "Đã duyệt, chờ lên lịch giao";
    case "SCHEDULED":
      return t.attempt ? `Khung giờ giao ${hhmm(t.attempt.slotStart)}–${hhmm(t.attempt.slotEnd)}` : "Đã lên lịch giao";
    case "PREPARING":
      return d?.plannedDepartureAt ? `Dự kiến cất cánh ${hhmm(d.plannedDepartureAt)}` : "Trạm đã nhận kiện, chờ drone";
    case "IN_TRANSIT":
      return d?.plannedArrivalAt ? `Dự kiến đến trạm ${hhmm(d.plannedArrivalAt)}` : "Drone đang bay tới trạm nhận";
    case "AWAITING_PICKUP": return "Đã đến trạm nhận, đang chờ người nhận tới lấy";
    case "DELIVERED": return "Đã giao xong";
    default: return t.statusLabel;
  }
}

/** Gợi ý cho mốc kế tiếp chưa tới. */
export function nextHint(status: string, t: Tracking, d: DispatchView | null, method: PickupMethod = "DROP_OFF"): string {
  if (status === "SCHEDULED") return "Điều phối viên sẽ chọn khung giờ";
  if (status === "PREPARING" && t.attempt)
    return method === "HOME_PICKUP"
      ? `Nhân viên tới lấy kiện trước ${hhmm(t.attempt.slotStart)}`
      : `Mang kiện tới trạm trước ${hhmm(t.attempt.slotStart)}`;
  if (status === "IN_TRANSIT" && d?.plannedDepartureAt) return `Dự kiến cất cánh ${hhmm(d.plannedDepartureAt)}`;
  if (status === "AWAITING_PICKUP" && d?.plannedArrivalAt) return `Dự kiến ${hhmm(d.plannedArrivalAt)}`;
  return "";
}

export function droneFallback(status: string): string {
  if (status === "PENDING" || status === "APPROVED") return "Drone sẽ được phân công khi trạm nhận kiện";
  if (status === "SCHEDULED") return "Chờ trạm gửi nhận kiện";
  if (status === "AWAITING_PICKUP") return "Drone đã giao kiện tới trạm nhận";
  if (status === "DELIVERED") return "Chuyến giao đã hoàn tất";
  return "Đang cập nhật thông tin drone";
}

// ---------------------------------------------------------------- địa chỉ lấy hàng mặc định (lưu trên trình duyệt)

const defaultKey = (userId: string) => `sd_default_pickup_${userId}`;
export const defaultPickup = {
  get: (userId: string): string | null => {
    try { return localStorage.getItem(defaultKey(userId)); } catch { return null; }
  },
  set: (userId: string, addressId: string | null) => {
    try {
      if (addressId) localStorage.setItem(defaultKey(userId), addressId);
      else localStorage.removeItem(defaultKey(userId));
    } catch { /* trình duyệt chặn lưu trữ: bỏ qua */ }
  },
};

// ---------------------------------------------------------------- khoảng cách

/** Khoảng cách đường chim bay (km). */
export function distanceKm(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const r = Math.PI / 180;
  const h = Math.sin(((lat2 - lat1) * r) / 2) ** 2 +
    Math.cos(lat1 * r) * Math.cos(lat2 * r) * Math.sin(((lng2 - lng1) * r) / 2) ** 2;
  return 12742 * Math.asin(Math.min(1, Math.sqrt(h)));
}
export const km = (v: number) => `${v.toLocaleString("vi-VN", { maximumFractionDigits: 1 })} km`;

// ---------------------------------------------------------------- cỡ kiện có sẵn (khớp cách backend phân loại)

export type PackageSize = "S" | "M" | "L";
export const PACKAGE_SIZES: Record<PackageSize, { label: string; dims: [number, number, number]; hint: string }> = {
  S: { label: "Nhỏ", dims: [25, 20, 10], hint: "Tài liệu, phụ kiện" },
  M: { label: "Vừa", dims: [35, 25, 15], hint: "Hộp giày, quần áo" },
  L: { label: "Lớn", dims: [50, 40, 30], hint: "Đồ gia dụng nhỏ" },
};
export const PACKAGE_SIZE_KEYS = Object.keys(PACKAGE_SIZES) as PackageSize[];
export const MAX_WEIGHT_KG = 5; // khớp app.order-package.max-weight-grams của backend

// ---------------------------------------------------------------- trạm gần địa chỉ

export interface NearStation { id: string; name: string; address: string | null; km: number }

/** Trạm đang hoạt động, gần tọa độ cho trước nhất lên đầu; trạm chưa có vị trí thì bỏ qua. */
export function stationsNear(
  stations: { id: string; name: string; address: string | null; status: string; latitude?: number; longitude?: number }[],
  lat: number, lng: number,
): NearStation[] {
  return stations
    .filter((s) => s.status === "ACTIVE" && s.latitude && s.longitude)
    .map((s) => ({ id: s.id, name: s.name, address: s.address, km: distanceKm(lat, lng, s.latitude!, s.longitude!) }))
    .sort((a, b) => a.km - b.km);
}

import apiClient from "./apiClient";

/** polygons[đa giác][vòng][điểm] = [kinh độ, vĩ độ]; vòng đầu là biên ngoài, các vòng sau là lỗ. */
export type Polygons = [number, number][][][];

export interface NoFlyZone {
  code: string;
  name: string; // "Phường Sài Gòn"
  polygons: Polygons;
}

export interface WardRestriction {
  code: string;
  name: string;
  noFly: boolean;
  note: string | null;
  updatedAt: string | null;
  stations: string[]; // tên các trạm nằm trong phường
  orderCount: number; // đơn chưa kết thúc dùng các trạm đó
  affectedOrders: AffectedOrder[]; // chỉ có sau khi vừa bật cấm
}

export interface AffectedOrder {
  orderId: string;
  status: string;
  statusLabel: string;
  pickupStationId: string;
  pickupStationName: string;
  dropoffStationId: string;
  dropoffStationName: string;
  reason: string;
}

/** Phường/xã chứa một điểm; null nếu ngoài ranh giới đã biết. */
export interface WardAt {
  code: string | null;
  name: string | null;
  noFly: boolean;
}

/** Đường bay giữa hai điểm: waypoints [kinh độ, vĩ độ]; detour = phải bay vòng tránh vùng cấm. */
export interface FlightRoute {
  allowed: boolean;
  reason: string | null;
  waypoints: [number, number][];
  distanceKm: number;
  straightKm: number;
  detour: boolean;
  status: "DIRECT" | "DETOUR" | "BLOCKED";
  minutes: number;
}

export interface AirspaceCheck {
  allowed: boolean;
  reason: string | null;
  zones: NoFlyZone[];
  route: FlightRoute | null;
}

// Vùng cấm bay ít đổi: các bản đồ dùng chung một kết quả, nhưng chỉ trong thời gian ngắn vì quản lý có thể sửa
// ở tab hoặc máy khác (reset() chỉ có tác dụng trong tab của chính họ).
export const ZONES_TTL_MS = 10_000;
let zonesOnce: Promise<NoFlyZone[]> | null = null;
let zonesAt = 0;

/** Gom các phường thành GeoJSON MultiPolygon để vẽ một lớp duy nhất trên MapLibre. */
export function toFeatureCollection(zones: NoFlyZone[], props?: (z: NoFlyZone) => Record<string, unknown>) {
  return {
    type: "FeatureCollection" as const,
    features: zones.map((z) => ({
      type: "Feature" as const,
      properties: { code: z.code, name: z.name, ...(props?.(z) ?? {}) },
      geometry: { type: "MultiPolygon" as const, coordinates: z.polygons },
    })),
  };
}

// Cấm nhiều phường cùng lúc phải tính lại đường bay cho mọi đơn đang xử lý: chờ lâu hơn mặc định.
const SLOW = { timeout: 120_000 };

export const airspaceService = {
  noFlyZones: (): Promise<NoFlyZone[]> => {
    if (!zonesOnce || Date.now() - zonesAt >= ZONES_TTL_MS) {
      zonesAt = Date.now();
      zonesOnce = apiClient
        .get<NoFlyZone[]>("/v1/airspace/no-fly-zones")
        .then((r) => r.data)
        .catch((e) => {
          zonesOnce = null; // lỗi mạng: lần sau thử lại
          throw e;
        });
    }
    return zonesOnce;
  },
  reset: () => {
    zonesOnce = null;
  },
  boundaries: async () => (await apiClient.get<NoFlyZone[]>("/v1/airspace/boundaries")).data,
  wards: async () => (await apiClient.get<WardRestriction[]>("/v1/airspace/wards")).data,
  setWard: async (code: string, noFly: boolean, note: string) =>
    (await apiClient.put<WardRestriction>(`/v1/airspace/wards/${code}`, { noFly, note: note.trim() || null })).data,
  setWards: async (codes: string[], noFly: boolean, note: string) =>
    (await apiClient.put<{ wards: WardRestriction[]; affectedOrders: AffectedOrder[] }>("/v1/airspace/wards",
      { codes, noFly, note: note.trim() || null }, SLOW)).data,
  impact: async (codes: string[]) =>
    (await apiClient.post<AffectedOrder[]>("/v1/airspace/wards/impact", { codes, noFly: true }, SLOW)).data,
  defaultsPreview: async () =>
    (await apiClient.get<{ toAdd: { code: string; name: string }[]; total: number; kept: number }>(
      "/v1/airspace/wards/defaults")).data,
  loadDefaults: async () =>
    (await apiClient.post<{ wards: WardRestriction[]; affectedOrders: AffectedOrder[] }>(
      "/v1/airspace/wards/defaults", undefined, SLOW)).data,
  at: async (lat: number, lng: number) =>
    (await apiClient.get<WardAt>("/v1/airspace/at", { params: { lat, lng } })).data,
  /** Biên khoảng đệm an toàn quanh vùng cấm, mỗi vòng là danh sách [kinh độ, vĩ độ]. */
  buffer: async () => (await apiClient.get<[number, number][][]>("/v1/airspace/buffer")).data,
  route: async (fromLat: number, fromLng: number, toLat: number, toLng: number) =>
    (await apiClient.get<FlightRoute>("/v1/airspace/route", { params: { fromLat, fromLng, toLat, toLng } })).data,
  check: async (pickupStationId: string, dropoffStationId: string) =>
    (await apiClient.get<AirspaceCheck>("/v1/airspace/check", { params: { pickupStationId, dropoffStationId } })).data,
};

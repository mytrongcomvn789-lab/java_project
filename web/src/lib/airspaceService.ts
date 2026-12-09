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
}

/** Đường bay giữa hai điểm: waypoints [kinh độ, vĩ độ]; detour = phải bay vòng tránh vùng cấm. */
export interface FlightRoute {
  allowed: boolean;
  reason: string | null;
  waypoints: [number, number][];
  distanceKm: number;
  straightKm: number;
  detour: boolean;
}

export interface AirspaceCheck {
  allowed: boolean;
  reason: string | null;
  zones: NoFlyZone[];
  route: FlightRoute | null;
}

// Vùng cấm bay ít đổi: mỗi phiên tải một lần, dùng chung cho mọi bản đồ. Trang quản lý gọi reset() sau khi sửa.
let zonesOnce: Promise<NoFlyZone[]> | null = null;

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

export const airspaceService = {
  noFlyZones: (): Promise<NoFlyZone[]> => {
    zonesOnce ??= apiClient
      .get<NoFlyZone[]>("/v1/airspace/no-fly-zones")
      .then((r) => r.data)
      .catch((e) => {
        zonesOnce = null; // lỗi mạng: lần sau thử lại
        throw e;
      });
    return zonesOnce;
  },
  reset: () => {
    zonesOnce = null;
  },
  boundaries: async () => (await apiClient.get<NoFlyZone[]>("/v1/airspace/boundaries")).data,
  wards: async () => (await apiClient.get<WardRestriction[]>("/v1/airspace/wards")).data,
  setWard: async (code: string, noFly: boolean, note: string) =>
    (await apiClient.put<WardRestriction>(`/v1/airspace/wards/${code}`, { noFly, note: note.trim() || null })).data,
  route: async (fromLat: number, fromLng: number, toLat: number, toLng: number) =>
    (await apiClient.get<FlightRoute>("/v1/airspace/route", { params: { fromLat, fromLng, toLat, toLng } })).data,
  check: async (pickupStationId: string, dropoffStationId: string) =>
    (await apiClient.get<AirspaceCheck>("/v1/airspace/check", { params: { pickupStationId, dropoffStationId } })).data,
};

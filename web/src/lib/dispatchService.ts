import apiClient from "./apiClient";

// Khớp DispatchView / DispatchBoardView của backend. Mọi mốc thời gian là ƯỚC TÍNH theo công thức (source = FORMULA).
export type DispatchStage =
  | "NONE"
  | "PLANNED"
  | "ASSIGNED"
  | "IN_FLIGHT"
  | "COMPLETED"
  | "NO_DRONE"
  | "NO_CHARGER"
  | "NO_FLY_ZONE";

export interface DispatchView {
  orderId: string;
  orderStatus: string;
  stage: DispatchStage;
  assigned: boolean;
  waitMinutes: number | null;
  waitReason: string | null;
  message: string | null;
  plannedDepartureAt: string | null;
  plannedArrivalAt: string | null;
  // Chỉ nhân viên thấy; khách hàng nhận null.
  droneCode: string | null;
  originStationName: string | null;
  repositionKm: number | null;
  reservedChargerCode: string | null;
  source: string;
  generatedAt: string;
  // Ghép đơn: số đơn đi chung drone (kể cả đơn này); khối lượng chỉ nhân viên thấy. waitReason = "BATCHING" khi đang chờ ghép.
  batchOrderCount: number | null;
  batchPayloadGrams: number | null;
  maxPayloadGrams: number | null;
}

export type FlightStatus = "ASSIGNED" | "IN_FLIGHT" | "COMPLETED" | "CANCELLED";

// Khớp FlightView của backend: các đơn cùng tuyến dùng chung một drone.
export interface Flight {
  flightId: string;
  status: FlightStatus;
  droneCode: string | null;
  pickupStationName: string;
  dropoffStationName: string;
  orders: { orderId: string; orderStatus: string; weightGrams: number | null }[];
  totalGrams: number;
  maxPayloadGrams: number;
  plannedDepartureAt: string | null;
  plannedArrivalAt: string | null;
  waitMinutes: number;
  waitReason: string | null;
  // Thao tác nhân viên đang xem làm được; blockReason giải thích khi chưa khởi hành được.
  canDepart: boolean;
  canArrive: boolean;
  blockReason: string | null;
  source: string;
  generatedAt: string;
}

export const FLIGHT_STATUS_LABEL: Record<FlightStatus, string> = {
  ASSIGNED: "Chờ khởi hành",
  IN_FLIGHT: "Đang bay",
  COMPLETED: "Đã đến trạm nhận",
  CANCELLED: "Đã hủy",
};

export interface FleetDrone {
  id: string;
  code: string;
  status: "IDLE" | "CHARGING" | "IN_FLIGHT" | "MAINTENANCE";
  batteryPercent: number;
  stationName: string | null;
}

export interface DispatchBoard {
  fleet: FleetDrone[];
  orders: {
    orderId: string;
    orderStatus: string;
    pickupStationName: string;
    dropoffStationName: string;
    dispatch: DispatchView;
  }[];
  source: string;
  generatedAt: string;
}

export const STAGE_LABEL: Record<DispatchStage, string> = {
  NONE: "Chưa tới bước điều phối",
  PLANNED: "Dự kiến (chưa phân công)",
  ASSIGNED: "Đã điều phối drone",
  IN_FLIGHT: "Drone đang bay",
  COMPLETED: "Drone đã đến trạm",
  NO_DRONE: "Chưa có drone phù hợp",
  NO_CHARGER: "Trạm nhận chưa có chỗ sạc",
  NO_FLY_ZONE: "Vùng cấm bay",
};

export const DRONE_STATUS_LABEL: Record<FleetDrone["status"], string> = {
  IDLE: "Đang đỗ",
  CHARGING: "Đang sạc",
  IN_FLIGHT: "Đang bay",
  MAINTENANCE: "Bảo trì",
};

export const dispatchService = {
  forOrder: async (orderId: string, signal?: AbortSignal) =>
    (await apiClient.get<DispatchView>(`/v1/orders/${orderId}/dispatch`, { signal })).data,
  board: async (signal?: AbortSignal) =>
    (await apiClient.get<DispatchBoard>("/v1/dispatch/board", { signal })).data,
  flights: async (signal?: AbortSignal) =>
    (await apiClient.get<Flight[]>("/v1/dispatch/flights", { signal })).data,
  departFlight: async (flightId: string) =>
    (await apiClient.post<Flight>(`/v1/dispatch/flights/${flightId}/depart`)).data,
  arriveFlight: async (flightId: string) =>
    (await apiClient.post<Flight>(`/v1/dispatch/flights/${flightId}/arrive`)).data,
  assign: async (orderId: string) =>
    (await apiClient.post<DispatchView>(`/v1/orders/${orderId}/dispatch-plan`)).data,
};

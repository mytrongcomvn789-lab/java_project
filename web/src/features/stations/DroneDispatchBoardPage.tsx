import { Info, Plane, RefreshCw, Search } from "lucide-react";
import NoFlyBadge from "../../components/ui/NoFlyBadge";
import { useNoFlyStations } from "../../lib/useNoFlyStations";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { formatMinutes } from "../../lib/formatDuration";
import {
  DRONE_STATUS_LABEL,
  FLIGHT_STATUS_LABEL,
  STAGE_LABEL,
  dispatchService,
  type DispatchBoard,
  type DispatchStage,
  type Flight,
  type FleetDrone,
} from "../../lib/dispatchService";
import { useAuth } from "../auth/AuthContext";
import { OrderViewLink } from "../orders/OrderQuickViewDialog";
import "../orders/orders.css";

const REFRESH_MS = 30000;
const FLEET_PAGE = 48;
type Tab = "flights" | "orders" | "fleet";
type FleetFilter = "ALL" | FleetDrone["status"];
const FLEET_FILTERS: { value: FleetFilter; label: string }[] = [
  { value: "ALL", label: "Tất cả" },
  { value: "IN_FLIGHT", label: "Đang bay" },
  { value: "IDLE", label: "Rảnh / đang đỗ" },
  { value: "CHARGING", label: "Đang sạc" },
  { value: "MAINTENANCE", label: "Bảo trì" },
];
// Màu nhãn theo giai đoạn điều phối của đơn.
const STAGE_TONE: Record<DispatchStage, string> = {
  NONE: "wait", PLANNED: "wait", ASSIGNED: "going", IN_FLIGHT: "going", COMPLETED: "done", NO_DRONE: "bad", NO_CHARGER: "bad", NO_FLY_ZONE: "bad",
};

const clock = (iso: string | null) =>
  iso ? new Date(iso).toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit", hour12: false }) : "—";
const kg = (g: number | null) => (g == null ? "?" : `${(g / 1000).toLocaleString("vi-VN", { maximumFractionDigits: 1 })} kg`);
const errorText = (e: unknown, fallback: string) => (e instanceof Error && e.message ? e.message : fallback);
const fold = (s: string) => s.normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "D").toLowerCase();

/** Điều phối drone: tổng quan, chuyến bay cần xác nhận, đơn chờ drone và đội drone dùng chung giữa các trạm. */
export default function DroneDispatchBoardPage() {
  const { user } = useAuth();
  const isOperator = user?.role === "STATION_OPERATOR";
  const [board, setBoard] = useState<DispatchBoard | null>(null);
  const [flights, setFlights] = useState<Flight[]>([]);
  const [error, setError] = useState("");
  const [actionError, setActionError] = useState("");
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [updatedAt, setUpdatedAt] = useState<Date | null>(null);
  const [tab, setTab] = useState<Tab | null>(null); // null = tự chọn tab có việc khi tải xong
  const [fleetFilter, setFleetFilter] = useState<FleetFilter>("ALL");
  const [fleetQuery, setFleetQuery] = useState("");
  const [fleetPage, setFleetPage] = useState(1);
  const controllerRef = useRef<AbortController | null>(null);

  const load = useCallback(() => {
    controllerRef.current?.abort();
    const controller = new AbortController();
    controllerRef.current = controller;
    setLoading(true);
    Promise.all([dispatchService.board(controller.signal), dispatchService.flights(controller.signal)])
      .then(([value, flightList]) => {
        if (controllerRef.current !== controller) return;
        setBoard(value);
        setFlights(flightList);
        setError("");
        setUpdatedAt(new Date());
      })
      .catch((e: unknown) => {
        if (controller.signal.aborted || controllerRef.current !== controller) return;
        setError(errorText(e, "Không thể tải bảng điều phối drone."));
      })
      .finally(() => {
        if (controllerRef.current === controller) setLoading(false);
      });
  }, []);

  useEffect(() => {
    load();
    const timer = window.setInterval(load, REFRESH_MS);
    return () => {
      window.clearInterval(timer);
      controllerRef.current?.abort();
    };
  }, [load]);
  useEffect(() => setFleetPage(1), [fleetFilter, fleetQuery]);

  async function run(key: string, job: () => Promise<unknown>, ok: string, fail: string) {
    if (busy) return;
    setBusy(key);
    setActionError("");
    setMessage("");
    try {
      await job();
      setMessage(ok);
      load();
    } catch (e) {
      setActionError(errorText(e, fail));
    } finally {
      setBusy(null);
    }
  }

  const fleet = board?.fleet ?? [];
  const count = (s: FleetDrone["status"]) => fleet.filter((d) => d.status === s).length;
  const waitingFlights = flights.filter((f) => f.status === "ASSIGNED").length;
  const flyingFlights = flights.filter((f) => f.status === "IN_FLIGHT").length;
  const needDrone = (board?.orders ?? []).filter((o) => !o.dispatch.assigned && o.dispatch.stage !== "IN_FLIGHT").length;
  const activeTab: Tab = tab ?? (flights.length ? "flights" : board?.orders.length ? "orders" : "fleet");

  const noFly = useNoFlyStations(board);
  // Nhãn cho các trạm bị cấm bay trong một dòng (tên trạm là duy nhất trên bảng).
  const banned = (...names: string[]) => names.map((n) => <NoFlyBadge key={n} name={n} ward={noFly.byName.get(n)} />);

  // Drone đang làm đơn nào (trong phạm vi đơn tài khoản này xem được).
  const missionOf = useMemo(() => {
    const m = new Map<string, NonNullable<DispatchBoard["orders"]>[number]>();
    (board?.orders ?? []).forEach((row) => {
      if (row.dispatch.droneCode && (row.dispatch.stage === "ASSIGNED" || row.dispatch.stage === "IN_FLIGHT")) m.set(row.dispatch.droneCode, row);
    });
    return m;
  }, [board]);
  const fleetShown = useMemo(() => {
    const q = fold(fleetQuery.trim());
    return fleet
      .filter((d) => fleetFilter === "ALL" || d.status === fleetFilter)
      .filter((d) => !q || fold(`${d.code} ${d.stationName ?? ""}`).includes(q));
  }, [fleet, fleetFilter, fleetQuery]);
  const fleetPages = Math.max(1, Math.ceil(fleetShown.length / FLEET_PAGE));

  return (
    <div className="ch cx">
      <header className="cx-head">
        <div>
          <h1>Điều phối drone</h1>
          <p>
            Drone dùng chung giữa các trạm
            {updatedAt ? ` · cập nhật lúc ${updatedAt.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit", second: "2-digit" })}, tự làm mới mỗi 30 giây` : ""}
          </p>
        </div>
        <button type="button" className="ch-btn ghost" disabled={loading} onClick={load}>
          <RefreshCw size={15} aria-hidden="true" /> {loading ? "Đang tải…" : "Tải lại"}
        </button>
      </header>

      {board && (
        <div className="sm-stats" aria-label="Tổng quan">
          <Stat label="Chuyến chờ khởi hành" value={waitingFlights} tone={waitingFlights ? "warn" : undefined} />
          <Stat label="Chuyến đang bay" value={flyingFlights} tone={flyingFlights ? "ok" : undefined} />
          <Stat label="Đơn chờ drone" value={needDrone} tone={needDrone ? "warn" : undefined} />
          <Stat label="Drone rảnh" value={count("IDLE")} />
          <Stat label="Drone đang sạc" value={count("CHARGING")} />
          <Stat label="Drone bảo trì" value={count("MAINTENANCE")} tone={count("MAINTENANCE") ? "bad" : undefined} />
        </div>
      )}

      {message && <div className="ch-success" role="status">{message} <button type="button" className="so-dismiss" onClick={() => setMessage("")}>Đóng</button></div>}
      {actionError && <div className="ch-alert" role="alert">{actionError}</div>}

      {error && !board ? (
        <div className="ch-alert" role="alert">{error} <button type="button" onClick={load}>Thử lại</button></div>
      ) : !board ? (
        <p className="ch-muted ch-pad">Đang tải bảng điều phối…</p>
      ) : (
        <section className="ch-card cx-orders">
          <div className="dd-tabs" role="tablist" aria-label="Khu vực điều phối">
            {([
              ["flights", `Chuyến bay`, flights.length],
              ["orders", `Đơn cần drone`, board.orders.length],
              ["fleet", `Đội drone`, fleet.length],
            ] as const).map(([key, label, n]) => (
              <button key={key} type="button" role="tab" aria-selected={activeTab === key}
                className={activeTab === key ? "on" : ""} onClick={() => setTab(key)}>
                {label}<span className="ch-count">{n}</span>
              </button>
            ))}
          </div>

          {activeTab === "flights" && (
            <>
              <p className="dd-note"><Info size={14} aria-hidden="true" /> Đơn cùng tuyến được tự ghép vào một chuyến (tối đa {kg(flights[0]?.maxPayloadGrams ?? 5000)} mỗi drone). Xếp hàng lên drone rồi xác nhận một lần cho cả chuyến.</p>
              {flights.length === 0 ? (
                <p className="ch-muted ch-pad">Chưa có chuyến nào đang chờ khởi hành hoặc đang bay.</p>
              ) : (
                <ul className="cx-list">
                  {flights.map((f) => {
                    const percent = Math.min(100, Math.round((f.totalGrams / f.maxPayloadGrams) * 100));
                    return (
                      <li key={f.flightId} className="dd-row dd-flight">
                        <span className="dd-drone"><Plane size={16} aria-hidden="true" /><strong>{f.droneCode ?? "—"}</strong></span>
                        <span className="dd-main">
                          <strong>{f.pickupStationName} → {f.dropoffStationName}</strong>
                          {banned(f.pickupStationName, f.dropoffStationName)}
                          <span className="dd-orders">
                            {f.orders.map((o) => (
                              <OrderViewLink key={o.orderId} orderId={o.orderId} className="order-view-link dd-chip">
                                #{o.orderId.slice(0, 8).toUpperCase()} · {kg(o.weightGrams)}
                              </OrderViewLink>
                            ))}
                          </span>
                        </span>
                        <span className="sm-slot">
                          <span className="sm-bar"><span style={{ width: `${percent}%` }} /></span>
                          <small>{kg(f.totalGrams)} / {kg(f.maxPayloadGrams)}</small>
                        </span>
                        <span className="dd-time">
                          <strong>{clock(f.plannedDepartureAt)} → {clock(f.plannedArrivalAt)}</strong>
                          <small>{f.status === "ASSIGNED" && f.waitMinutes > 0 ? `chờ ${formatMinutes(f.waitMinutes)}` : "khởi hành → đến"}</small>
                        </span>
                        <span className={`dd-pill ${f.status === "IN_FLIGHT" ? "going" : "wait"}`}>{FLIGHT_STATUS_LABEL[f.status]}</span>
                        <span className="dd-act">
                          {f.canDepart || f.canArrive ? (
                            <button type="button" className="so-act primary" disabled={busy !== null}
                              onClick={() => void run(f.flightId,
                                () => (f.canDepart ? dispatchService.departFlight(f.flightId) : dispatchService.arriveFlight(f.flightId)),
                                f.canDepart ? `Chuyến ${f.droneCode ?? ""} đã khởi hành cùng ${f.orders.length} đơn.` : `Chuyến ${f.droneCode ?? ""} đã đến trạm nhận.`,
                                f.canDepart ? "Không xác nhận được khởi hành chuyến." : "Không xác nhận được chuyến đã đến.")}>
                              {busy === f.flightId ? "Đang xử lý…" : f.canDepart ? "Khởi hành" : "Đã đến trạm"}
                            </button>
                          ) : f.blockReason ? <small className="dd-block" title={f.blockReason}>{f.blockReason}</small> : null}
                        </span>
                      </li>
                    );
                  })}
                </ul>
              )}
            </>
          )}

          {activeTab === "orders" && (
            board.orders.length === 0 ? (
              <p className="ch-muted ch-pad">Không có đơn nào đang chờ điều phối trong phạm vi trạm của bạn.</p>
            ) : (
              <ul className="cx-list">
                {board.orders.map((row) => {
                  const d = row.dispatch;
                  const extra = [
                    d.originStationName && d.repositionKm ? `bay từ ${d.originStationName} (${d.repositionKm.toFixed(1)} km)` : null,
                    d.batchOrderCount && d.batchOrderCount > 1 ? `chung chuyến ${d.batchOrderCount} đơn` : null,
                    d.reservedChargerCode ? `sạc ${d.reservedChargerCode}` : null,
                  ].filter(Boolean).join(" · ");
                  return (
                    <li key={row.orderId} className="dd-row dd-order">
                      <span className="dd-code"><OrderViewLink orderId={row.orderId} className="order-view-link order-id">#{row.orderId.slice(0, 8)}</OrderViewLink></span>
                      <span className="dd-main">
                        <strong>{row.pickupStationName} → {row.dropoffStationName}</strong>
                        {banned(row.pickupStationName, row.dropoffStationName)}
                        <small>{d.message ?? extra}</small>
                      </span>
                      <span className="dd-main">
                        <strong>{d.droneCode ?? "Chưa có drone"}</strong>
                        <small>{d.message ? extra : d.waitMinutes ? `chờ ${formatMinutes(d.waitMinutes)}` : ""}</small>
                      </span>
                      <span className="dd-time">
                        <strong>{d.plannedDepartureAt ? `${clock(d.plannedDepartureAt)} → ${clock(d.plannedArrivalAt)}` : "—"}</strong>
                        <small>khởi hành → đến</small>
                      </span>
                      <span className={`dd-pill ${STAGE_TONE[d.stage]}`}>{STAGE_LABEL[d.stage]}</span>
                      <span className="dd-act">
                        {isOperator && row.orderStatus === "PREPARING" && d.stage !== "IN_FLIGHT" && (
                          <button type="button" className={`so-act ${d.assigned ? "" : "primary"}`} disabled={busy !== null}
                            onClick={() => void run(row.orderId, () => dispatchService.assign(row.orderId),
                              "Đã tính lại và phân công drone cho đơn.", "Không phân công được drone cho đơn.")}>
                            {busy === row.orderId ? "Đang xử lý…" : d.assigned ? "Tính lại" : "Điều phối ngay"}
                          </button>
                        )}
                      </span>
                    </li>
                  );
                })}
              </ul>
            )
          )}

          {activeTab === "fleet" && (
            <>
              <div className="cx-toolbar">
                <div className="ch-search-row cx-search">
                  <label htmlFor="dd-q" className="ch-sr">Tìm drone</label>
                  <Search size={16} aria-hidden="true" />
                  <input id="dd-q" value={fleetQuery} onChange={(e) => setFleetQuery(e.target.value)} placeholder="Tìm theo mã drone hoặc tên trạm" />
                </div>
                <div className="ch-chips" role="group" aria-label="Lọc drone theo trạng thái">
                  {FLEET_FILTERS.map(({ value, label }) => (
                    <button key={value} type="button" aria-pressed={fleetFilter === value} className={fleetFilter === value ? "on" : ""}
                      onClick={() => setFleetFilter(value)}>
                      {label}<span className="ch-count">{value === "ALL" ? fleet.length : count(value)}</span>
                    </button>
                  ))}
                </div>
              </div>
              {fleetShown.length === 0 ? (
                <p className="ch-muted ch-pad">Không có drone nào khớp bộ lọc.</p>
              ) : (
                <ul className="dd-fleet">
                  {fleetShown.slice((fleetPage - 1) * FLEET_PAGE, fleetPage * FLEET_PAGE).map((d) => {
                    const mission = missionOf.get(d.code);
                    const label = d.status === "IDLE" ? (mission ? "Chờ cất cánh" : "Rảnh") : DRONE_STATUS_LABEL[d.status];
                    const pct = Math.max(0, Math.min(100, d.batteryPercent));
                    return (
                      <li key={d.id} className={`dd-tile ${d.status.toLowerCase()}`}>
                        <div className="dd-tile-head"><strong>{d.code}</strong><span>{label}</span></div>
                        <div className={`dd-batt ${pct < 30 ? "low" : ""}`} aria-label={`Pin ${pct}%`}><span style={{ width: `${pct}%` }} /></div>
                        <small>{pct}% · {d.stationName ?? "Đang bay giữa các trạm"}</small>
                        {d.stationName && <NoFlyBadge ward={noFly.byName.get(d.stationName)} />}
                        {mission && (
                          <OrderViewLink orderId={mission.orderId} className="order-view-link dd-mission">
                            #{mission.orderId.slice(0, 8).toUpperCase()} · {mission.pickupStationName} → {mission.dropoffStationName}
                          </OrderViewLink>
                        )}
                      </li>
                    );
                  })}
                </ul>
              )}
              {fleetPages > 1 && (
                <nav className="cx-pager" aria-label="Phân trang drone">
                  <button type="button" className="ch-btn ghost" disabled={fleetPage === 1} onClick={() => setFleetPage((p) => p - 1)}>Trang trước</button>
                  <span>Trang {fleetPage} / {fleetPages} · {fleetShown.length} drone</span>
                  <button type="button" className="ch-btn ghost" disabled={fleetPage >= fleetPages} onClick={() => setFleetPage((p) => p + 1)}>Trang sau</button>
                </nav>
              )}
            </>
          )}

          <p className="dd-note"><Info size={14} aria-hidden="true" /> Mốc thời gian là ước tính theo công thức (đường chim bay, tốc độ trung bình, tốc độ sạc giả lập), chưa lấy từ drone thật.</p>
        </section>
      )}
    </div>
  );
}

function Stat({ label, value, tone }: { label: string; value: number; tone?: "ok" | "warn" | "bad" }) {
  return (
    <div className={`sm-stat ${tone ?? ""}`}>
      <strong>{value.toLocaleString("vi-VN")}</strong>
      <span>{label}</span>
    </div>
  );
}

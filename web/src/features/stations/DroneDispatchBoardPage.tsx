import { useCallback, useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import PageHeader from "../../components/ui/PageHeader";
import { formatMinutes } from "../../lib/formatDuration";
import {
  DRONE_STATUS_LABEL,
  FLIGHT_STATUS_LABEL,
  STAGE_LABEL,
  dispatchService,
  type DispatchBoard,
  type Flight,
  type FleetDrone,
} from "../../lib/dispatchService";
import { useAuth } from "../auth/AuthContext";
import "./stations.css";
import "./chargers.css";

const REFRESH_MS = 30000;
type FleetFilter = "ALL" | FleetDrone["status"];
const fleetFilters: { value: FleetFilter; label: string }[] = [
  { value: "ALL", label: "Tất cả" },
  { value: "IDLE", label: "Đang đỗ" },
  { value: "CHARGING", label: "Đang sạc" },
  { value: "IN_FLIGHT", label: "Đang vận chuyển" },
  { value: "MAINTENANCE", label: "Bảo trì" },
];
const clock = (iso: string | null) =>
  iso ? new Date(iso).toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit", hour12: false }) : "—";
const errorText = (e: unknown, fallback: string) => (e instanceof Error && e.message ? e.message : fallback);

/** Bảng điều phối drone cho nhân viên: đội drone dùng chung và các đơn đang chờ hoặc đã có drone. */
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
  const [fleetFilter, setFleetFilter] = useState<FleetFilter>("ALL");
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

  async function assign(orderId: string) {
    if (busy) return;
    setBusy(orderId);
    setActionError("");
    setMessage("");
    try {
      await dispatchService.assign(orderId);
      setMessage("Đã tính lại và phân công drone cho đơn.");
      load();
    } catch (e) {
      setActionError(errorText(e, "Không phân công được drone cho đơn."));
    } finally {
      setBusy(null);
    }
  }

  async function flightAction(flight: Flight, action: "depart" | "arrive") {
    if (busy) return;
    setBusy(flight.flightId);
    setActionError("");
    setMessage("");
    try {
      if (action === "depart") {
        await dispatchService.departFlight(flight.flightId);
        setMessage(`Chuyến ${flight.droneCode ?? ""} đã khởi hành cùng ${flight.orders.length} đơn.`);
      } else {
        await dispatchService.arriveFlight(flight.flightId);
        setMessage(`Chuyến ${flight.droneCode ?? ""} đã đến trạm nhận.`);
      }
      load();
    } catch (e) {
      setActionError(errorText(e, action === "depart" ? "Không xác nhận được khởi hành chuyến." : "Không xác nhận được chuyến đã đến."));
    } finally {
      setBusy(null);
    }
  }

  return (
    <div className="stations-page">
      <PageHeader
        title="Điều phối drone"
        subtitle="Drone dùng chung giữa các trạm: hệ thống chọn drone, đặt trước chỗ sạc ở trạm nhận và tính thời gian chờ."
        crumbs={["Trang chủ", "Điều phối drone"]}
      />
      <p className="sim-note">
        Mọi mốc thời gian là <strong>ước tính theo công thức</strong> (khoảng cách đường chim bay, tốc độ trung bình,
        tốc độ sạc giả lập), chưa lấy từ drone thật. Tự làm mới mỗi 30 giây.
      </p>
      <div className="station-toolbar">
        <button type="button" className="station-reload" disabled={loading} onClick={load}>
          {loading ? "Đang tải…" : "Tải lại"}
        </button>
        {updatedAt && (
          <span className="station-hint" role="status">
            Cập nhật lúc {updatedAt.toLocaleTimeString("vi-VN")}
          </span>
        )}
        <Link to="/stations/monitoring" className="station-reload">
          Giám sát trạm
        </Link>
      </div>
      {message && (
        <p role="status" className="station-success">
          {message}
        </p>
      )}
      {actionError && (
        <p role="alert" className="station-error">
          {actionError}
        </p>
      )}

      {error && !board ? (
        <div className="station-panel" role="alert">
          <p className="station-error">{error}</p>
        </div>
      ) : !board ? (
        <p role="status">Đang tải bảng điều phối…</p>
      ) : (
        <>
          <section className="station-panel">
            <h3>Chuyến bay ({flights.length})</h3>
            <p className="station-hint">
              Các đơn cùng tuyến được hệ thống tự ghép vào một chuyến (tối đa {flights[0]?.maxPayloadGrams ?? 5000} g mỗi
              drone). Nhân viên trạm (hoặc điều phối viên của trạm đó) chỉ cần xếp hàng lên drone rồi xác nhận một lần cho cả chuyến.
            </p>
            {flights.length === 0 ? (
              <p className="station-hint">Chưa có chuyến nào đang chờ khởi hành hoặc đang bay.</p>
            ) : (
              <div className="charger-grid">
                {flights.map((f) => {
                  const percent = Math.min(100, Math.round((f.totalGrams / f.maxPayloadGrams) * 100));
                  return (
                    <article key={f.flightId} className="charger-card">
                      <header>
                        <div>
                          <h4>Drone {f.droneCode ?? "—"}</h4>
                          <small className="muted">{f.pickupStationName} → {f.dropoffStationName}</small>
                        </div>
                      </header>
                      <p><strong>{FLIGHT_STATUS_LABEL[f.status]}</strong> · {f.orders.length} đơn</p>
                      <div className="fleet-battery" aria-label={`Tải ${percent}%`}>
                        <span style={{ width: `${percent}%` }} />
                      </div>
                      <small>Tải {(f.totalGrams / 1000).toFixed(1)} / {(f.maxPayloadGrams / 1000).toFixed(1)} kg</small>
                      <ul>
                        {f.orders.map((o) => (
                          <li key={o.orderId}>
                            <Link to={`/deliveries/${o.orderId}`}>Đơn {o.orderId.slice(0, 8)}…</Link>
                            {" · "}{o.weightGrams == null ? "chưa rõ khối lượng" : `${(o.weightGrams / 1000).toFixed(1)} kg`}
                          </li>
                        ))}
                      </ul>
                      <dl>
                        {f.plannedDepartureAt && (<><dt>Khởi hành</dt><dd>{clock(f.plannedDepartureAt)}</dd></>)}
                        {f.plannedArrivalAt && (<><dt>Đến trạm nhận</dt><dd>{clock(f.plannedArrivalAt)}</dd></>)}
                        {f.status === "ASSIGNED" && f.waitMinutes > 0 && (
                          <><dt>Thời gian chờ</dt><dd>{formatMinutes(f.waitMinutes)}</dd></>
                        )}
                      </dl>
                      {f.blockReason && <p className="station-hint">{f.blockReason}</p>}
                      {(f.canDepart || f.canArrive) && (
                        <div className="station-actions">
                          <button type="button" className="station-primary" disabled={busy !== null}
                            onClick={() => void flightAction(f, f.canDepart ? "depart" : "arrive")}>
                            {busy === f.flightId ? "Đang xử lý…"
                              : f.canDepart ? `Xác nhận khởi hành chuyến (${f.orders.length} đơn)`
                              : "Xác nhận chuyến đã đến trạm"}
                          </button>
                        </div>
                      )}
                    </article>
                  );
                })}
              </div>
            )}
          </section>

          <section className="station-panel">
            <h3>Đội drone ({board.fleet.length})</h3>
            <div className="fleet-filters" role="group" aria-label="Lọc drone theo trạng thái">
              {fleetFilters.map(({ value, label }) => {
                const count = value === "ALL" ? board.fleet.length : board.fleet.filter((drone) => drone.status === value).length;
                return <button key={value} type="button" aria-pressed={fleetFilter === value}
                  onClick={() => setFleetFilter(value)}>{label} <strong>{count}</strong></button>;
              })}
            </div>
            {board.fleet.length === 0 ? (
              <p className="station-hint">Hệ thống chưa có drone.</p>
            ) : board.fleet.every((drone) => fleetFilter !== "ALL" && drone.status !== fleetFilter) ? (
              <p className="station-hint">Không có drone ở trạng thái này.</p>
            ) : (
              <ul className="idle-drones">
                {board.fleet.filter((d) => fleetFilter === "ALL" || d.status === fleetFilter).map((d) => {
                  const assigned = board.orders.find((row) => row.dispatch.droneCode === d.code &&
                    (row.dispatch.stage === "ASSIGNED" || row.dispatch.stage === "IN_FLIGHT"));
                  const label = d.status === "IDLE" ? (assigned ? "Đã phân công, chờ cất cánh" : "Rảnh tại trạm")
                    : d.status === "IN_FLIGHT" ? "Đang vận chuyển" : DRONE_STATUS_LABEL[d.status];
                  return <li key={d.id} className={`fleet-drone fleet-drone--${d.status.toLowerCase()}`}>
                    <div className="fleet-drone-head"><strong>{d.code}</strong><span>{label}</span></div>
                    <div className="fleet-battery" aria-label={`Pin ${d.batteryPercent}%`}>
                      <span style={{ width: `${Math.max(0, Math.min(100, d.batteryPercent))}%` }} />
                    </div>
                    <small>🔋 {d.batteryPercent}% · {d.stationName ?? "Đang bay giữa các trạm"}</small>
                    {assigned && <div className="fleet-mission">
                      <Link to={`/deliveries/${assigned.orderId}`}>Đơn {assigned.orderId.slice(0, 8)}…</Link>
                      <span>{assigned.pickupStationName} → {assigned.dropoffStationName}</span>
                      {assigned.dispatch.plannedArrivalAt && <small>Đến dự kiến: {clock(assigned.dispatch.plannedArrivalAt)}</small>}
                    </div>}
                    {d.status === "IN_FLIGHT" && !assigned &&
                      <small>Chuyến bay ngoài phạm vi đơn được xem của tài khoản này.</small>}
                    {d.status === "MAINTENANCE" && <small>Không nhận nhiệm vụ mới.</small>}
                  </li>;
                })}
              </ul>
            )}
          </section>

          <section className="station-panel">
            <h3>Đơn cần hoặc đã có drone ({board.orders.length})</h3>
            {board.orders.length === 0 ? (
              <p className="station-hint">Không có đơn nào đang chờ điều phối trong phạm vi trạm của bạn.</p>
            ) : (
              <div className="charger-grid">
                {board.orders.map((row) => {
                  const d = row.dispatch;
                  return (
                    <article key={row.orderId} className="charger-card">
                      <header>
                        <div>
                          <h4>
                            <Link to={`/deliveries/${row.orderId}`}>Đơn {row.orderId.slice(0, 8)}…</Link>
                          </h4>
                          <small className="muted">
                            {row.pickupStationName} → {row.dropoffStationName}
                          </small>
                        </div>
                      </header>
                      <p>
                        <strong>{STAGE_LABEL[d.stage]}</strong>
                      </p>
                      {d.message && <p className="station-hint">{d.message}</p>}
                      <dl>
                        {d.droneCode && (
                          <>
                            <dt>Drone</dt>
                            <dd>
                              {d.droneCode}
                              {d.originStationName ? ` (từ ${d.originStationName})` : ""}
                            </dd>
                          </>
                        )}
                        {d.repositionKm ? (
                          <>
                            <dt>Bay tới trạm gửi</dt>
                            <dd>{d.repositionKm.toFixed(1)} km</dd>
                          </>
                        ) : null}
                        {d.waitReason === "BATCHING" && d.waitMinutes != null && (
                          <>
                            <dt>Chờ ghép đơn</dt>
                            <dd>tối đa {formatMinutes(d.waitMinutes)}</dd>
                          </>
                        )}
                        {d.batchOrderCount != null && d.batchOrderCount > 1 && (
                          <>
                            <dt>Đi chung chuyến</dt>
                            <dd>
                              {d.batchOrderCount} đơn
                              {d.batchPayloadGrams != null && d.maxPayloadGrams != null
                                ? ` (${(d.batchPayloadGrams / 1000).toFixed(1)}/${(d.maxPayloadGrams / 1000).toFixed(1)} kg)`
                                : ""}
                            </dd>
                          </>
                        )}
                        {d.reservedChargerCode && (
                          <>
                            <dt>Chỗ sạc đặt trước</dt>
                            <dd>{d.reservedChargerCode}</dd>
                          </>
                        )}
                        {d.waitMinutes != null && (
                          <>
                            <dt>Thời gian chờ</dt>
                            <dd>{d.waitMinutes === 0 ? "Không chờ" : formatMinutes(d.waitMinutes)}</dd>
                          </>
                        )}
                        {d.plannedDepartureAt && (
                          <>
                            <dt>Khởi hành</dt>
                            <dd>{clock(d.plannedDepartureAt)}</dd>
                            <dt>Đến trạm nhận</dt>
                            <dd>{clock(d.plannedArrivalAt)}</dd>
                          </>
                        )}
                      </dl>
                      {isOperator && row.orderStatus === "PREPARING" && d.stage !== "IN_FLIGHT" && (
                        <div className="station-actions">
                          <button
                            type="button"
                            className="station-primary"
                            disabled={busy !== null}
                            onClick={() => void assign(row.orderId)}
                          >
                            {busy === row.orderId
                              ? "Đang xử lý…"
                              : d.assigned
                                ? "Tính lại điều phối"
                                : "Điều phối ngay"}
                          </button>
                        </div>
                      )}
                    </article>
                  );
                })}
              </div>
            )}
          </section>
        </>
      )}
    </div>
  );
}

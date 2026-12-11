import { CalendarClock, Drone, ExternalLink, House, Package, Store, User, X } from "lucide-react";
import { lazy, Suspense, useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { Link } from "react-router-dom";
import { dispatchService, type DispatchView } from "../../lib/dispatchService";
import { droneFallback, etaText, money, pickupMethodLabel, shortCode } from "../../lib/customerOrder";
import { orderService, type OrderDetail } from "../../lib/orderService";
import { formatWeight } from "../../lib/packageService";
import { trackingService, type Tracking } from "../../lib/trackingService";
import { useOrderRealtime } from "../../lib/useOrderRealtime";
import { useAuth } from "../auth/AuthContext";
import { stationPoint, stationService, type Station } from "../../lib/stationService";
import ConfirmDeliveryPanel from "./ConfirmDeliveryPanel";
import { ReceiveActions } from "./CustomerOrderDetail";
import OrderFailurePanel from "./OrderFailurePanel";
import OrderReviewActions, { type StationPair } from "./OrderReviewActions";
import OrderScheduleActions from "./OrderScheduleActions";
import OrderStationActions from "./OrderStationActions";
import PriceProposalPanel from "./PriceProposalPanel";
import ReceiptPanel from "./ReceiptPanel";
import "./orders.css";

// Bản đồ khá nặng: chỉ tải khi mở cửa sổ.
const DroneRouteMap = lazy(() => import("../../components/map/DroneRouteMap"));

interface Data {
  order: OrderDetail;
  tracking: Tracking;
  dispatch: DispatchView | null;
}

const when = (iso: string) => new Date(iso).toLocaleString("vi-VN", { hour: "2-digit", minute: "2-digit", day: "2-digit", month: "2-digit" });

/**
 * Thay cho <Link to="/deliveries/:id">: bấm thì mở cửa sổ xem nhanh tại chỗ, không chuyển trang.
 * Cửa sổ được gắn thẳng vào <body> để không bị khung cha (overflow, transform) cắt mất.
 */
export function OrderViewLink({ orderId, children, className = "order-view-link" }: { orderId: string; children?: ReactNode; className?: string }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button type="button" className={className} onClick={() => setOpen(true)}>
        {children ?? "Xem chi tiết"}
      </button>
      {open && createPortal(<OrderQuickViewDialog orderId={orderId} onClose={() => setOpen(false)} />, document.body)}
    </>
  );
}

/**
 * Cửa sổ đơn hàng dùng chung cho mọi vai trò: bản đồ drone mô phỏng, thông tin rút gọn, vài mốc gần nhất,
 * và (với nhân viên) khung xử lý đúng việc của vai trò ở trạng thái hiện tại: duyệt, lên lịch, báo thất bại /
 * hoàn hàng, xác nhận giao. Xử lý xong thì báo `onChanged` để danh sách phía sau tải lại.
 */
export default function OrderQuickViewDialog({ orderId, onClose, onChanged }: {
  orderId: string;
  onClose: () => void;
  onChanged?: (message: string) => void;
}) {
  const [data, setData] = useState<Data | null>(null);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const { user } = useAuth();
  const isCustomer = user?.role === "CUSTOMER";
  const [stations, setStations] = useState<Map<string, Station>>(new Map());
  useEffect(() => {
    if (isCustomer) return;
    stationService.list().then((l) => setStations(new Map(l.map((s) => [s.id, s])))).catch(() => {});
  }, [isCustomer]);
  const closeRef = useRef<HTMLButtonElement>(null);

  const load = useCallback(() => {
    Promise.all([
      orderService.get(orderId),
      trackingService.get(orderId),
      dispatchService.forOrder(orderId).catch(() => null), // giờ bay là thông tin phụ
    ])
      .then(([order, tracking, dispatch]) => {
        setData({ order, tracking, dispatch });
        setError("");
      })
      .catch((e: unknown) => setError(e instanceof Error ? e.message : "Không tải được đơn."));
  }, [orderId]);
  useEffect(load, [load]);
  useOrderRealtime(orderId, { onEvent: load, onResync: load }); // drone khởi hành / tới trạm thì cập nhật ngay

  useEffect(() => {
    closeRef.current?.focus();
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && onClose();
    document.addEventListener("keydown", onKey);
    const overflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    return () => {
      document.removeEventListener("keydown", onKey);
      document.body.style.overflow = overflow;
    };
  }, [onClose]);

  const order = data?.order;
  const pkg = order?.package;
  // Đơn chờ duyệt chưa chốt trạm: vẽ trước đường bay của cặp trạm điều phối viên đang chọn.
  const [chosen, setChosen] = useState<StationPair | null>(null);
  const planning = order?.status === "PENDING" && chosen;
  const from = planning ? stationPoint(stations.get(chosen.pickup)) : data?.tracking.pickup;
  const to = planning ? stationPoint(stations.get(chosen.dropoff)) : data?.tracking.dropoff;

  return (
    <div className="rv-backdrop" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div className="rv-dialog" role="dialog" aria-modal="true" aria-labelledby="qv-title">
        <header className="rv-head">
          <div>
            <h2 id="qv-title">
              Đơn {shortCode(orderId)}{" "}
              {order && <span className={`badge st-${order.status.toLowerCase()}`}>{order.statusLabel}</span>}
            </h2>
            {order && <small>Tạo lúc {new Date(order.createdAt).toLocaleString("vi-VN")}</small>}
          </div>
          <button ref={closeRef} type="button" className="rv-close" aria-label="Đóng" onClick={onClose}>
            <X size={18} />
          </button>
        </header>

        {error && !data ? (
          <div className="rv-body" role="alert">
            {error} <button type="button" onClick={load}>Thử lại</button>
          </div>
        ) : !data || !order ? (
          <p className="rv-body muted" role="status">Đang tải đơn…</p>
        ) : (
          <div className="rv-body">
            {notice && <p className="qv-notice" role="status">{notice}</p>}
            {isCustomer && order.status === "AWAITING_PICKUP" && (
              <ReceiveActions order={order} onChanged={(message) => { setNotice(message); load(); onChanged?.(message); }} />
            )}
            {!isCustomer && user && (
              <StaffActions
                order={order}
                role={user.role}
                stationName={(sid) => (sid ? stations.get(sid)?.name ?? "trạm" : "—")}
                onDone={(message) => { setNotice(message); load(); onChanged?.(message); }}
                onReload={load}
                onStationsChange={setChosen}
              />
            )}
            <div className="qv-map">
              <Suspense fallback={<div className="qv-map-loading">Đang tải bản đồ…</div>}>
                <DroneRouteMap
                  pickup={from ?? data.tracking.pickup}
                  dropoff={to ?? data.tracking.dropoff}
                  route={from || to ? undefined : data.tracking.route?.waypoints}
                  status={order.status}
                  departureAt={data.dispatch?.plannedDepartureAt}
                  arrivalAt={data.dispatch?.plannedArrivalAt}
                />
              </Suspense>
              <span className="qv-eta">
                <CalendarClock size={14} aria-hidden="true" /> {etaText(order.status, data.tracking, data.dispatch)}
              </span>
            </div>

            <div className="qv-drone">
              <Drone size={18} aria-hidden="true" />
              <div>
                <strong>{data.dispatch?.message || droneFallback(order.status)}</strong>
                <small>
                  {planning && from?.name ? "Dự kiến: " : ""}
                  {from?.name ?? "Trạm gửi chưa chọn"} → {to?.name ?? "Trạm nhận chưa chọn"}
                  {data.dispatch?.droneCode ? ` · Drone ${data.dispatch.droneCode}` : ""}
                  {data.dispatch?.batchOrderCount && data.dispatch.batchOrderCount > 1
                    ? ` · bay chung ${data.dispatch.batchOrderCount} đơn` : ""}
                </small>
              </div>
            </div>

            <div className="rv-grid">
              <section className="rv-box">
                <h3><User size={15} aria-hidden="true" /> Người gửi</h3>
                <strong>{order.pickup?.name ?? "—"}</strong>
                <span>{order.pickup?.phone}</span>
                <span className="muted">{order.pickup?.addressLine}</span>
              </section>
              <section className="rv-box">
                <h3><User size={15} aria-hidden="true" /> Người nhận</h3>
                <strong>{order.recipient.name}</strong>
                <span>{order.recipient.phone}</span>
                <span className="muted">{order.recipient.addressLine}</span>
              </section>
              <section className="rv-box">
                <h3><Package size={15} aria-hidden="true" /> Gói hàng</h3>
                {pkg ? (
                  <>
                    <strong>{pkg.description}</strong>
                    <span>{formatWeight(pkg.weightGrams)} · {pkg.lengthCm}×{pkg.widthCm}×{pkg.heightCm} cm</span>
                  </>
                ) : <span className="muted">Chưa có thông tin</span>}
              </section>
              <section className="rv-box">
                <h3>{order.pickupMethod === "HOME_PICKUP" ? <House size={15} aria-hidden="true" /> : <Store size={15} aria-hidden="true" />} Giao kiện & cước</h3>
                <strong>{pickupMethodLabel(order.pickupMethod)}</strong>
                <span>Cước: {order.price ? money(order.price.totalFee) : "—"}</span>
                {data.tracking.attempt && (
                  <span className="muted">Lần giao {data.tracking.attempt.attemptNo} · khung {when(data.tracking.attempt.slotStart)}</span>
                )}
              </section>
            </div>

            {data.tracking.timeline.length > 0 && (
              <section className="qv-history" aria-label="Mốc gần nhất">
                <h3>Mốc gần nhất</h3>
                <ol>
                  {[...data.tracking.timeline].reverse().slice(0, 4).map((t) => (
                    <li key={t.eventId}>
                      <span>{t.toStatusLabel}{t.reason ? ` · ${t.reason}` : ""}</span>
                      <small>{when(t.occurredAt)}</small>
                    </li>
                  ))}
                </ol>
              </section>
            )}

            <Link className="rv-more" to={`/deliveries/${order.id}`} onClick={onClose}>
              {isCustomer ? "Mở trang đơn đầy đủ" : "Mở trang xử lý đầy đủ"} <ExternalLink size={14} aria-hidden="true" />
            </Link>
          </div>
        )}
      </div>
    </div>
  );
}

/** Việc nhân viên làm được với đơn ở trạng thái hiện tại (giống trang chi tiết nhân viên, gọn trong cửa sổ). */
function StaffActions({ order, role, stationName, onDone, onReload, onStationsChange }: {
  order: OrderDetail;
  role: string;
  stationName: (id: string | null) => string;
  onDone: (message: string) => void;
  onReload: () => void;
  onStationsChange: (stations: StationPair) => void;
}) {
  const done = (_o: unknown, message: string) => onDone(message);
  return (
    <div className="qv-actions">
      <PriceProposalPanel key={`p:${order.version}`} order={order} isCustomer={false} stationName={stationName} onAccepted={onDone} />
      {role === "DISPATCHER" && order.status === "PENDING" && (
        <OrderReviewActions key={`r:${order.version}`} order={order} onReviewed={done} onReload={onReload}
          onStationsChange={onStationsChange} />
      )}
      {role === "DISPATCHER" && (order.status === "APPROVED" || order.status === "FAILED") && (
        <OrderScheduleActions key={`s:${order.version}`} order={order} onScheduled={done} onReload={onReload} />
      )}
      {role === "DISPATCHER" && ["APPROVED", "SCHEDULED", "FAILED"].includes(order.status) && (
        <OrderStationActions key={`st:${order.version}`} order={order} stationName={stationName} onChanged={done} onReload={onReload} />
      )}
      {role === "STATION_OPERATOR" && order.status === "SCHEDULED" && (
        <ReceiptPanel key={`rc:${order.version}`} order={order} onReceived={onDone} onReload={onReload} />
      )}
      {role === "STATION_OPERATOR" && order.status === "AWAITING_PICKUP" && (
        <ConfirmDeliveryPanel key={`c:${order.version}`} order={order} onConfirmed={onDone} onReload={onReload} />
      )}
      <OrderFailurePanel key={`f:${order.version}`} order={order} onChanged={done} onReload={onReload} />
    </div>
  );
}

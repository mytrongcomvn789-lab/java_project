import { ArrowLeft, Bot, CalendarClock, Drone, House, MapPin, PencilLine, Store, TriangleAlert, X } from "lucide-react";
import { lazy, Suspense, useCallback, useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import SecureImage from "../../components/ui/SecureImage";
import { ApiRequestError } from "../../lib/apiClient";
import {
  ddmmyyyy,
  droneFallback,
  etaText,
  hhmm,
  km,
  money,
  pickupMethodLabel,
  shortCode,
} from "../../lib/customerOrder";
import { dispatchService, type DispatchView } from "../../lib/dispatchService";
import { explainOrderError } from "../../lib/orderErrors";
import { ifMatchOf, orderService, type OrderDetail } from "../../lib/orderService";
import { formatWeight } from "../../lib/packageService";
import { stationService, type Station } from "../../lib/stationService";
import { trackingService, type Tracking } from "../../lib/trackingService";
import { useOrderRealtime } from "../../lib/useOrderRealtime";
import { StatusPill, TrackSteps } from "../customer/CustomerUi";
import "../customer/customer-pages.css";
import DeliveryEvidencePanel from "./DeliveryEvidencePanel";
import OrderIssuePanel, { hasDeliveryIssue } from "./OrderIssuePanel";
import OrderSummaryPanel from "./OrderSummaryPanel";
import PriceProposalPanel from "./PriceProposalPanel";

// Thư viện bản đồ khá nặng: chỉ tải khi mở trang.
const DroneRouteMap = lazy(() => import("../../components/map/DroneRouteMap"));

const TIER = { SMALL: "Nhỏ", MEDIUM: "Vừa", BULKY: "Cồng kềnh" } as const;
const when = (iso: string) => `${hhmm(iso)} · ${ddmmyyyy(iso)}`;

interface Data {
  order: OrderDetail;
  tracking: Tracking;
  dispatch: DispatchView | null;
}

/** Trang chi tiết đơn của khách: chỉ thông tin khách cần, không có dữ liệu vận hành nội bộ. */
export default function CustomerOrderDetail({ id, initialNotice }: { id: string; initialNotice?: string }) {
  const [data, setData] = useState<Data | null>(null);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState(initialNotice ?? "");
  const [stations, setStations] = useState<Map<string, Station>>(new Map());

  const load = useCallback(() => {
    Promise.all([
      orderService.get(id),
      trackingService.get(id),
      dispatchService.forOrder(id).catch(() => null), // giờ bay dự kiến là thông tin phụ
    ])
      .then(([order, tracking, dispatch]) => {
        setData({ order, tracking, dispatch });
        setError("");
      })
      .catch((e) =>
        setError(
          e instanceof ApiRequestError && e.status === 404
            ? "Không tìm thấy đơn hoặc bạn không có quyền xem đơn này."
            : "Không tải được đơn. Hãy kiểm tra kết nối rồi thử lại.",
        ),
      );
  }, [id]);

  useEffect(() => {
    load();
    const timer = window.setInterval(load, 30_000);
    return () => window.clearInterval(timer);
  }, [load]);
  useEffect(() => {
    stationService.list().then((l) => setStations(new Map(l.map((s) => [s.id, s])))).catch(() => {});
  }, []);
  useOrderRealtime(id, { onEvent: load, onResync: load });

  if (error && !data)
    return (
      <div className="ch cod">
        <Link className="cod-back" to="/deliveries"><ArrowLeft size={16} aria-hidden="true" /> Đơn của tôi</Link>
        <div className="ch-alert" role="alert">{error} <button type="button" onClick={load}>Thử lại</button></div>
      </div>
    );
  if (!data) return <div className="ch cod"><p className="ch-muted">Đang tải đơn…</p></div>;

  const { order, tracking, dispatch } = data;
  const method = order.pickupMethod ?? "DROP_OFF";
  // Đơn chờ duyệt chưa có trạm chính thức: dùng trạm gợi ý (trạm khách chọn mang kiện đến, hoặc trạm gần nhất).
  const pickupStationKey = order.pickupStationId ?? order.suggestedPickupStationId ?? null;
  const pickupStation = pickupStationKey ? stations.get(pickupStationKey) : undefined;
  const dropoffStation = order.dropoffStationId ? stations.get(order.dropoffStationId) : undefined;
  const fromName = tracking.pickup.name ?? "Trạm gửi (chờ điều phối chọn)";
  const toName = tracking.dropoff.name ?? "Trạm nhận (chờ điều phối chọn)";

  return (
    <div className="ch cod">
      <Link className="cod-back" to="/deliveries"><ArrowLeft size={16} aria-hidden="true" /> Đơn của tôi</Link>
      {notice && <div className="ch-success" role="status">{notice}</div>}

      <PriceProposalPanel
        key={`proposal:${order.id}:${order.version}`}
        order={order}
        isCustomer
        stationName={(sid) => (sid ? stations.get(sid)?.name ?? "trạm mới" : "—")}
        onAccepted={(message) => {
          setNotice(message);
          load();
        }}
      />

      <header className="cod-head">
        <div>
          <p className="ch-eyebrow">Đơn giao hàng</p>
          <h1>{shortCode(order.id)}</h1>
          <p className="ch-muted">Đặt lúc {when(order.createdAt)}</p>
        </div>
        <StatusPill status={order.status} label={order.statusLabel} />
      </header>

      <div className="cod-grid">
        <div className="cod-main">
          <section className="ch-card" aria-label="Hành trình">
            <div className="ch-map cod-map">
              <Suspense fallback={<div className="ch-map-loading">Đang tải bản đồ…</div>}>
                <DroneRouteMap
                  pickup={tracking.pickup}
                  dropoff={tracking.dropoff}
                  route={tracking.route?.waypoints}
                  status={order.status}
                  departureAt={dispatch?.plannedDepartureAt}
                  arrivalAt={dispatch?.plannedArrivalAt}
                />
              </Suspense>
              <span className="ch-eta">
                <CalendarClock size={14} aria-hidden="true" /> {etaText(order.status, tracking, dispatch)}
              </span>
            </div>
            <h2 className="cod-title">Hành trình</h2>
            <TrackSteps status={order.status} statusLabel={order.statusLabel} createdAt={order.createdAt}
              tracking={tracking} dispatch={dispatch} pickupMethod={method} />
          </section>

          <section className="ch-card cod-info" aria-label="Thông tin đơn">
            <div>
              <h3>Người gửi</h3>
              {order.pickup ? (
                <>
                  <p><strong>{order.pickup.name}</strong> · {order.pickup.phone}</p>
                  <p>{order.pickup.addressLine}</p>
                </>
              ) : <p className="ch-muted">Đơn tạo trước khi có địa chỉ lấy hàng.</p>}
              <p className="cod-chip">{method === "HOME_PICKUP" ? <House size={14} /> : <Store size={14} />} {pickupMethodLabel(method)}</p>
            </div>
            <div>
              <h3>Người nhận</h3>
              <p><strong>{order.recipient.name}</strong> · {order.recipient.phone}</p>
              <p>{order.recipient.addressLine}</p>
            </div>
            <div>
              <h3>Gói hàng</h3>
              {order.package ? (
                <>
                  <p><strong>{order.package.description}</strong></p>
                  <p className="ch-muted">
                    {formatWeight(order.package.weightGrams)} · {order.package.lengthCm} × {order.package.widthCm} × {order.package.heightCm} cm
                  </p>
                  {order.package.photoFileIds.length > 0 && (
                    <ul className="cod-photos">
                      {order.package.photoFileIds.map((fid, i) => (
                        <li key={fid}><SecureImage fileId={fid} alt={`Ảnh gói hàng ${i + 1}`} className="cod-photo" /></li>
                      ))}
                    </ul>
                  )}
                </>
              ) : <p className="ch-muted">—</p>}
            </div>
            <div>
              <h3>Cước phí</h3>
              {order.price ? (
                <dl className="cod-fee">
                  <div><dt>Phí cơ bản</dt><dd>{money(order.price.baseFee)}</dd></div>
                  <div><dt>Loại kiện ({TIER[order.price.tier]})</dt><dd>{money(order.price.categoryFee)}</dd></div>
                  <div><dt>Quãng đường {km(order.price.distanceKm)}</dt><dd>{money(order.price.distanceFee)}</dd></div>
                  <div className="total"><dt>Tổng</dt><dd>{money(order.price.totalFee)}</dd></div>
                </dl>
              ) : <p className="ch-muted">Đơn tạo trước khi có bảng giá.</p>}
              <p className="ch-note">Giá demo theo khoảng cách giữa hai trạm, chưa thu tiền.</p>
            </div>
          </section>

          {order.status === "DELIVERED" && <DeliveryEvidencePanel orderId={order.id} />}

          {hasDeliveryIssue(order.status) && (
            <OrderIssuePanel key={`issue:${order.id}:${order.version}`} orderId={order.id}
              status={order.status} version={order.version} />
          )}

          <OrderSummaryPanel orderId={order.id} status={order.status} version={order.version}
            pickupAddress={order.pickup?.addressLine ?? null} />

          <details className="ch-card cod-history">
            <summary>Lịch sử cập nhật ({tracking.timeline.length})</summary>
            <ol>
              {[...tracking.timeline].reverse().map((t) => (
                <li key={t.eventId}>
                  <strong>{t.toStatusLabel}</strong>
                  <span className="ch-muted">{when(t.occurredAt)}</span>
                  {t.reason && <p>{t.reason}</p>}
                </li>
              ))}
            </ol>
          </details>
        </div>

        <aside className="cod-side">
          <section className="ch-card cod-summary" aria-label="Tóm tắt đơn">
            <EtaBlock order={order} tracking={tracking} dispatch={dispatch} />

            <div className="ch-drone">
              <span className="ch-drone-icon"><Drone size={20} aria-hidden="true" /></span>
              <div>
                <strong>{dispatch?.message || droneFallback(order.status)}</strong>
                <small>
                  {dispatch?.batchOrderCount && dispatch.batchOrderCount > 1
                    ? `Bay chung chuyến với ${dispatch.batchOrderCount - 1} đơn khác`
                    : `${fromName} → ${toName}`}
                </small>
              </div>
            </div>

            <HandoverBlock order={order} tracking={tracking} stationName={pickupStation?.name ?? tracking.pickup.name}
              stationAddress={pickupStation?.address ?? null} />

            <div className="cod-row">
              <MapPin size={16} aria-hidden="true" />
              <div>
                <strong>Nhận hàng tại {toName}</strong>
                <small>{dropoffStation?.address ?? "Người nhận tới trạm để lấy kiện."}</small>
              </div>
            </div>

            {order.status === "PENDING" && (
              <CustomerActions order={order} onChanged={(message) => { setNotice(message); load(); }} />
            )}
            {order.status === "AWAITING_PICKUP" && (
              <ReceiveActions order={order} onChanged={(message) => { setNotice(message); load(); }} />
            )}
            <Link className="ch-btn ghost" to={`/assistant?orderId=${order.id}`}><Bot size={15} aria-hidden="true" /> Hỏi trợ lý AI về đơn này</Link>
          </section>

        </aside>
      </div>
    </div>
  );
}

/** Mốc giờ quan trọng nhất, in to ở đầu cột phải. */
function EtaBlock({ order, tracking, dispatch }: Data) {
  let label = "Trạng thái";
  let value = order.statusLabel;
  if (order.status === "IN_TRANSIT" && dispatch?.plannedArrivalAt) {
    label = "Dự kiến đến trạm nhận";
    value = hhmm(dispatch.plannedArrivalAt);
  } else if ((order.status === "SCHEDULED" || order.status === "PREPARING") && tracking.attempt) {
    label = "Khung giờ giao";
    value = `${hhmm(tracking.attempt.slotStart)}–${hhmm(tracking.attempt.slotEnd)}`;
  } else if (order.status === "AWAITING_PICKUP") {
    label = "Kiện đã tới trạm";
    value = "Chờ bạn nhận";
  } else if (order.status === "DELIVERED") {
    label = "Đã giao";
    value = hhmm(order.updatedAt);
  } else if (order.status === "PENDING") {
    label = "Đơn mới";
    value = "Chờ duyệt";
  }
  return (
    <div className="cod-eta">
      <small>{label}</small>
      <strong>{value}</strong>
    </div>
  );
}

/** Việc giao kiện cho trạm gửi: khách tự mang tới, hoặc nhân viên tới lấy tại nhà. */
function HandoverBlock({ order, tracking, stationName, stationAddress }: {
  order: OrderDetail; tracking: Tracking; stationName: string | null; stationAddress: string | null;
}) {
  const home = (order.pickupMethod ?? "DROP_OFF") === "HOME_PICKUP";
  const received = ["PREPARING", "IN_TRANSIT", "AWAITING_PICKUP", "DELIVERED"].includes(order.status);
  const slot = tracking.attempt;
  let title: string;
  let detail: string;
  if (received) {
    title = "Trạm đã nhận kiện";
    detail = stationName ? `Kiện đang ở luồng giao từ ${stationName}.` : "Kiện đã vào luồng giao.";
  } else if (home) {
    title = "Nhân viên sẽ tới lấy kiện";
    detail = slot
      ? `Tại ${order.pickup?.addressLine ?? "địa chỉ lấy hàng"}, trong khung ${hhmm(slot.slotStart)}–${hhmm(slot.slotEnd)}.`
      : `Tại ${order.pickup?.addressLine ?? "địa chỉ lấy hàng"}, sau khi đơn được lên lịch.`;
  } else {
    title = stationName ? `Mang kiện tới ${stationName}` : "Mang kiện tới trạm gửi";
    detail = slot
      ? `Trước ${hhmm(slot.slotStart)} ngày ${ddmmyyyy(slot.slotStart)}.${stationAddress ? ` Địa chỉ: ${stationAddress}.` : ""}`
      : "Trạm gửi và giờ mang tới sẽ có sau khi điều phối duyệt và lên lịch.";
  }
  return (
    <div className={`cod-row ${received ? "" : "todo"}`}>
      {home ? <House size={16} aria-hidden="true" /> : <Store size={16} aria-hidden="true" />}
      <div>
        <strong>{title}</strong>
        <small>{detail}</small>
      </div>
    </div>
  );
}

/** Sửa / hủy khi đơn còn chờ duyệt. Backend kiểm tra lại quyền, trạng thái và phiên bản (If-Match). */
function CustomerActions({ order, onChanged }: { order: OrderDetail; onChanged: (message: string) => void }) {
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const inFlight = useRef(false);

  async function cancel() {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setError("");
    try {
      await orderService.cancel(order.id, ifMatchOf(order));
      onChanged("Đã hủy đơn.");
    } catch (e) {
      setError(explainOrderError(e).message);
      setConfirming(false);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <div className="cod-actions">
      <p className="ch-note">Bạn sửa hoặc hủy được cho tới khi điều phối viên duyệt.</p>
      {error && <p className="ch-field-error" role="alert">{error}</p>}
      {confirming ? (
        <div className="cod-confirm" role="alertdialog" aria-label="Xác nhận hủy đơn">
          <span>Hủy đơn này? Không hoàn tác được.</span>
          <button type="button" className="ch-btn danger" disabled={busy} onClick={() => void cancel()}>
            {busy ? "Đang hủy…" : "Hủy đơn"}
          </button>
          <button type="button" className="ch-btn ghost" disabled={busy} onClick={() => setConfirming(false)}>Giữ đơn</button>
        </div>
      ) : (
        <div className="ch-actions">
          <Link className="ch-btn ghost" to={`/deliveries/${order.id}/edit`}><PencilLine size={15} aria-hidden="true" /> Sửa đơn</Link>
          <button type="button" className="ch-btn ghost" onClick={() => setConfirming(true)}><X size={15} aria-hidden="true" /> Hủy đơn</button>
        </div>
      )}
    </div>
  );
}

const ISSUE_KINDS = ["Người nhận chưa thể đến lấy", "Sai thông tin người nhận", "Người nhận báo hàng hỏng, thiếu", "Khác"];

/**
 * Kiện đã tới trạm nhận: người gửi chỉ theo dõi. Nhân viên trạm trao kiện cho người nhận và xác nhận,
 * đơn tự sang Đã giao. Nếu có vấn đề, người gửi bấm "Báo sự cố" để điều phối xử lý.
 */
export function ReceiveActions({ order, onChanged }: { order: OrderDetail; onChanged: (message: string) => void }) {
  const [mode, setMode] = useState<"idle" | "issue">("idle");
  const [kind, setKind] = useState(ISSUE_KINDS[0]);
  const [detail, setDetail] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const inFlight = useRef(false);

  async function run(job: () => Promise<unknown>, message: string) {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setError("");
    try {
      await job();
      onChanged(message);
    } catch (e) {
      setError(explainOrderError(e).message);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  const note = detail.trim() ? `${kind}. ${detail.trim()}` : kind;
  const needDetail = kind === "Khác" && !detail.trim();

  return (
    <div className="cod-actions">
      <p className="ch-note">
        Kiện đã tới trạm nhận, đang chờ <strong>{order.recipient.name}</strong> đến lấy. Nhân viên trạm sẽ xác nhận
        khi trao kiện, đơn tự chuyển sang Đã giao.
      </p>
      {error && <p className="ch-field-error" role="alert">{error}</p>}
      {mode === "issue" ? (
        <form className="cod-issue" aria-label="Báo sự cố"
          onSubmit={(e) => {
            e.preventDefault();
            if (needDetail) return setError("Hãy mô tả sự cố.");
            void run(() => orderService.reportIssue(order.id, ifMatchOf(order), note),
              "Đã gửi sự cố. Điều phối viên sẽ liên hệ để giao lại hoặc hoàn hàng.");
          }}>
          <div className="ch-chips" role="group" aria-label="Loại sự cố">
            {ISSUE_KINDS.map((k) => (
              <button key={k} type="button" aria-pressed={kind === k} className={kind === k ? "on" : ""}
                onClick={() => setKind(k)}>{k}</button>
            ))}
          </div>
          <label htmlFor="cod-issue-note" className="ch-sr">Mô tả thêm</label>
          <textarea id="cod-issue-note" rows={3} maxLength={400} value={detail} onChange={(e) => setDetail(e.target.value)}
            placeholder={kind === "Khác" ? "Mô tả sự cố (bắt buộc)" : "Mô tả thêm (không bắt buộc)"} />
          <button type="submit" className="ch-btn danger" disabled={busy || needDetail}>
            {busy ? "Đang gửi…" : "Gửi báo sự cố"}
          </button>
          <button type="button" className="ch-btn ghost" disabled={busy} onClick={() => setMode("idle")}>Quay lại</button>
        </form>
      ) : (
        <div className="cod-receive">
          <button type="button" className="ch-btn ghost" onClick={() => setMode("issue")}>
            <TriangleAlert size={15} aria-hidden="true" /> Báo sự cố
          </button>
        </div>
      )}
    </div>
  );
}

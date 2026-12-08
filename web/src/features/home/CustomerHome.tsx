import {
  ArrowRight,
  Bot,
  CalendarClock,
  Drone,
  Inbox,
  PackagePlus,
  PencilLine,
  QrCode,
  Search,
} from "lucide-react";
import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { Link, useNavigate } from "react-router-dom";
import { useAuth } from "../auth/AuthContext";
import { ApiRequestError } from "../../lib/apiClient";
import { addressService, type Address } from "../../lib/addressService";
import { dispatchService, type DispatchView } from "../../lib/dispatchService";
import { newIdempotencyKey, type OrderRequestBody } from "../../lib/orderForm";
import {
  orderService,
  type OrderDetail,
  type OrderFilters,
  type OrderSummary,
  type PriceQuote,
} from "../../lib/orderService";
import { formatWeight } from "../../lib/packageService";
import { trackingService, type Tracking } from "../../lib/trackingService";
import { useOrderRealtime } from "../../lib/useOrderRealtime";
import "./customer-home.css";

// Thư viện bản đồ khá nặng: chỉ tải khi trang có bản đồ.
const DroneRouteMap = lazy(() => import("../../components/map/DroneRouteMap"));

// Trang chủ của khách hàng: theo dõi đơn đang giao, tạo đơn nhanh, đơn gần đây.
// Chỉ dùng API sẵn có; bản đồ dùng chung component DroneRouteMap (vị trí drone mô phỏng).

const NO_FILTERS: OrderFilters = { code: "", status: "", from: "", to: "", stationId: "", sort: "" };
const MAX_WEIGHT_KG = 5; // khớp app.order-package.max-weight-grams của backend

/** Mã đơn rút gọn, cùng kiểu với thông báo của hệ thống: #A1F3C2D0. */
const shortCode = (id: string) => `#${id.slice(0, 8).toUpperCase()}`;
const money = (v: number) => `${v.toLocaleString("vi-VN")} ₫`;
const hhmm = (iso: string) =>
  new Date(iso).toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" });
const ddmmyyyy = (iso: string) => new Date(iso).toLocaleDateString("vi-VN");
const firstName = (full: string) => full.trim().split(/\s+/).pop() ?? full;

// Nhóm trạng thái dùng cho màu nhãn và bộ lọc.
type Tone = "wait" | "going" | "ready" | "done" | "bad";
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
const toneOf = (status: string): Tone => TONE[status] ?? "wait";

// Đơn còn đang xử lý, ưu tiên đơn đang bay rồi tới đơn chờ nhận để hiện ở thẻ theo dõi.
const TRACK_PRIORITY = ["IN_TRANSIT", "AWAITING_PICKUP", "PREPARING", "SCHEDULED", "APPROVED", "PENDING", "FAILED", "RETURNING"];

function StatusPill({ status, label }: { status: string; label: string }) {
  return <span className={`ch-pill ch-pill-${toneOf(status)}`}>{label}</span>;
}

export default function CustomerHome() {
  const { user } = useAuth();
  const navigate = useNavigate();
  const [orders, setOrders] = useState<OrderSummary[] | null>(null);
  const [loadError, setLoadError] = useState(false);
  const [selected, setSelected] = useState<string | null>(null);

  const reload = useCallback(() => {
    orderService
      .list(NO_FILTERS, 1, 100)
      .then((page) => {
        setOrders(page.items);
        setLoadError(false);
      })
      .catch(() => setLoadError(true));
  }, []);
  useEffect(reload, [reload]);

  const tracked = useMemo(
    () =>
      (orders ?? [])
        .filter((o) => TRACK_PRIORITY.includes(o.status))
        .sort(
          (a, b) =>
            TRACK_PRIORITY.indexOf(a.status) - TRACK_PRIORITY.indexOf(b.status) ||
            b.updatedAt.localeCompare(a.updatedAt),
        ),
    [orders],
  );
  const current = tracked.find((o) => o.id === selected) ?? tracked[0] ?? null;
  const flying = (orders ?? []).filter((o) => o.status === "IN_TRANSIT").length;
  const waiting = (orders ?? []).filter((o) => o.status === "AWAITING_PICKUP").length;

  if (!user) return null;
  const today = new Date().toLocaleDateString("vi-VN", { weekday: "long", day: "numeric", month: "long" });

  return (
    <div className="ch">
      <header className="ch-head">
        <div>
          <p className="ch-date">{today}</p>
          <h1>Chào {firstName(user.fullName)}</h1>
          <p className="ch-sub">
            {orders === null
              ? "Đang tải đơn hàng của bạn…"
              : flying + waiting === 0
                ? "Hiện chưa có đơn nào đang trên đường giao."
                : [flying > 0 && `${flying} đơn đang bay`, waiting > 0 && `${waiting} đơn chờ bạn nhận tại trạm`]
                    .filter(Boolean)
                    .join(" · ")}
          </p>
        </div>
        <OrderSearch orders={orders ?? []} onOpen={(id) => navigate(`/deliveries/${id}`)} />
      </header>

      {loadError && (
        <div className="ch-alert" role="alert">
          Không tải được danh sách đơn. <button type="button" onClick={reload}>Thử lại</button>
        </div>
      )}

      <div className="ch-grid">
        <section className="ch-card ch-track" aria-label="Đơn đang theo dõi">
          {tracked.length > 1 && (
            <div className="ch-tabs" role="tablist" aria-label="Chọn đơn để theo dõi">
              {tracked.slice(0, 5).map((o) => (
                <button
                  key={o.id}
                  type="button"
                  role="tab"
                  aria-selected={o.id === current?.id}
                  className={o.id === current?.id ? "on" : ""}
                  onClick={() => setSelected(o.id)}
                >
                  {shortCode(o.id)}
                </button>
              ))}
            </div>
          )}
          {orders === null ? (
            <p className="ch-muted ch-pad">Đang tải…</p>
          ) : current ? (
            <ActiveOrder key={current.id} orderId={current.id} onChanged={reload} />
          ) : (
            <div className="ch-empty">
              <span className="ch-empty-icon"><Drone size={28} /></span>
              <h3>Chưa có đơn nào đang giao</h3>
              <p className="ch-muted">Tạo đơn ở khung bên cạnh, drone sẽ giao từ trạm gần bạn tới trạm gần người nhận.</p>
            </div>
          )}
        </section>

        <QuickOrder onCreated={reload} />
      </div>

      <RecentOrders orders={orders} />
    </div>
  );
}

// ---------------------------------------------------------------- tra cứu

function OrderSearch({ orders, onOpen }: { orders: OrderSummary[]; onOpen: (id: string) => void }) {
  const [text, setText] = useState("");
  const [error, setError] = useState<string | null>(null);

  function submit(e: FormEvent) {
    e.preventDefault();
    const q = text.trim().replace(/^#/, "").toLowerCase();
    if (!q) return;
    // Mã đầy đủ mở thẳng (backend kiểm tra quyền); mã rút gọn tìm trong các đơn đã tải.
    if (/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(q)) return onOpen(q);
    const hit = orders.find((o) => o.id.startsWith(q));
    if (hit) onOpen(hit.id);
    else setError(`Không tìm thấy đơn có mã #${q.toUpperCase()} trong 100 đơn gần nhất của bạn.`);
  }

  return (
    <form className="ch-search" onSubmit={submit} role="search">
      <div className="ch-search-row">
        <label htmlFor="ch-search" className="ch-sr">Mã đơn</label>
        <Search size={16} aria-hidden="true" />
        <input
          id="ch-search"
          value={text}
          onChange={(e) => {
            setText(e.target.value);
            setError(null);
          }}
          placeholder="Nhập mã đơn, ví dụ #A1F3C2D0"
        />
        <button type="submit">Tra cứu</button>
      </div>
      {error && <p className="ch-field-error" role="alert">{error}</p>}
    </form>
  );
}

// ---------------------------------------------------------------- đơn đang theo dõi

const STEPS: { status: string; label: string }[] = [
  { status: "PENDING", label: "Đặt đơn" },
  { status: "APPROVED", label: "Điều phối đã duyệt" },
  { status: "SCHEDULED", label: "Đã lên lịch giao" },
  { status: "PREPARING", label: "Trạm đã nhận kiện" },
  { status: "IN_TRANSIT", label: "Drone đang bay" },
  { status: "AWAITING_PICKUP", label: "Chờ nhận tại trạm" },
  { status: "DELIVERED", label: "Đã nhận hàng" },
];

interface ActiveData {
  order: OrderDetail;
  tracking: Tracking;
  dispatch: DispatchView | null;
}

function ActiveOrder({ orderId, onChanged }: { orderId: string; onChanged: () => void }) {
  const [data, setData] = useState<ActiveData | null>(null);
  const [error, setError] = useState(false);

  const load = useCallback(() => {
    Promise.all([
      orderService.get(orderId),
      trackingService.get(orderId),
      dispatchService.forOrder(orderId).catch(() => null), // điều phối drone là thông tin phụ
    ])
      .then(([order, tracking, dispatch]) => {
        setData({ order, tracking, dispatch });
        setError(false);
      })
      .catch(() => setError(true));
  }, [orderId]);

  useEffect(() => {
    load();
    const timer = window.setInterval(load, 30_000); // giờ dự kiến của drone đổi theo thời gian
    return () => window.clearInterval(timer);
  }, [load]);

  useOrderRealtime(orderId, {
    onEvent: () => {
      load();
      onChanged();
    },
    onResync: load,
  });

  if (error && !data) return <p className="ch-muted ch-pad" role="alert">Không tải được thông tin đơn {shortCode(orderId)}.</p>;
  if (!data) return <p className="ch-muted ch-pad">Đang tải đơn {shortCode(orderId)}…</p>;

  const { order, tracking, dispatch } = data;
  const from = tracking.pickup.name ?? "Trạm gửi (chờ điều phối chọn)";
  const to = tracking.dropoff.name ?? "Trạm nhận (chờ điều phối chọn)";
  const reachedAt = (status: string) =>
    [...tracking.timeline].reverse().find((t) => t.toStatus === status)?.occurredAt ?? null;
  const currentIdx = STEPS.findIndex((s) => s.status === order.status);
  const lastReached = Math.max(currentIdx, ...STEPS.map((s, i) => (reachedAt(s.status) ? i : -1)));
  const offFlow = currentIdx < 0; // thất bại, hoàn hàng

  return (
    <>
      <div className="ch-track-head">
        <div>
          <p className="ch-eyebrow">Đơn đang theo dõi</p>
          <h2>{shortCode(order.id)}</h2>
        </div>
        <StatusPill status={order.status} label={order.statusLabel} />
      </div>

      <div className="ch-map">
        <Suspense fallback={<div className="ch-map-loading">Đang tải bản đồ…</div>}>
          <DroneRouteMap
            pickup={tracking.pickup}
            dropoff={tracking.dropoff}
            status={order.status}
            departureAt={dispatch?.plannedDepartureAt}
            arrivalAt={dispatch?.plannedArrivalAt}
            labels={false}
          />
        </Suspense>
        <span className="ch-eta">
          <CalendarClock size={14} aria-hidden="true" /> {etaText(order.status, tracking, dispatch)}
        </span>
        <div className="ch-route">
          <span>{from}</span>
          <ArrowRight size={14} aria-hidden="true" />
          <span>{to}</span>
        </div>
      </div>

      <div className="ch-track-body">
        <ol className="ch-steps">
          {STEPS.map((s, i) => {
            const at = reachedAt(s.status) ?? (i === 0 ? order.createdAt : null);
            const state = i < lastReached ? "done" : i === lastReached && !offFlow ? "now" : i <= lastReached ? "done" : "todo";
            return (
              <li key={s.status} className={`ch-step ${state}`}>
                <span className="ch-dot" aria-hidden="true" />
                <div>
                  <strong>{s.label}</strong>
                  <small>
                    {at ? hhmm(at) + " · " + ddmmyyyy(at) : state === "todo" && i === lastReached + 1 ? nextHint(s.status, tracking, dispatch) : ""}
                  </small>
                </div>
              </li>
            );
          })}
          {offFlow && (
            <li className="ch-step bad">
              <span className="ch-dot" aria-hidden="true" />
              <div>
                <strong>{order.statusLabel}</strong>
                <small>Điều phối viên sẽ giao lại hoặc hoàn hàng. Xem chi tiết để biết lý do.</small>
              </div>
            </li>
          )}
        </ol>

        <div className="ch-side">
          <div className="ch-drone">
            <span className="ch-drone-icon"><Drone size={20} aria-hidden="true" /></span>
            <div>
              <strong>{dispatch?.message || droneFallback(order.status)}</strong>
              <small>
                {dispatch?.batchOrderCount && dispatch.batchOrderCount > 1
                  ? `Bay chung chuyến với ${dispatch.batchOrderCount - 1} đơn khác`
                  : "Giao bằng drone từ trạm đến trạm"}
              </small>
            </div>
          </div>
          <dl className="ch-info">
            <div><dt>Lấy hàng tại</dt><dd>{order.pickup?.addressLine ?? "—"}</dd></div>
            <div><dt>Người nhận</dt><dd>{order.recipient.name}</dd></div>
            <div><dt>Gói hàng</dt><dd>{order.package ? `${order.package.description} · ${formatWeight(order.package.weightGrams)}` : "—"}</dd></div>
            <div><dt>Cước phí</dt><dd>{order.price ? money(order.price.totalFee) : "—"}</dd></div>
          </dl>
          <div className="ch-actions">
            <Link className="ch-btn ghost" to={`/deliveries/${order.id}`}>Xem chi tiết</Link>
            {order.status === "AWAITING_PICKUP" ? (
              <Link className="ch-btn ghost" to={`/deliveries/${order.id}`}><QrCode size={15} aria-hidden="true" /> Mã nhận hàng</Link>
            ) : order.status === "PENDING" ? (
              <Link className="ch-btn ghost" to={`/deliveries/${order.id}/edit`}><PencilLine size={15} aria-hidden="true" /> Sửa đơn</Link>
            ) : (
              <Link className="ch-btn ghost" to="/assistant"><Bot size={15} aria-hidden="true" /> Hỏi trợ lý AI</Link>
            )}
          </div>
        </div>
      </div>
    </>
  );
}

function etaText(status: string, t: Tracking, d: DispatchView | null): string {
  switch (status) {
    case "PENDING": return "Chờ điều phối viên duyệt";
    case "APPROVED": return "Đã duyệt, chờ lên lịch giao";
    case "SCHEDULED":
      return t.attempt ? `Khung giờ giao ${hhmm(t.attempt.slotStart)}–${hhmm(t.attempt.slotEnd)}` : "Đã lên lịch giao";
    case "PREPARING":
      return d?.plannedDepartureAt ? `Dự kiến cất cánh ${hhmm(d.plannedDepartureAt)}` : "Trạm đã nhận kiện, chờ drone";
    case "IN_TRANSIT":
      return d?.plannedArrivalAt ? `Dự kiến đến trạm ${hhmm(d.plannedArrivalAt)}` : "Drone đang bay tới trạm nhận";
    case "AWAITING_PICKUP": return "Đã đến trạm, mang mã nhận hàng tới lấy";
    default: return t.statusLabel;
  }
}

function nextHint(status: string, t: Tracking, d: DispatchView | null): string {
  if (status === "SCHEDULED") return "Điều phối viên sẽ chọn khung giờ";
  if (status === "PREPARING" && t.attempt) return `Mang kiện tới trạm trước ${hhmm(t.attempt.slotStart)}`;
  if (status === "IN_TRANSIT" && d?.plannedDepartureAt) return `Dự kiến cất cánh ${hhmm(d.plannedDepartureAt)}`;
  if (status === "AWAITING_PICKUP" && d?.plannedArrivalAt) return `Dự kiến ${hhmm(d.plannedArrivalAt)}`;
  return "";
}

function droneFallback(status: string): string {
  if (status === "PENDING" || status === "APPROVED") return "Drone sẽ được phân công khi trạm nhận kiện";
  if (status === "SCHEDULED") return "Chờ bạn gửi kiện tại trạm";
  if (status === "AWAITING_PICKUP") return "Drone đã giao kiện tới trạm nhận";
  return "Đang cập nhật thông tin drone";
}

// ---------------------------------------------------------------- tạo đơn nhanh

type Size = "S" | "M" | "L";
const SIZES: Record<Size, { label: string; dims: [number, number, number]; hint: string }> = {
  S: { label: "Nhỏ", dims: [25, 20, 10], hint: "Tài liệu, phụ kiện" },
  M: { label: "Vừa", dims: [35, 25, 15], hint: "Hộp giày, quần áo" },
  L: { label: "Lớn", dims: [50, 40, 30], hint: "Đồ gia dụng nhỏ" },
};
const SIZE_KEYS = Object.keys(SIZES) as Size[];

const addressText = (a: Address) => `${a.label || a.recipientName} · ${a.addressLine}`;
const errorText = (e: unknown) =>
  e instanceof ApiRequestError ? e.errors?.[0]?.message ?? e.message : "Không gửi được yêu cầu. Hãy thử lại.";

function QuickOrder({ onCreated }: { onCreated: () => void }) {
  const [addresses, setAddresses] = useState<Address[] | null>(null);
  const [pickup, setPickup] = useState("");
  const [recipient, setRecipient] = useState("");
  const [description, setDescription] = useState("");
  const [weight, setWeight] = useState("");
  const [size, setSize] = useState<Size>("S");
  const [quotes, setQuotes] = useState<Partial<Record<Size, PriceQuote>> | null>(null);
  const [quoteError, setQuoteError] = useState<string | null>(null);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [sending, setSending] = useState(false);
  const [created, setCreated] = useState<string | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const attempt = useRef<{ key: string; body: string } | null>(null);

  useEffect(() => {
    addressService
      .list(1, 100)
      .then((p) => {
        setAddresses(p.items);
        setPickup(p.items[0]?.id ?? "");
        setRecipient(p.items[1]?.id ?? "");
      })
      .catch(() => setAddresses([]));
  }, []);

  const grams = Math.round(Number(weight.replace(",", ".")) * 1000);
  const weightOk = Number.isFinite(grams) && grams > 0 && grams <= MAX_WEIGHT_KG * 1000;

  const bodyFor = useCallback(
    (s: Size, desc: string): OrderRequestBody => {
      const [l, w, h] = SIZES[s].dims;
      return {
        pickupAddressId: pickup,
        recipientAddressId: recipient,
        package: { description: desc, weightGrams: grams, lengthCm: l, widthCm: w, heightCm: h, photoFileIds: [] },
      };
    },
    [pickup, recipient, grams],
  );

  // Báo giá thật cho cả 3 cỡ kiện mỗi khi đổi địa chỉ hoặc khối lượng (chờ người dùng gõ xong).
  useEffect(() => {
    setQuotes(null);
    setQuoteError(null);
    if (!pickup || !recipient || pickup === recipient || !weightOk) return;
    let active = true;
    const timer = window.setTimeout(() => {
      Promise.all(SIZE_KEYS.map((s) => orderService.quote(bodyFor(s, "Báo giá"))))
        .then((list) => {
          if (active) setQuotes(Object.fromEntries(SIZE_KEYS.map((s, i) => [s, list[i]])));
        })
        .catch((e) => active && setQuoteError(errorText(e)));
    }, 400);
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [pickup, recipient, weightOk, bodyFor]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    const next: Record<string, string> = {};
    if (!pickup) next.pickup = "Chọn địa chỉ lấy hàng";
    if (!recipient) next.recipient = "Chọn địa chỉ người nhận";
    else if (pickup === recipient) next.recipient = "Địa chỉ giao phải khác địa chỉ lấy hàng";
    if (!description.trim()) next.description = "Nhập hàng gửi là gì";
    if (!weightOk) next.weight = `Khối lượng từ 0,001 đến ${MAX_WEIGHT_KG} kg`;
    setErrors(next);
    setSubmitError(null);
    if (Object.keys(next).length) return;

    const body = bodyFor(size, description.trim());
    // Cùng nội dung thì cùng Idempotency-Key: bấm lại sau lỗi mạng không tạo đơn thứ hai.
    const json = JSON.stringify(body);
    if (!attempt.current || attempt.current.body !== json) attempt.current = { key: newIdempotencyKey(), body: json };
    setSending(true);
    try {
      const order = await orderService.create(body, attempt.current.key);
      setCreated(order.id);
      setDescription("");
      setWeight("");
      attempt.current = null;
      onCreated();
    } catch (err) {
      setSubmitError(errorText(err));
    } finally {
      setSending(false);
    }
  }

  return (
    <section className="ch-card ch-quick" aria-label="Tạo đơn nhanh">
      <h2>Tạo đơn nhanh</h2>
      {addresses === null ? (
        <p className="ch-muted">Đang tải sổ địa chỉ…</p>
      ) : addresses.length < 2 ? (
        <div className="ch-quick-empty">
          <p>Cần ít nhất 2 địa chỉ trong sổ (nơi lấy hàng và nơi giao) để tạo đơn nhanh.</p>
          <Link className="ch-btn ghost" to="/addresses">Mở sổ địa chỉ</Link>
        </div>
      ) : (
        <form onSubmit={submit} noValidate>
          {created && (
            <div className="ch-success" role="status">
              Đã gửi đơn {shortCode(created)}, đang chờ duyệt.{" "}
              <Link to={`/deliveries/${created}`}>Xem đơn</Link>
            </div>
          )}
          <div className="ch-field">
            <label htmlFor="qo-pickup">Lấy hàng tại</label>
            <select id="qo-pickup" value={pickup} onChange={(e) => setPickup(e.target.value)}>
              {addresses.map((a) => <option key={a.id} value={a.id}>{addressText(a)}</option>)}
            </select>
            {errors.pickup && <p className="ch-field-error">{errors.pickup}</p>}
          </div>
          <div className="ch-field">
            <label htmlFor="qo-recipient">Giao đến</label>
            <select id="qo-recipient" value={recipient} onChange={(e) => setRecipient(e.target.value)}>
              <option value="">Chọn người nhận</option>
              {addresses.map((a) => <option key={a.id} value={a.id}>{addressText(a)}</option>)}
            </select>
            {errors.recipient && <p className="ch-field-error">{errors.recipient}</p>}
          </div>
          <div className="ch-row">
            <div className="ch-field grow">
              <label htmlFor="qo-desc">Hàng gửi</label>
              <input id="qo-desc" value={description} maxLength={500} placeholder="Ví dụ: hộp bánh, tài liệu"
                onChange={(e) => setDescription(e.target.value)} />
              {errors.description && <p className="ch-field-error">{errors.description}</p>}
            </div>
            <div className="ch-field narrow">
              <label htmlFor="qo-weight">Khối lượng (kg)</label>
              <input id="qo-weight" inputMode="decimal" value={weight} placeholder="0,5"
                onChange={(e) => setWeight(e.target.value)} />
              {errors.weight && <p className="ch-field-error">{errors.weight}</p>}
            </div>
          </div>

          <fieldset className="ch-sizes">
            <legend>Cỡ kiện</legend>
            {SIZE_KEYS.map((s) => {
              const q = quotes?.[s];
              return (
                <label key={s} className={`ch-size ${size === s ? "on" : ""}`}>
                  <input type="radio" name="qo-size" value={s} checked={size === s} onChange={() => setSize(s)} />
                  <span>
                    <strong>{SIZES[s].label} · {SIZES[s].dims.join("×")} cm</strong>
                    <small>{SIZES[s].hint}</small>
                  </span>
                  <b className="ch-price">{q ? money(q.totalFee) : quotes === null && weightOk && recipient && pickup !== recipient && !quoteError ? "…" : "—"}</b>
                </label>
              );
            })}
            <p className="ch-note">
              {quoteError
                ? quoteError
                : quotes?.[size]
                  ? `Trạm dự kiến: ${quotes[size]!.pickupStationName ?? "?"} → ${quotes[size]!.dropoffStationName ?? "?"} · ${quotes[size]!.distanceKm.toFixed(1)} km. Giá demo, chưa thu tiền.`
                  : "Chọn 2 địa chỉ và nhập khối lượng để xem giá."}
            </p>
          </fieldset>

          {submitError && <p className="ch-field-error" role="alert">{submitError}</p>}
          <button className="ch-btn primary" type="submit" disabled={sending}>
            <PackagePlus size={17} aria-hidden="true" /> {sending ? "Đang gửi…" : "Đặt giao hàng"}
          </button>
          <Link className="ch-more" to="/deliveries/new">Cần thêm ảnh kiện hoặc kích thước khác? Mở form đầy đủ</Link>
        </form>
      )}
    </section>
  );
}

// ---------------------------------------------------------------- đơn gần đây

const FILTERS: { key: string; label: string; match: (s: string) => boolean }[] = [
  { key: "all", label: "Tất cả", match: () => true },
  { key: "going", label: "Đang giao", match: (s) => toneOf(s) === "going" || toneOf(s) === "ready" },
  { key: "wait", label: "Chờ duyệt", match: (s) => toneOf(s) === "wait" },
  { key: "done", label: "Đã giao", match: (s) => toneOf(s) === "done" },
  { key: "bad", label: "Có vấn đề", match: (s) => toneOf(s) === "bad" },
];

function RecentOrders({ orders }: { orders: OrderSummary[] | null }) {
  const [filter, setFilter] = useState("all");
  const active = FILTERS.find((f) => f.key === filter)!;
  const rows = (orders ?? []).filter((o) => active.match(o.status));

  return (
    <section className="ch-card ch-recent" aria-label="Đơn hàng gần đây">
      <div className="ch-recent-head">
        <h2>Đơn hàng gần đây</h2>
        <div className="ch-chips" role="group" aria-label="Lọc theo trạng thái">
          {FILTERS.map((f) => (
            <button key={f.key} type="button" aria-pressed={filter === f.key} className={filter === f.key ? "on" : ""}
              onClick={() => setFilter(f.key)}>
              {f.label}
              <span className="ch-count">{(orders ?? []).filter((o) => f.match(o.status)).length}</span>
            </button>
          ))}
        </div>
      </div>
      {orders === null ? (
        <p className="ch-muted ch-pad">Đang tải…</p>
      ) : rows.length === 0 ? (
        <div className="ch-empty small">
          <Inbox size={22} aria-hidden="true" />
          <p className="ch-muted">{orders.length === 0 ? "Bạn chưa có đơn nào." : "Không có đơn nào trong nhóm này."}</p>
        </div>
      ) : (
        <div className="ch-table-wrap">
          <table className="ch-table">
            <thead>
              <tr><th>Mã đơn</th><th>Người nhận</th><th>Gói hàng</th><th>Ngày tạo</th><th>Trạng thái</th><th aria-label="Thao tác" /></tr>
            </thead>
            <tbody>
              {rows.slice(0, 8).map((o) => (
                <tr key={o.id}>
                  <td className="ch-code">{shortCode(o.id)}</td>
                  <td><strong>{o.recipientName}</strong><span className="ch-addr">{o.recipientAddressLine}</span></td>
                  <td>{o.packageDescription ?? "—"}{o.packageWeightGrams ? ` · ${formatWeight(o.packageWeightGrams)}` : ""}</td>
                  <td>{ddmmyyyy(o.createdAt)}</td>
                  <td><StatusPill status={o.status} label={o.statusLabel} /></td>
                  <td className="ch-go"><Link to={`/deliveries/${o.id}`}>Xem chi tiết</Link></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {(orders?.length ?? 0) > 0 && (
        <Link className="ch-all" to="/deliveries">Xem tất cả đơn <ArrowRight size={14} aria-hidden="true" /></Link>
      )}
    </section>
  );
}

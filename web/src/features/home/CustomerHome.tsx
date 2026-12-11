import {
  ArrowRight,
  Bot,
  CalendarClock,
  TriangleAlert,
  Drone,
  Inbox,
  PackagePlus,
  PencilLine,
} from "lucide-react";
import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { useAuth } from "../auth/AuthContext";
import { ApiRequestError } from "../../lib/apiClient";
import { addressService, type Address } from "../../lib/addressService";
import { stationService, type Station } from "../../lib/stationService";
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
import { StatusPill, TrackSteps } from "../customer/CustomerUi";
import {
  MAX_WEIGHT_KG,
  PACKAGE_SIZES,
  PACKAGE_SIZE_KEYS,
  PICKUP_METHODS,
  STATUS_FILTERS,
  defaultPickup,
  ddmmyyyy,
  droneFallback,
  etaText,
  firstName,
  km,
  money,
  shortCode,
  stationsNear,
  type PackageSize,
  type PickupMethod,
} from "../../lib/customerOrder";
import OrderQuickViewDialog, { OrderViewLink } from "../orders/OrderQuickViewDialog";
import "./customer-home.css";

// Thư viện bản đồ khá nặng: chỉ tải khi trang có bản đồ.
const DroneRouteMap = lazy(() => import("../../components/map/DroneRouteMap"));

// Trang chủ của khách hàng: theo dõi đơn đang giao, tạo đơn nhanh, đơn gần đây.
// Chỉ dùng API sẵn có; bản đồ dùng chung component DroneRouteMap (vị trí drone mô phỏng).

const NO_STATUS_FILTERS: OrderFilters = { code: "", status: "", from: "", to: "", stationId: "", sort: "" };

// Đơn còn đang xử lý, ưu tiên đơn đang bay rồi tới đơn chờ nhận để hiện ở thẻ theo dõi.
const TRACK_PRIORITY = ["IN_TRANSIT", "AWAITING_PICKUP", "PREPARING", "SCHEDULED", "APPROVED", "PENDING", "FAILED", "RETURNING"];

export default function CustomerHome() {
  const { user } = useAuth();
  const [orders, setOrders] = useState<OrderSummary[] | null>(null);
  const [viewId, setViewId] = useState<string | null>(null); // đơn đang mở cửa sổ xem nhanh
  const [loadError, setLoadError] = useState(false);
  const [selected, setSelected] = useState<string | null>(null);

  const reload = useCallback(() => {
    orderService
      .list(NO_STATUS_FILTERS, 1, 100)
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
      </header>
      {viewId && <OrderQuickViewDialog orderId={viewId} onClose={() => { setViewId(null); reload(); }} />}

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

// ---------------------------------------------------------------- đơn đang theo dõi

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
            route={tracking.route?.waypoints}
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
        <TrackSteps status={order.status} statusLabel={order.statusLabel} createdAt={order.createdAt}
          tracking={tracking} dispatch={dispatch} pickupMethod={order.pickupMethod} />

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
            <OrderViewLink orderId={order.id} className="ch-btn ghost">Xem chi tiết</OrderViewLink>
            {order.status === "AWAITING_PICKUP" ? (
              <OrderViewLink orderId={order.id} className="ch-btn ghost"><TriangleAlert size={15} aria-hidden="true" /> Báo sự cố</OrderViewLink>
            ) : order.status === "PENDING" ? (
              <Link className="ch-btn ghost" to={`/deliveries/${order.id}/edit`}><PencilLine size={15} aria-hidden="true" /> Sửa đơn</Link>
            ) : (
              <Link className="ch-btn ghost" to={`/assistant?orderId=${order.id}`}><Bot size={15} aria-hidden="true" /> Hỏi trợ lý AI</Link>
            )}
          </div>
        </div>
      </div>
    </>
  );
}

// ---------------------------------------------------------------- tạo đơn nhanh

const PHONE_RE = /^\+?[0-9]{9,15}$/;
const addressText = (a: Address) => `${a.label || a.recipientName} · ${a.addressLine}`;
const errorText = (e: unknown) =>
  e instanceof ApiRequestError ? e.errors?.[0]?.message ?? e.message : "Không gửi được yêu cầu. Hãy thử lại.";

function QuickOrder({ onCreated }: { onCreated: () => void }) {
  const { user } = useAuth();
  const [addresses, setAddresses] = useState<Address[] | null>(null);
  const [method, setMethod] = useState<PickupMethod>("DROP_OFF");
  const [stations, setStations] = useState<Station[]>([]);
  const [stationId, setStationId] = useState<string | null>(null);
  const [pickup, setPickup] = useState("");
  // Người nhận nhập trực tiếp; vị trí tìm từ địa chỉ khách gõ.
  const [rName, setRName] = useState("");
  const [rPhone, setRPhone] = useState("");
  const [rAddress, setRAddress] = useState("");
  const [point, setPoint] = useState<{ latitude: number; longitude: number; for: string } | null>(null);
  const [geo, setGeo] = useState<{ state: "idle" | "finding" | "error"; message?: string }>({ state: "idle" });
  const [description, setDescription] = useState("");
  const [weight, setWeight] = useState("");
  const [size, setSize] = useState<PackageSize>("S");
  const [quotes, setQuotes] = useState<Partial<Record<PackageSize, PriceQuote>> | null>(null);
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
        // Địa chỉ lấy hàng mặc định (đánh dấu ở sổ địa chỉ) được chọn sẵn; người nhận là địa chỉ khác đầu tiên.
        const saved = user ? defaultPickup.get(user.id) : null;
        const first = p.items.find((a) => a.id === saved) ?? p.items[0];
        setPickup(first?.id ?? "");
      })
      .catch(() => setAddresses([]));
    stationService.list().then(setStations).catch(() => setStations([]));
  }, [user]);

  // Trạm để tự mang kiện đến: gần địa chỉ người gửi nhất lên đầu, mặc định chọn trạm gần nhất.
  const sender = addresses?.find((a) => a.id === pickup) ?? null;
  const near = useMemo(() => (sender ? stationsNear(stations, sender.latitude, sender.longitude) : []), [sender, stations]);
  useEffect(() => {
    if (near.length && !near.some((n) => n.id === stationId)) setStationId(near[0].id);
  }, [near, stationId]);

  // Tìm vị trí khi khách ngừng gõ địa chỉ ~1 giây (dịch vụ bản đồ giới hạn số lần gọi).
  const addressLine = rAddress.trim();
  const located = point && point.for === addressLine ? point : null;
  useEffect(() => {
    if (located || addressLine.length < 8) {
      setGeo({ state: "idle" });
      return;
    }
    let active = true;
    setGeo({ state: "finding" });
    const timer = window.setTimeout(() => {
      addressService
        .geocode(addressLine)
        .then((pt) => { if (active) { setPoint({ ...pt, for: addressLine }); setGeo({ state: "idle" }); } })
        .catch((e) => active && setGeo({ state: "error", message: errorText(e) }));
    }, 1000);
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [addressLine, located]);

  const grams = Math.round(Number(weight.replace(",", ".")) * 1000);
  const weightOk = Number.isFinite(grams) && grams > 0 && grams <= MAX_WEIGHT_KG * 1000;

  const bodyFor = useCallback(
    (s: PackageSize, desc: string, forQuote = false): OrderRequestBody => {
      const [l, w, h] = PACKAGE_SIZES[s].dims;
      return {
        pickupAddressId: pickup,
        // Báo giá chỉ cần vị trí: tên / số điện thoại chưa nhập thì gửi giá trị tạm để qua kiểm tra.
        recipient: {
          name: forQuote ? rName.trim() || "Người nhận" : rName.trim(),
          phone: forQuote && !PHONE_RE.test(rPhone.trim()) ? "0900000000" : rPhone.trim(),
          addressLine,
          ...(located ? { latitude: located.latitude, longitude: located.longitude } : {}),
        },
        package: { description: desc, weightGrams: grams, lengthCm: l, widthCm: w, heightCm: h, photoFileIds: [] },
        pickupMethod: method,
        ...(method === "DROP_OFF" && stationId ? { dropOffStationId: stationId } : {}),
      };
    },
    [pickup, rName, rPhone, addressLine, located, grams, method, stationId],
  );

  // Báo giá thật cho cả 3 cỡ kiện mỗi khi đổi địa chỉ hoặc khối lượng (chờ người dùng gõ xong).
  useEffect(() => {
    setQuotes(null);
    setQuoteError(null);
    if (!pickup || !located || !weightOk) return;
    let active = true;
    const timer = window.setTimeout(() => {
      Promise.all(PACKAGE_SIZE_KEYS.map((s) => orderService.quote(bodyFor(s, "Báo giá", true))))
        .then((list) => {
          if (active) setQuotes(Object.fromEntries(PACKAGE_SIZE_KEYS.map((s, i) => [s, list[i]])));
        })
        .catch((e) => active && setQuoteError(errorText(e)));
    }, 400);
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [pickup, located, weightOk, bodyFor]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    const next: Record<string, string> = {};
    if (!pickup) next.pickup = "Chọn địa chỉ lấy hàng";
    if (!rName.trim()) next.rName = "Nhập tên người nhận";
    if (!PHONE_RE.test(rPhone.trim())) next.rPhone = "Số điện thoại gồm 9–15 chữ số";
    if (!addressLine) next.rAddress = "Nhập địa chỉ giao hàng";
    else if (!located) next.rAddress = geo.state === "finding" ? "Đang tìm vị trí, chờ giây lát" : "Chưa tìm được vị trí của địa chỉ này";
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
      setRName("");
      setRPhone("");
      setRAddress("");
      setPoint(null);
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
      ) : addresses.length < 1 ? (
        <div className="ch-quick-empty">
          <p>Thêm địa chỉ của bạn (nơi lấy hàng) vào sổ để tạo đơn nhanh.</p>
          <Link className="ch-btn ghost" to="/addresses">Mở sổ địa chỉ</Link>
        </div>
      ) : (
        <form onSubmit={submit} noValidate>
          {created && (
            <div className="ch-success" role="status">
              Đã gửi đơn {shortCode(created)}, đang chờ duyệt.{" "}
              <OrderViewLink orderId={created}>Xem đơn</OrderViewLink>
            </div>
          )}
          <div className="ch-field">
            <span className="ch-label" id="qo-method-label">Phương thức giao hàng</span>
            <div className="ch-method" role="radiogroup" aria-labelledby="qo-method-label">
              {PICKUP_METHODS.map((m) => (
                <label key={m.value} className={method === m.value ? "on" : ""} title={m.hint}>
                  <input type="radio" name="qo-method" value={m.value} checked={method === m.value}
                    onChange={() => setMethod(m.value)} />
                  {m.label}
                </label>
              ))}
            </div>
          </div>
          <div className="ch-field">
            <label htmlFor="qo-pickup">Người gửi</label>
            <select id="qo-pickup" value={pickup} onChange={(e) => setPickup(e.target.value)}>
              {addresses.map((a) => <option key={a.id} value={a.id}>{addressText(a)}</option>)}
            </select>
            {errors.pickup && <p className="ch-field-error">{errors.pickup}</p>}
          </div>
          {method === "DROP_OFF" && near.length > 0 && (
            <div className="ch-field">
              <label htmlFor="qo-station">Trạm mang kiện đến</label>
              <select id="qo-station" value={stationId ?? ""} onChange={(e) => setStationId(e.target.value)}>
                {near.map((n, i) => <option key={n.id} value={n.id}>{n.name} · {km(n.km)}{i === 0 ? " (gần nhất)" : ""}</option>)}
              </select>
            </div>
          )}
          <fieldset className="ch-field ch-recipient">
            <legend className="ch-sr">Người nhận</legend>
            <div className="ch-row">
              <div className="ch-field grow">
                <label htmlFor="qo-rname">Tên người nhận</label>
                <input id="qo-rname" value={rName} maxLength={500} autoComplete="off" placeholder="Nguyễn Văn B"
                  onChange={(e) => setRName(e.target.value)} />
                {errors.rName && <p className="ch-field-error">{errors.rName}</p>}
              </div>
              <div className="ch-field narrow">
                <label htmlFor="qo-rphone">Số điện thoại</label>
                <input id="qo-rphone" type="tel" value={rPhone} maxLength={16} autoComplete="off" placeholder="09xx xxx xxx"
                  onChange={(e) => setRPhone(e.target.value.replace(/[\s.]/g, ""))} />
                {errors.rPhone && <p className="ch-field-error">{errors.rPhone}</p>}
              </div>
            </div>
            <div className="ch-field">
              <label htmlFor="qo-raddress">Địa chỉ giao hàng</label>
              <input id="qo-raddress" value={rAddress} maxLength={500} autoComplete="off"
                placeholder="Số nhà, đường, phường, TP.HCM" onChange={(e) => setRAddress(e.target.value)} />
              <p className={`ch-geo ${located ? "ok" : geo.state}`} aria-live="polite">
                {located
                  ? "✓ Đã tìm thấy vị trí"
                  : geo.state === "finding"
                    ? "Đang tìm vị trí…"
                    : geo.state === "error"
                      ? geo.message
                      : "Nhập đầy đủ số nhà, đường, phường để hệ thống tìm vị trí."}
              </p>
              {errors.rAddress && <p className="ch-field-error">{errors.rAddress}</p>}
            </div>
          </fieldset>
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
            {PACKAGE_SIZE_KEYS.map((s) => {
              const q = quotes?.[s];
              return (
                <label key={s} className={`ch-size ${size === s ? "on" : ""}`}>
                  <input type="radio" name="qo-size" value={s} checked={size === s} onChange={() => setSize(s)} />
                  <span>
                    <strong>{PACKAGE_SIZES[s].label} · {PACKAGE_SIZES[s].dims.join("×")} cm</strong>
                    <small>{PACKAGE_SIZES[s].hint}</small>
                  </span>
                  <b className="ch-price">{q ? money(q.totalFee) : quotes === null && weightOk && located && !quoteError ? "…" : "—"}</b>
                </label>
              );
            })}
            <p className="ch-note">
              {quoteError
                ? quoteError
                : quotes?.[size]
                  ? `Trạm dự kiến: ${quotes[size]!.pickupStationName ?? "?"} → ${quotes[size]!.dropoffStationName ?? "?"} · ${quotes[size]!.distanceKm.toFixed(1)} km. Giá demo, chưa thu tiền.`
                  : "Nhập địa chỉ giao và khối lượng để xem giá."}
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

function RecentOrders({ orders }: { orders: OrderSummary[] | null }) {
  const [filter, setFilter] = useState("all");
  const active = STATUS_FILTERS.find((f) => f.key === filter)!;
  const rows = (orders ?? []).filter((o) => active.match(o.status));

  return (
    <section className="ch-card ch-recent" aria-label="Đơn hàng gần đây">
      <div className="ch-recent-head">
        <h2>Đơn hàng gần đây</h2>
        <div className="ch-chips" role="group" aria-label="Lọc theo trạng thái">
          {STATUS_FILTERS.map((f) => (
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
                  <td className="ch-go"><OrderViewLink orderId={o.id} /></td>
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

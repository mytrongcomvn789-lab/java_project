import { ChevronRight, Inbox, Search } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { ApiRequestError } from "../../lib/apiClient";
import {
  orderService,
  ORDER_STATUS_OPTIONS,
  type OrderFilters,
  type OrderPage,
  type OrderSummary,
} from "../../lib/orderService";
import { receiptService } from "../../lib/receiptService";
import { useAuth } from "../auth/AuthContext";
import { ddmmyyyy, hhmm, shortCode } from "../../lib/customerOrder";
import { formatWeight } from "../../lib/packageService";
import { stationService, type Station } from "../../lib/stationService";
import { StatusPill } from "../customer/CustomerUi";
import "./orders.css";
import CustomerOrdersPage from "./CustomerOrdersPage";
import OrderQuickViewDialog from "./OrderQuickViewDialog";

const PAGE_SIZE = 20;

interface OrdersPageProps {
  pendingOnly?: boolean;
  receiptOnly?: boolean;
  /** Khóa bộ lọc ở một trạng thái (vd điều phối xem riêng đơn FAILED / APPROVED). */
  fixedStatus?: string;
  title?: string;
  subtitle?: string;
  crumb?: string;
}

// Khách hàng (tài khoản thật) dùng trang "Đơn của tôi" riêng; các trang nhân viên giữ bộ lọc đầy đủ.
export default function OrdersPage(props: OrdersPageProps) {
  const { user, isDemo } = useAuth();
  if (user?.role === "CUSTOMER" && !isDemo && !props.pendingOnly && !props.receiptOnly && !props.fixedStatus)
    return <CustomerOrdersPage />;
  return <StaffOrdersPage {...props} />;
}

const RANGES = [
  { key: "all", label: "Mọi lúc", days: null },
  { key: "1", label: "Hôm nay", days: 1 },
  { key: "7", label: "7 ngày", days: 7 },
  { key: "30", label: "30 ngày", days: 30 },
] as const;
type RangeKey = (typeof RANGES)[number]["key"];

// Chip trạng thái trên trang Đơn hàng. "count" = hiện số đếm (việc cần xử lý) cạnh nhãn.
const STATUS_CHIPS: { value: string; label: string; count?: boolean }[] = [
  { value: "", label: "Tất cả" },
  { value: "PENDING", label: "Chờ duyệt", count: true },
  { value: "APPROVED", label: "Chờ lên lịch", count: true },
  { value: "FAILED", label: "Thất bại", count: true },
  { value: "SCHEDULED", label: "Đã lên lịch" },
  { value: "IN_TRANSIT", label: "Đang giao" },
  { value: "AWAITING_PICKUP", label: "Chờ nhận" },
  { value: "DELIVERED", label: "Đã giao" },
];
const CHIP_VALUES = new Set(STATUS_CHIPS.map((c) => c.value));

/** Nhãn nút việc cần làm trên mỗi dòng, theo vai trò và trạng thái đơn. */
function actionLabel(role: string | undefined, status: string, receiptOnly: boolean): { label: string; primary: boolean } {
  if (receiptOnly) return { label: "Tiếp nhận", primary: true };
  if (role === "DISPATCHER") {
    if (status === "PENDING") return { label: "Duyệt", primary: true };
    if (status === "APPROVED") return { label: "Lên lịch", primary: true };
    if (status === "FAILED") return { label: "Xử lý", primary: true };
  }
  if (role === "STATION_OPERATOR" && status === "SCHEDULED") return { label: "Tiếp nhận", primary: true };
  if (role === "STATION_OPERATOR" && status === "AWAITING_PICKUP") return { label: "Xác nhận giao", primary: true };
  return { label: "Xem chi tiết", primary: false };
}

function StaffOrdersPage({ pendingOnly = false, receiptOnly = false, fixedStatus, title, subtitle }: OrdersPageProps) {
  const lockedStatus = fixedStatus ?? (receiptOnly ? "SCHEDULED" : pendingOnly ? "PENDING" : "");
  const { user, isDemo } = useAuth();
  const [query, setQuery] = useState(""); // đang gõ
  const [q, setQ] = useState(""); // đã áp dụng (chờ người dùng ngừng gõ)
  const [params, setParams] = useSearchParams();
  const [status, setStatusState] = useState(lockedStatus || (params.get("status") ?? "").toUpperCase());
  const setStatus = (v: string) => {
    setStatusState(v);
    setParams(v ? { status: v } : {}, { replace: true }); // giữ chip khi tải lại trang / chia sẻ đường dẫn
  };
  const [counts, setCounts] = useState<Record<string, number>>({});
  const [stationId, setStationId] = useState("");
  const [range, setRange] = useState<RangeKey>("all");
  const [sort, setSort] = useState("createdAt,desc");
  const [page, setPage] = useState(1);
  const [data, setData] = useState<OrderPage | null>(null);
  const [error, setError] = useState("");
  const [retry, setRetry] = useState(0);
  const [notice, setNotice] = useState("");
  const [viewId, setViewId] = useState<string | null>(null); // đơn đang mở cửa sổ
  const [stations, setStations] = useState<Station[]>([]);

  useEffect(() => {
    stationService.list().then((l) => setStations([...l].sort((a, b) => a.name.localeCompare(b.name, "vi")))).catch(() => {});
  }, []);
  const stationName = useMemo(() => new Map(stations.map((s) => [s.id, s.name])), [stations]);

  useEffect(() => {
    const t = window.setTimeout(() => setQ(query.trim()), 400);
    return () => window.clearTimeout(t);
  }, [query]);
  useEffect(() => setPage(1), [q, status, stationId, range, sort]);

  useEffect(() => {
    if (isDemo) return;
    let active = true;
    setError("");
    const days = RANGES.find((r) => r.key === range)?.days;
    const from = days ? new Date(new Date().setHours(0, 0, 0, 0) - (days - 1) * 86_400_000).toISOString() : "";
    const filters = { code: "", status, from, to: "", stationId, sort, ...(receiptOnly ? {} : { q }) };
    (receiptOnly ? receiptService : orderService)
      .list(filters as OrderFilters, page, PAGE_SIZE)
      .then((r) => active && setData(r))
      .catch((e) => active && setError(e instanceof ApiRequestError ? e.message : "Không tải được danh sách đơn."));
    return () => {
      active = false;
    };
  }, [q, status, stationId, range, sort, page, retry, isDemo, receiptOnly]);

  // Số việc cần xử lý trên các chip (mỗi trạng thái một lần gọi nhẹ, pageSize = 1).
  useEffect(() => {
    // Chỉ điều phối mới xử lý duyệt / lên lịch / thất bại nên chỉ đếm cho vai trò này.
    if (isDemo || lockedStatus || receiptOnly || user?.role !== "DISPATCHER") return;
    let active = true;
    const base = { code: "", from: "", to: "", stationId: "", sort: "" };
    Promise.all(STATUS_CHIPS.filter((c) => c.count).map((c) =>
      orderService.list({ ...base, status: c.value }, 1, 1).then((p) => [c.value, p.total] as const)))
      .then((list) => active && setCounts(Object.fromEntries(list)))
      .catch(() => {});
    return () => {
      active = false;
    };
  }, [retry, isDemo, lockedStatus, receiptOnly, user?.role]);

  const pages = data ? Math.max(1, Math.ceil(data.total / data.pageSize)) : 1;
  const heading = title ?? (receiptOnly ? "Kiện chờ tiếp nhận" : pendingOnly ? "Yêu cầu chờ duyệt" : "Đơn hàng");
  const route = (o: OrderSummary) =>
    o.pickupStationId || o.dropoffStationId
      ? `${stationName.get(o.pickupStationId ?? "") ?? "Chưa chọn"} → ${stationName.get(o.dropoffStationId ?? "") ?? "Chưa chọn"}`
      : "Chờ điều phối chọn trạm";

  return (
    <div className="ch cx">
      <header className="cx-head">
        <div>
          <h1>{heading}</h1>
          <p>{data ? `${data.total.toLocaleString("vi-VN")} đơn` : "Đang tải…"}{subtitle ? ` · ${subtitle}` : ""}</p>
        </div>
      </header>

      {isDemo ? (
        <div className="ch-alert" role="status">Hãy đăng nhập bằng tài khoản thật để xem đơn.</div>
      ) : (
        <section className="ch-card cx-orders" aria-label="Danh sách đơn">
          <div className="cx-toolbar">
            {!receiptOnly && (
              <div className="ch-search-row cx-search">
                <label htmlFor="so-q" className="ch-sr">Tìm đơn</label>
                <Search size={16} aria-hidden="true" />
                <input id="so-q" value={query} onChange={(e) => setQuery(e.target.value)}
                  placeholder="Tìm theo mã đơn, tên, số điện thoại hoặc địa chỉ người nhận" />
              </div>
            )}
            <div className="ch-chips" role="group" aria-label="Khoảng thời gian tạo đơn">
              {RANGES.map((r) => (
                <button key={r.key} type="button" aria-pressed={range === r.key} className={range === r.key ? "on" : ""}
                  onClick={() => setRange(r.key)}>{r.label}</button>
              ))}
            </div>
          </div>
          {!lockedStatus && (
            <div className="ch-chips so-status" role="group" aria-label="Lọc theo trạng thái">
              {STATUS_CHIPS.map((c) => (
                <button key={c.value || "all"} type="button" aria-pressed={status === c.value}
                  className={`${status === c.value ? "on" : ""} ${c.count && counts[c.value] ? "work" : ""}`}
                  onClick={() => setStatus(c.value)}>
                  {c.label}{c.count && counts[c.value] != null && <span className="ch-count">{counts[c.value]}</span>}
                </button>
              ))}
            </div>
          )}
          <div className="so-filters">
            {!lockedStatus && (
              <select aria-label="Trạng thái khác" value={CHIP_VALUES.has(status) ? "" : status}
                onChange={(e) => setStatus(e.target.value)}>
                <option value="">Trạng thái khác…</option>
                {ORDER_STATUS_OPTIONS.filter(([v]) => !CHIP_VALUES.has(v)).map(([v, l]) => <option key={v} value={v}>{l}</option>)}
              </select>
            )}
            <select aria-label="Trạm" value={stationId} onChange={(e) => setStationId(e.target.value)}>
              <option value="">Mọi trạm</option>
              {stations.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </select>
            <select aria-label="Sắp xếp" value={sort} onChange={(e) => setSort(e.target.value)}>
              <option value="createdAt,desc">Mới nhất trước</option>
              <option value="createdAt,asc">Cũ nhất trước</option>
              <option value="updatedAt,desc">Cập nhật gần đây</option>
            </select>
          </div>

          {notice && (
            <div className="ch-success" role="status">
              {notice} <button type="button" className="so-dismiss" onClick={() => setNotice("")}>Đóng</button>
            </div>
          )}

          {error ? (
            <div className="ch-alert" role="alert">{error} <button type="button" onClick={() => setRetry((n) => n + 1)}>Thử lại</button></div>
          ) : !data ? (
            <p className="ch-muted ch-pad">Đang tải danh sách đơn…</p>
          ) : data.items.length === 0 ? (
            <div className="ch-empty small">
              <Inbox size={24} aria-hidden="true" />
              <p className="ch-muted">{q || stationId || range !== "all" || (!lockedStatus && status)
                ? "Không có đơn nào khớp bộ lọc."
                : pendingOnly ? "Không còn đơn nào chờ duyệt." : "Chưa có đơn nào."}</p>
            </div>
          ) : (
            <ul className="cx-list">
              {data.items.map((o) => {
                const act = actionLabel(user?.role, o.status, receiptOnly);
                const open = () => setViewId(o.id);
                return (
                  <li key={o.id}>
                    <div className="cx-row so-row">
                      <div className="cx-code">
                        <strong>{shortCode(o.id)}</strong>
                        <small>{hhmm(o.createdAt)} · {ddmmyyyy(o.createdAt)}</small>
                      </div>
                      <div className="cx-who">
                        <strong>{o.recipientName}</strong>
                        <small>{o.recipientAddressLine}</small>
                      </div>
                      <div className="cx-pkg">
                        {o.packageDescription ?? "—"}
                        <small>{o.packageWeightGrams ? `${formatWeight(o.packageWeightGrams)} · ` : ""}{route(o)}</small>
                      </div>
                      <StatusPill status={o.status} label={o.statusLabel} />
                      <button type="button" className={`so-act ${act.primary ? "primary" : ""}`} onClick={open}>
                        {act.label}{!act.primary && <ChevronRight size={15} aria-hidden="true" />}
                      </button>
                    </div>
                  </li>
                );
              })}
            </ul>
          )}

          {pages > 1 && (
            <nav className="cx-pager" aria-label="Phân trang">
              <button type="button" className="ch-btn ghost" disabled={page === 1} onClick={() => setPage((p) => p - 1)}>Trang trước</button>
              <span>Trang {page} / {pages}</span>
              <button type="button" className="ch-btn ghost" disabled={page >= pages} onClick={() => setPage((p) => p + 1)}>Trang sau</button>
            </nav>
          )}
        </section>
      )}

      {viewId && (
        <OrderQuickViewDialog
          orderId={viewId}
          onClose={() => setViewId(null)}
          onChanged={(message) => { setNotice(message); setRetry((n) => n + 1); }}
        />
      )}
    </div>
  );
}

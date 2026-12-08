import { ChevronRight, Inbox, Plus, Search } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { STATUS_FILTERS, ddmmyyyy, shortCode } from "../../lib/customerOrder";
import { orderService, type OrderFilters, type OrderSummary } from "../../lib/orderService";
import { formatWeight } from "../../lib/packageService";
import { StatusPill } from "../customer/CustomerUi";
import OrderQuickViewDialog from "./OrderQuickViewDialog";
import "../customer/customer-pages.css";

// "Đơn của tôi": tìm, lọc theo nhóm trạng thái và khoảng ngày trên 100 đơn gần nhất (khách hiếm khi nhiều hơn).
const NO_FILTERS: OrderFilters = { code: "", status: "", from: "", to: "", stationId: "", sort: "" };
const LIMIT = 100;
const PAGE_SIZE = 12;
const RANGES = [
  { key: "all", label: "Mọi thời gian", days: null },
  { key: "7", label: "7 ngày", days: 7 },
  { key: "30", label: "30 ngày", days: 30 },
] as const;

/** Bỏ dấu tiếng Việt để tìm "le loi" vẫn ra "Lê Lợi". */
const fold = (s: string) => s.normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "D").toLowerCase();

export default function CustomerOrdersPage() {
  const [orders, setOrders] = useState<OrderSummary[] | null>(null);
  const [total, setTotal] = useState(0);
  const [error, setError] = useState(false);
  const [query, setQuery] = useState("");
  const [status, setStatus] = useState("all");
  const [range, setRange] = useState<(typeof RANGES)[number]["key"]>("all");
  const [page, setPage] = useState(1);
  const [viewId, setViewId] = useState<string | null>(null); // đơn đang mở cửa sổ xem nhanh

  const load = () => {
    setError(false);
    orderService
      .list(NO_FILTERS, 1, LIMIT)
      .then((p) => {
        setOrders(p.items);
        setTotal(p.total);
      })
      .catch(() => setError(true));
  };
  useEffect(load, []);
  useEffect(() => setPage(1), [query, status, range]);

  const inRange = useMemo(() => {
    const days = RANGES.find((r) => r.key === range)?.days;
    if (!days) return orders ?? [];
    const since = Date.now() - days * 86_400_000;
    return (orders ?? []).filter((o) => Date.parse(o.createdAt) >= since);
  }, [orders, range]);
  const matched = useMemo(() => {
    const q = fold(query.trim().replace(/^#/, ""));
    if (!q) return inRange;
    return inRange.filter((o) =>
      o.id.toLowerCase().startsWith(q) || fold(o.recipientName).includes(q) || fold(o.recipientAddressLine).includes(q)
      || fold(o.packageDescription ?? "").includes(q));
  }, [inRange, query]);
  const active = STATUS_FILTERS.find((f) => f.key === status)!;
  const rows = matched.filter((o) => active.match(o.status));
  const pages = Math.max(1, Math.ceil(rows.length / PAGE_SIZE));
  const visible = rows.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);

  return (
    <div className="ch cx">
      <header className="cx-head">
        <div>
          <h1>Đơn của tôi</h1>
          <p>{orders === null ? "Đang tải…" : `${total} đơn${total > LIMIT ? `, hiển thị ${LIMIT} đơn gần nhất` : ""}`}</p>
        </div>
        <Link className="ch-btn primary inline" to="/deliveries/new"><Plus size={16} aria-hidden="true" /> Tạo đơn mới</Link>
      </header>

      <section className="ch-card cx-orders" aria-label="Danh sách đơn">
        <div className="cx-toolbar">
          <div className="ch-search-row cx-search">
            <label htmlFor="cx-q" className="ch-sr">Tìm đơn</label>
            <Search size={16} aria-hidden="true" />
            <input id="cx-q" value={query} onChange={(e) => setQuery(e.target.value)}
              placeholder="Tìm theo mã đơn, người nhận, địa chỉ hoặc hàng gửi" />
          </div>
          <div className="ch-chips" role="group" aria-label="Khoảng thời gian">
            {RANGES.map((r) => (
              <button key={r.key} type="button" aria-pressed={range === r.key} className={range === r.key ? "on" : ""}
                onClick={() => setRange(r.key)}>{r.label}</button>
            ))}
          </div>
        </div>
        <div className="ch-chips cx-status" role="group" aria-label="Lọc theo trạng thái">
          {STATUS_FILTERS.map((f) => (
            <button key={f.key} type="button" aria-pressed={status === f.key} className={status === f.key ? "on" : ""}
              onClick={() => setStatus(f.key)}>
              {f.label}<span className="ch-count">{matched.filter((o) => f.match(o.status)).length}</span>
            </button>
          ))}
        </div>

        {error ? (
          <div className="ch-alert" role="alert">Không tải được danh sách đơn. <button type="button" onClick={load}>Thử lại</button></div>
        ) : orders === null ? (
          <p className="ch-muted ch-pad">Đang tải đơn…</p>
        ) : rows.length === 0 ? (
          <div className="ch-empty small">
            <Inbox size={24} aria-hidden="true" />
            <p className="ch-muted">
              {orders.length === 0 ? "Bạn chưa có đơn nào. Tạo đơn đầu tiên để drone giao giúp bạn." : "Không có đơn nào khớp bộ lọc."}
            </p>
            {orders.length === 0 && <Link className="ch-btn ghost" to="/deliveries/new">Tạo đơn</Link>}
          </div>
        ) : (
          <ul className="cx-list">
            {visible.map((o) => (
              <li key={o.id}>
                <div className="cx-row" role="button" tabIndex={0} onClick={() => setViewId(o.id)}
                  onKeyDown={(e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); setViewId(o.id); } }}
                  aria-label={`Đơn ${shortCode(o.id)}, ${o.statusLabel}, gửi ${o.recipientName}`}>
                  <div className="cx-code">
                    <strong>{shortCode(o.id)}</strong>
                    <small>{ddmmyyyy(o.createdAt)}</small>
                  </div>
                  <div className="cx-who">
                    <strong>{o.recipientName}</strong>
                    <small>{o.recipientAddressLine}</small>
                  </div>
                  <div className="cx-pkg">
                    {o.packageDescription ?? "—"}
                    {o.packageWeightGrams ? <small>{formatWeight(o.packageWeightGrams)}</small> : null}
                  </div>
                  <StatusPill status={o.status} label={o.statusLabel} />
                  <ChevronRight size={18} className="cx-go" aria-hidden="true" />
                </div>
              </li>
            ))}
          </ul>
        )}

        {pages > 1 && (
          <nav className="cx-pager" aria-label="Phân trang">
            <button type="button" className="ch-btn ghost" disabled={page === 1} onClick={() => setPage((p) => p - 1)}>Trang trước</button>
            <span>Trang {page} / {pages}</span>
            <button type="button" className="ch-btn ghost" disabled={page === pages} onClick={() => setPage((p) => p + 1)}>Trang sau</button>
          </nav>
        )}
      </section>
      {viewId && <OrderQuickViewDialog orderId={viewId} onClose={() => { setViewId(null); load(); }} />}
    </div>
  );
}

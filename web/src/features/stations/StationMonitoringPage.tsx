import { ChevronRight, RefreshCw, Search, X } from "lucide-react";
import NoFlyBadge from "../../components/ui/NoFlyBadge";
import { useNoFlyStations } from "../../lib/useNoFlyStations";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link } from "react-router-dom";
import {
  stationService,
  type StationConnection,
  type StationMonitoring,
  type StationPackageLoad,
  type StationStatus,
} from "../../lib/stationService";
import { useAuth } from "../auth/AuthContext";
import "../orders/orders.css";
import ChargerIcon, { ChargerLegend } from "./ChargerIcon";
import "./chargers.css";

const STATUS_LABELS: Record<StationStatus, string> = {
  ACTIVE: "Hoạt động",
  MAINTENANCE: "Bảo trì",
  INACTIVE: "Ngừng",
};
const STATUS_ACTIONS: Record<StationStatus, string> = {
  ACTIVE: "Kích hoạt lại",
  MAINTENANCE: "Chuyển sang bảo trì",
  INACTIVE: "Ngừng hoạt động",
};
const ALL_STATUSES: StationStatus[] = ["ACTIVE", "MAINTENANCE", "INACTIVE"];

// Nhóm số kiện do backend tính (StationLoadRules.java).
const PACKAGE_GROUPS: { key: keyof StationPackageLoad; label: string; hint: string }[] = [
  { key: "scheduled", label: "Đã lên lịch", hint: "Trạm gửi, kiện chưa tới trạm" },
  { key: "preparing", label: "Chuẩn bị", hint: "Trạm gửi, đã nhận, chờ xuất phát" },
  { key: "inbound", label: "Đang tới", hint: "Trạm nhận, drone đang bay tới" },
  { key: "waitingPickup", label: "Chờ khách", hint: "Trạm nhận, kiện đã tới" },
];

const SORTS = {
  busy: { label: "Nhiều kiện nhất", fn: (a: StationMonitoring, b: StationMonitoring) => b.packages.processingTotal - a.packages.processingTotal || a.name.localeCompare(b.name, "vi") },
  name: { label: "Tên A → Z", fn: (a: StationMonitoring, b: StationMonitoring) => a.name.localeCompare(b.name, "vi") },
  full: { label: "Ít chỗ trống nhất", fn: (a: StationMonitoring, b: StationMonitoring) => a.slot.free - b.slot.free || a.name.localeCompare(b.name, "vi") },
} as const;
type SortKey = keyof typeof SORTS;

const PAGE_SIZE = 25;
const hhmm = (iso: string) => {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" });
};
const fold = (s: string) => s.normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "D").toLowerCase();
const CONN: Record<string, string> = { ONLINE: "Trực tuyến", OFFLINE: "Mất kết nối", UNKNOWN: "Chưa có dữ liệu" };
const CONN_SOURCE: Record<string, string> = { NONE: "chưa có thiết bị sạc báo về", CHARGER_HEARTBEAT: "heartbeat thiết bị sạc (giả lập)" };

/** Tóm tắt dàn sạc: số đầy / đang sạc / trống / bảo trì. */
function chargerSummary(row: StationMonitoring) {
  const c = { FULL: 0, CHARGING: 0, EMPTY: 0, MAINTENANCE: 0 };
  row.chargers.forEach((x) => { c[x.state] += 1; });
  return c;
}

/** Giám sát trạm: tổng quan cả hệ thống, bảng gọn mỗi trạm một dòng, bấm để xem chi tiết và đổi trạng thái. */
export default function StationMonitoringPage() {
  const { user } = useAuth();
  const canChangeStatus = user?.role === "LOGISTICS_MANAGER" || user?.role === "STATION_OPERATOR";
  const [rows, setRows] = useState<StationMonitoring[] | null>(null);
  const [loadError, setLoadError] = useState("");
  const [updatedAt, setUpdatedAt] = useState<Date | null>(null);
  const [loading, setLoading] = useState(false);
  const [query, setQuery] = useState("");
  const [status, setStatus] = useState<StationStatus | "">("");
  const [busyOnly, setBusyOnly] = useState(false);
  const [sort, setSort] = useState<SortKey>("busy");
  const [page, setPage] = useState(1);
  const [openId, setOpenId] = useState<string | null>(null);
  const [message, setMessage] = useState("");

  const noFly = useNoFlyStations(updatedAt);

  const load = useCallback(() => {
    setLoading(true);
    stationService
      .monitoring()
      .then((data) => { setRows(data); setLoadError(""); setUpdatedAt(new Date()); })
      .catch((e) => setLoadError(e instanceof Error ? e.message : "Không thể tải dữ liệu giám sát trạm."))
      .finally(() => setLoading(false));
  }, []);
  useEffect(() => {
    load();
    const t = window.setInterval(load, 30_000); // số kiện và sạc đổi liên tục: tự làm mới
    return () => window.clearInterval(t);
  }, [load]);
  useEffect(() => setPage(1), [query, status, busyOnly, sort]);

  const totals = useMemo(() => {
    const t = { ACTIVE: 0, MAINTENANCE: 0, INACTIVE: 0, offline: 0, processing: 0, waiting: 0 };
    (rows ?? []).forEach((r) => {
      t[r.status] += 1;
      if (r.connection.state === "OFFLINE") t.offline += 1;
      t.processing += r.packages.processingTotal;
      t.waiting += r.packages.waitingPickup;
    });
    return t;
  }, [rows]);

  const shown = useMemo(() => {
    const q = fold(query.trim());
    return (rows ?? [])
      .filter((r) => !status || r.status === status)
      .filter((r) => !busyOnly || r.packages.processingTotal > 0)
      .filter((r) => !q || fold(`${r.name} ${r.address ?? ""}`).includes(q))
      .sort(SORTS[sort].fn);
  }, [rows, status, busyOnly, query, sort]);
  const pages = Math.max(1, Math.ceil(shown.length / PAGE_SIZE));
  const visible = shown.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);
  const open = rows?.find((r) => r.id === openId) ?? null;

  return (
    <div className="ch cx">
      <header className="cx-head">
        <div>
          <h1>Giám sát trạm</h1>
          <p>
            {rows ? `${rows.length} trạm` : "Đang tải…"}
            {updatedAt ? ` · cập nhật lúc ${updatedAt.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit", second: "2-digit" })}, tự làm mới mỗi 30 giây` : ""}
          </p>
        </div>
        <button type="button" className="ch-btn ghost" disabled={loading} onClick={load}>
          <RefreshCw size={15} aria-hidden="true" /> {loading ? "Đang tải…" : "Tải lại"}
        </button>
      </header>

      {rows && (
        <div className="sm-stats" aria-label="Tổng quan">
          <Stat label="Đang hoạt động" value={totals.ACTIVE} tone="ok" />
          <Stat label="Bảo trì" value={totals.MAINTENANCE} tone={totals.MAINTENANCE ? "warn" : undefined} />
          <Stat label="Ngừng hoạt động" value={totals.INACTIVE} tone={totals.INACTIVE ? "bad" : undefined} />
          <Stat label="Mất kết nối" value={totals.offline} tone={totals.offline ? "bad" : undefined} />
          <Stat label="Kiện đang xử lý" value={totals.processing} />
          <Stat label="Kiện chờ khách lấy" value={totals.waiting} />
        </div>
      )}

      {message && (
        <div className="ch-success" role="status">
          {message} <button type="button" className="so-dismiss" onClick={() => setMessage("")}>Đóng</button>
        </div>
      )}

      <section className="ch-card cx-orders" aria-label="Danh sách trạm">
        <div className="cx-toolbar">
          <div className="ch-search-row cx-search">
            <label htmlFor="sm-q" className="ch-sr">Tìm trạm</label>
            <Search size={16} aria-hidden="true" />
            <input id="sm-q" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Tìm theo tên trạm hoặc phường" />
          </div>
          <div className="ch-chips" role="group" aria-label="Trạng thái vận hành">
            <button type="button" aria-pressed={!status} className={!status ? "on" : ""} onClick={() => setStatus("")}>
              Tất cả<span className="ch-count">{rows?.length ?? 0}</span>
            </button>
            {ALL_STATUSES.map((s) => (
              <button key={s} type="button" aria-pressed={status === s} className={status === s ? "on" : ""} onClick={() => setStatus(s)}>
                {STATUS_LABELS[s]}<span className="ch-count">{totals[s]}</span>
              </button>
            ))}
          </div>
        </div>
        <div className="so-filters">
          <label className="sm-toggle">
            <input type="checkbox" checked={busyOnly} onChange={(e) => setBusyOnly(e.target.checked)} /> Chỉ trạm đang có kiện
          </label>
          <select aria-label="Sắp xếp" value={sort} onChange={(e) => setSort(e.target.value as SortKey)}>
            {(Object.keys(SORTS) as SortKey[]).map((k) => <option key={k} value={k}>{SORTS[k].label}</option>)}
          </select>
        </div>

        {loadError && !rows ? (
          <div className="ch-alert" role="alert">{loadError} <button type="button" onClick={load}>Thử lại</button></div>
        ) : !rows ? (
          <p className="ch-muted ch-pad">Đang tải dữ liệu giám sát trạm…</p>
        ) : shown.length === 0 ? (
          <p className="ch-muted ch-pad">Không có trạm nào khớp bộ lọc.</p>
        ) : (
          <>
            <div className="sm-row sm-headrow" aria-hidden="true">
              <span>Trạm</span><span>Trạng thái</span><span>Sạc</span><span>Khung giờ này</span>
              {PACKAGE_GROUPS.map((g) => <span key={g.key} className="num" title={g.hint}>{g.label}</span>)}
              <span />
            </div>
            <ul className="cx-list">
              {visible.map((r) => {
                const c = chargerSummary(r);
                const usedPct = r.capacity ? Math.round((r.slot.used / r.capacity) * 100) : 0;
                return (
                  <li key={r.id}>
                    <button type="button" className="sm-row" onClick={() => setOpenId(r.id)} aria-label={`Xem trạm ${r.name}`}>
                      <span className="sm-name">
                        <strong>{r.name}</strong>
                        <small>{r.address ?? "Chưa có địa chỉ"}</small>
                        <NoFlyBadge ward={noFly.byId.get(r.id)} />
                      </span>
                      <span className="sm-state">
                        <span className={`sm-pill ${r.status.toLowerCase()}`}>{STATUS_LABELS[r.status]}</span>
                        <span className={`sm-dot ${r.connection.state.toLowerCase()}`} title={`Kết nối: ${CONN[r.connection.state] ?? r.connection.state}`} />
                      </span>
                      <span className="sm-chargers" title={`${c.FULL} đầy · ${c.CHARGING} đang sạc · ${c.EMPTY} trống · ${c.MAINTENANCE} bảo trì`}>
                        {r.chargers.map((x) => <i key={x.code} className={`sm-c ${x.state.toLowerCase()}`} />)}
                        <small>{c.FULL}/{r.chargers.length} đầy</small>
                      </span>
                      <span className="sm-slot">
                        <span className="sm-bar"><span style={{ width: `${usedPct}%` }} /></span>
                        <small>giữ {r.slot.used}/{r.capacity} · trống {r.slot.free}</small>
                      </span>
                      {PACKAGE_GROUPS.map((g) => (
                        <span key={g.key} className={`num ${r.packages[g.key] ? "has" : ""}`}>{r.packages[g.key]}</span>
                      ))}
                      <ChevronRight size={18} className="cx-go" aria-hidden="true" />
                    </button>
                  </li>
                );
              })}
            </ul>
          </>
        )}

        {pages > 1 && (
          <nav className="cx-pager" aria-label="Phân trang">
            <button type="button" className="ch-btn ghost" disabled={page === 1} onClick={() => setPage((p) => p - 1)}>Trang trước</button>
            <span>Trang {page} / {pages} · {shown.length} trạm</span>
            <button type="button" className="ch-btn ghost" disabled={page >= pages} onClick={() => setPage((p) => p + 1)}>Trang sau</button>
          </nav>
        )}
      </section>

      {open && (
        <StationDialog
          row={open}
          canChangeStatus={canChangeStatus}
          isOperator={user?.role === "STATION_OPERATOR"}
          onClose={() => setOpenId(null)}
          onChanged={(m) => { setMessage(m); load(); }}
        />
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

function connectionDetail(c: StationConnection) {
  const parts = [`Nguồn: ${CONN_SOURCE[c.source] ?? c.source}`];
  if (c.lastSeenAt) parts.push(`lần cuối ${new Date(c.lastSeenAt).toLocaleString("vi-VN")}`);
  return parts.join(" · ");
}

/** Chi tiết một trạm: dàn sạc, kết nối, khung giờ, số kiện; đổi trạng thái vận hành (nếu có quyền). */
function StationDialog({ row, canChangeStatus, isOperator, onClose, onChanged }: {
  row: StationMonitoring;
  canChangeStatus: boolean;
  isOperator: boolean;
  onClose: () => void;
  onChanged: (message: string) => void;
}) {
  const [confirm, setConfirm] = useState<StationStatus | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const closeRef = useRef<HTMLButtonElement>(null);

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

  async function change(next: StationStatus) {
    setBusy(true);
    setError("");
    try {
      await stationService.changeStatus(row.id, next);
      setConfirm(null);
      onChanged(`Đã chuyển ${row.name} sang "${STATUS_LABELS[next]}".`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "Không thể đổi trạng thái trạm.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="rv-backdrop" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div className="rv-dialog" role="dialog" aria-modal="true" aria-labelledby="sm-title">
        <header className="rv-head">
          <div>
            <h2 id="sm-title">{row.name} <span className={`sm-pill ${row.status.toLowerCase()}`}>{STATUS_LABELS[row.status]}</span></h2>
            <small>{row.address ?? "Chưa có địa chỉ"}</small>
          </div>
          <button ref={closeRef} type="button" className="rv-close" aria-label="Đóng" onClick={onClose}><X size={18} /></button>
        </header>
        <div className="rv-body">
          <section className="rv-box">
            <h3>Thiết bị sạc ({row.chargers.length})</h3>
            {row.chargers.length === 0 ? <span className="muted">Trạm chưa có thiết bị sạc.</span> : (
              <div className="charger-strip">
                {row.chargers.map((c) => <ChargerIcon key={c.code} code={c.code} state={c.state} percent={c.batteryPercent} />)}
              </div>
            )}
            <ChargerLegend />
          </section>

          <div className="rv-grid">
            <section className="rv-box">
              <h3>Kết nối</h3>
              <strong className={`sm-conn ${row.connection.state.toLowerCase()}`}>{CONN[row.connection.state] ?? row.connection.state}</strong>
              <span className="muted">{connectionDetail(row.connection)}</span>
            </section>
            <section className="rv-box">
              <h3>Khung giờ hiện tại</h3>
              <strong>{hhmm(row.slot.start)} – {hhmm(row.slot.end)}</strong>
              <span>Đang giữ {row.slot.used} / {row.capacity} chỗ · còn trống {row.slot.free}</span>
            </section>
          </div>

          <section className="rv-box">
            <h3>Số kiện</h3>
            <div className="sm-pk">
              {PACKAGE_GROUPS.map((g) => (
                <div key={g.key} title={g.hint}><strong>{row.packages[g.key]}</strong><span>{g.label}</span></div>
              ))}
            </div>
            <span className="muted">Đang ở trạm: {row.packages.atStation} · Tổng đang xử lý: {row.packages.processingTotal}</span>
          </section>

          {error && <p className="ch-field-error" role="alert">{error}</p>}
          <div className="sm-actions">
            {isOperator && <Link className="rv-more" to={`/stations/${row.id}/chargers`}>Chi tiết sạc và drone →</Link>}
            <span className="adr-spacer" />
            {canChangeStatus && (confirm ? (
              <>
                <span className="sm-confirm">Chuyển sang “{STATUS_LABELS[confirm]}”?</span>
                <button type="button" className="ch-btn ghost" disabled={busy} onClick={() => setConfirm(null)}>Thôi</button>
                <button type="button" className={`ch-btn ${confirm === "ACTIVE" ? "primary inline" : "danger"}`} disabled={busy} onClick={() => void change(confirm)}>
                  {busy ? "Đang đổi…" : "Xác nhận"}
                </button>
              </>
            ) : (
              ALL_STATUSES.filter((s) => s !== row.status).map((s) => (
                <button key={s} type="button" className="ch-btn ghost" onClick={() => setConfirm(s)}>{STATUS_ACTIONS[s]}</button>
              ))
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}

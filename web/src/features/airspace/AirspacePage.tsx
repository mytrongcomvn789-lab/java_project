import { lazy, Suspense, useCallback, useEffect, useMemo, useState } from "react";
import { Search, X } from "lucide-react";
import {
  airspaceService, type AffectedOrder, type FlightRoute, type NoFlyZone, type WardRestriction,
} from "../../lib/airspaceService";
import { stationService, type Station } from "../../lib/stationService";
import { ApiRequestError } from "../../lib/apiClient";
import { useAuth } from "../auth/AuthContext";
import { formatMinutes } from "../../lib/formatDuration";
import StationPicker, { fold } from "./StationPicker";
import type { TrialRoute } from "./AirspaceMap";

const AirspaceMap = lazy(() => import("./AirspaceMap"));

type Filter = "" | "noFly" | "allowed";
/** Thay đổi đang chờ xác nhận: các phường sẽ chuyển sang noFly. */
interface Pending { wards: WardRestriction[]; noFly: boolean; defaults?: boolean }

const km = (v: number) => `${v.toLocaleString("vi-VN")} km`;
const errorText = (e: unknown) =>
  e instanceof ApiRequestError && (e.status === 401 || e.status === 403) ? "Bạn không có quyền quản lý vùng cấm bay."
    : e instanceof Error && e.message ? e.message : "Không tải được dữ liệu vùng cấm bay, hãy thử lại.";

function AffectedList({ orders }: { orders: AffectedOrder[] }) {
  return (
    <ul className="as-affected" data-lenis-prevent>
      {orders.map((o) => (
        <li key={o.orderId}>
          <strong>#{o.orderId.slice(0, 8).toUpperCase()} · {o.statusLabel}</strong>
          <span>{o.pickupStationName} → {o.dropoffStationName}</span>
          <small>{o.reason}</small>
        </li>
      ))}
    </ul>
  );
}

/**
 * Vùng cấm bay theo phường, xã, đặc khu. Drone bay vòng theo đường ngắn nhất tránh các đơn vị đang cấm (đệm 150 m);
 * trạm nằm trong vùng cấm không được cất/hạ cánh; không còn đường (hoặc vòng quá xa) thì không giao drone.
 */
export default function AirspacePage() {
  const { user } = useAuth();
  const isAdmin = user?.role === "SYSTEM_ADMIN";
  const [wards, setWards] = useState<WardRestriction[] | null>(null);
  const [boundaries, setBoundaries] = useState<NoFlyZone[]>([]);
  const [buffer, setBuffer] = useState<[number, number][][]>([]);
  const [stations, setStations] = useState<Station[]>([]);
  const [error, setError] = useState("");
  const [message, setMessage] = useState("");
  const [query, setQuery] = useState("");
  const [filter, setFilter] = useState<Filter>("");
  const [selected, setSelected] = useState<string | null>(null);
  const [checked, setChecked] = useState<Set<string>>(new Set());
  // Hộp thoại xác nhận.
  const [pending, setPending] = useState<Pending | null>(null);
  const [affected, setAffected] = useState<AffectedOrder[] | null>(null); // null = đang tính
  const [affectedError, setAffectedError] = useState("");
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);
  // Thử đường bay giữa hai trạm.
  const [fromId, setFromId] = useState("");
  const [toId, setToId] = useState("");
  const [trial, setTrial] = useState<{ route: FlightRoute; map: TrialRoute } | null>(null);
  const [trialBusy, setTrialBusy] = useState(false);
  const [trialError, setTrialError] = useState("");

  /** Trạm (kèm cờ trong vùng cấm) và khoảng đệm đổi theo vùng cấm. */
  const loadMapData = useCallback(() => {
    stationService.list()
      .then((list) => setStations(list.filter((x) => x.latitude || x.longitude).sort((a, b) => a.name.localeCompare(b.name, "vi"))))
      .catch(() => undefined);
    airspaceService.buffer().then(setBuffer).catch(() => undefined);
  }, []);

  useEffect(() => {
    let active = true;
    Promise.all([airspaceService.wards(), airspaceService.boundaries()])
      .then(([w, b]) => { if (active) { setWards(w); setBoundaries(b); } })
      .catch((e) => active && setError(errorText(e)));
    loadMapData();
    return () => { active = false; };
  }, [loadMapData]);

  async function tryRoute() {
    const a = stations.find((x) => x.id === fromId), b = stations.find((x) => x.id === toId);
    if (!a || !b || a.id === b.id) return setTrialError("Chọn hai trạm khác nhau.");
    setTrialBusy(true);
    setTrialError("");
    try {
      const r = await airspaceService.route(a.latitude!, a.longitude!, b.latitude!, b.longitude!);
      const detour = r.waypoints.length > 2 ? r.waypoints : null;
      setTrial({
        route: r,
        map: {
          straight: [[a.longitude!, a.latitude!], [b.longitude!, b.latitude!]],
          detour,
          straightBlocked: r.status !== "DIRECT",
        },
      });
    } catch (e) {
      setTrial(null);
      setTrialError(errorText(e));
    } finally {
      setTrialBusy(false);
    }
  }

  const noFly = useMemo(() => new Set((wards ?? []).filter((w) => w.noFly).map((w) => w.code)), [wards]);
  const q = fold(query.trim());
  const shown = (wards ?? [])
    .filter((w) => !filter || (filter === "noFly") === w.noFly)
    .filter((w) => !q || fold(w.name).includes(q));
  const grounded = (wards ?? []).filter((w) => w.noFly).reduce((n, w) => n + w.stations.length, 0);
  const picked = (wards ?? []).filter((w) => checked.has(w.code));

  /** Nạp danh sách mặc định: chỉ các đơn vị chưa từng có trong bảng, vẫn xem trước ảnh hưởng rồi mới xác nhận. */
  async function askDefaults() {
    setMessage("");
    setError("");
    try {
      const preview = await airspaceService.defaultsPreview();
      const codes = new Set(preview.toAdd.map((x) => x.code));
      const list = (wards ?? []).filter((w) => codes.has(w.code));
      if (list.length === 0) return setMessage(`Danh sách mặc định (${preview.total} đơn vị) đã được nạp đủ, không có gì để thêm.`);
      ask(list, true, true);
    } catch (e) {
      setError(errorText(e));
    }
  }

  /** Mở hộp thoại xác nhận; bật cấm thì hỏi trước các đơn bị ảnh hưởng. */
  function ask(list: WardRestriction[], next: boolean, defaults = false) {
    const changing = list.filter((w) => w.noFly !== next);
    if (changing.length === 0) return;
    setPending({ wards: changing, noFly: next, defaults });
    setNote(changing.length === 1 ? changing[0].note ?? "" : "");
    setMessage("");
    setAffectedError("");
    setAffected(next ? null : []);
    if (next) {
      airspaceService.impact(changing.map((w) => w.code))
        .then(setAffected)
        .catch((e) => { setAffected([]); setAffectedError(errorText(e)); });
    }
  }

  async function save() {
    if (!pending) return;
    setBusy(true);
    try {
      const result = pending.defaults
        ? await airspaceService.loadDefaults()
        : await airspaceService.setWards(pending.wards.map((w) => w.code), pending.noFly, note);
      const next = new Map(result.wards.map((w) => [w.code, w]));
      setWards((list) => (list ?? []).map((w) => next.get(w.code) ?? w));
      airspaceService.reset(); // các bản đồ tuyến bay tải lại vùng cấm
      loadMapData();
      setTrial(null); // vùng cấm đổi thì đường thử cũ không còn đúng
      setChecked(new Set());
      const names = pending.wards.length === 1 ? pending.wards[0].name : `${pending.wards.length} phường, xã`;
      setMessage(pending.noFly
        ? `Đã cấm bay ${names}.${result.affectedOrders.length ? ` ${result.affectedOrders.length} đơn bị ảnh hưởng, đã báo điều phối và nhân viên trạm.` : ""}`
        : `Đã cho phép bay qua ${names}.`);
      setPending(null);
    } catch (e) {
      setError(errorText(e));
      setPending(null);
    } finally {
      setBusy(false);
    }
  }

  function toggleChecked(code: string) {
    setChecked((old) => {
      const next = new Set(old);
      if (!next.delete(code)) next.add(code);
      return next;
    });
  }

  const route = trial?.route;
  const longer = route && route.straightKm > 0 ? Math.round((route.distanceKm / route.straightKm - 1) * 100) : 0;

  return <div className="ch cx">
    <header className="cx-head">
      <div>
        <h1>Vùng cấm bay</h1>
        <p>Drone không bay qua ranh giới các phường, xã, đặc khu đang cấm mà bay vòng theo đường ngắn nhất; trạm nằm trong vùng cấm không được cất/hạ cánh.</p>
      </div>
      {isAdmin && <button type="button" className="ch-btn ghost inline" disabled={!wards} onClick={() => void askDefaults()}>
        Nạp danh sách mặc định
      </button>}
    </header>

    {message && <div className="ch-success" role="status">{message} <button type="button" className="so-dismiss" onClick={() => setMessage("")}>Đóng</button></div>}
    {error && <div className="ch-alert" role="alert">{error}</div>}

    <div className="sm-stats" aria-label="Tổng quan vùng cấm bay">
      <div className="sm-stat"><span>Đơn vị cấm bay</span><strong>{wards ? noFly.size : "–"}</strong><small>trên {wards?.length ?? "–"} phường, xã, đặc khu</small></div>
      <div className="sm-stat"><span>Trạm nằm trong vùng cấm</span><strong>{wards ? grounded : "–"}</strong><small>không dùng được để gửi/nhận</small></div>
      <div className="sm-stat"><span>Cách tính tuyến</span><strong className="as-small">Đường vòng ngắn nhất</strong><small>đệm an toàn 150 m, vòng quá xa thì chặn</small></div>
    </div>

    <div className="as-grid">
      <section className="ch-card as-map-card" aria-label="Bản đồ vùng cấm bay">
        <Suspense fallback={<div className="as-map as-map-wait">Đang tải bản đồ…</div>}>
          {boundaries.length > 0 ? <AirspaceMap boundaries={boundaries} noFly={noFly} selected={selected}
            onSelect={setSelected} stations={stations} buffer={buffer} trial={trial?.map ?? null} />
            : <div className="as-map as-map-wait">{error ? "Không tải được ranh giới" : "Đang tải ranh giới…"}</div>}
        </Suspense>
        <form className="as-trial" onSubmit={(e) => { e.preventDefault(); void tryRoute(); }} aria-label="Thử đường bay giữa hai trạm">
          <strong>Thử đường bay</strong>
          <StationPicker label="Trạm gửi" stations={stations} value={fromId} onChange={(id) => { setFromId(id); setTrial(null); }} />
          <StationPicker label="Trạm nhận" stations={stations} value={toId} onChange={(id) => { setToId(id); setTrial(null); }} />
          <button type="submit" className="ch-btn primary inline" disabled={trialBusy || !fromId || !toId}>{trialBusy ? "Đang tìm…" : "Tìm đường"}</button>
          {route && <span className="as-trial-result" role="status">
            <span className={`as-status ${route.status.toLowerCase()}`}>{route.status}</span>
            {route.status === "DIRECT" && <>Bay thẳng <b>{km(route.distanceKm)}</b>, khoảng {formatMinutes(route.minutes)}.</>}
            {route.status === "DETOUR" && <>Bay vòng <b>{km(route.distanceKm)}</b> (đường thẳng {km(route.straightKm)}, dài thêm {longer}%), khoảng {formatMinutes(route.minutes)}.</>}
            {route.status === "BLOCKED" && <>{route.reason}{route.distanceKm > 0 ? ` (dài thêm ${longer}%)` : ""}. Drone không được giao cho cặp trạm này.</>}
          </span>}
          {trialError && <span className="ch-field-error" role="alert">{trialError}</span>}
        </form>
        <p className="as-legend"><i className="no" /> Cấm bay <i className="ok" /> Cho phép <i className="buf" /> Đệm 150 m <i className="st" /> Trạm <i className="st off">✕</i> Trạm không dùng được · Ranh giới: © OpenStreetMap.</p>
      </section>

      <section className="ch-card cx-orders as-list-card" aria-label="Danh sách phường, xã">
        <div className="cx-toolbar">
          <div className="ch-search-row cx-search">
            <label htmlFor="as-q" className="ch-sr">Tìm phường, xã</label>
            <Search size={16} aria-hidden="true" />
            <input id="as-q" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Tìm phường, xã, đặc khu" />
          </div>
          <div className="ch-chips" role="group" aria-label="Lọc">
            {([["", "Tất cả", wards?.length ?? 0], ["noFly", "Cấm bay", noFly.size], ["allowed", "Cho phép", (wards?.length ?? 0) - noFly.size]] as const)
              .map(([v, label, n]) => <button key={v} type="button" aria-pressed={filter === v} className={filter === v ? "on" : ""} onClick={() => setFilter(v)}>
                {label}<span className="ch-count">{n}</span></button>)}
          </div>
        </div>
        {picked.length > 0 && <div className="as-bulk" role="group" aria-label="Thao tác cho các phường đã chọn">
          <strong>Đã chọn {picked.length}</strong>
          <button type="button" className="ch-btn danger inline" disabled={picked.every((w) => w.noFly)} onClick={() => ask(picked, true)}>Cấm bay</button>
          <button type="button" className="ch-btn primary inline" disabled={picked.every((w) => !w.noFly)} onClick={() => ask(picked, false)}>Bỏ cấm</button>
          <button type="button" className="ch-btn ghost" onClick={() => setChecked(new Set())}>Bỏ chọn</button>
        </div>}
        {wards === null ? <p className="ch-muted ch-pad">{error ? "" : "Đang tải danh sách…"}</p>
          : shown.length === 0 ? <p className="ch-muted ch-pad">Không có phường, xã nào khớp.</p>
          : <ul className="cx-list as-list" data-lenis-prevent>
            {shown.map((w) => <li key={w.code} className={`as-row ${selected === w.code ? "on" : ""}`}>
              <input type="checkbox" aria-label={`Chọn ${w.name}`} checked={checked.has(w.code)} onChange={() => toggleChecked(w.code)} />
              <button type="button" className="as-name" onClick={() => setSelected(w.code)}>
                <strong>{w.name}</strong>
                <small>{w.stations.length} trạm · {w.orderCount} đơn đang xử lý{w.noFly && w.stations.length ? " bị ảnh hưởng" : ""}{w.note ? ` · ${w.note}` : ""}</small>
              </button>
              <label className="as-switch">
                <input type="checkbox" role="switch" checked={w.noFly} onChange={() => ask([w], !w.noFly)} aria-label={`Cấm bay ${w.name}`} />
                <span aria-hidden="true" />
                Cấm bay
              </label>
            </li>)}
          </ul>}
      </section>
    </div>

    {pending && <div className="rv-backdrop" onMouseDown={(e) => e.target === e.currentTarget && !busy && setPending(null)}>
      <form className="rv-dialog" role="dialog" aria-modal="true" aria-labelledby="as-title" onSubmit={(e) => { e.preventDefault(); void save(); }}>
        <header className="rv-head">
          <div>
            <h2 id="as-title">{pending.noFly ? "Cấm bay " : "Cho phép bay qua "}{pending.wards.length === 1 ? pending.wards[0].name : `${pending.wards.length} phường, xã`}</h2>
            {pending.wards.length > 1 && <small>{pending.wards.map((w) => w.name).join(", ")}</small>}
          </div>
          <button type="button" className="rv-close" aria-label="Đóng" disabled={busy} onClick={() => setPending(null)}><X size={18} /></button>
        </header>
        <div className="rv-body">
          {pending.noFly && pending.wards.some((w) => w.stations.length > 0) && <p className="ch-alert" role="note">
            Các trạm sau sẽ ngừng gửi/nhận bằng drone: {pending.wards.flatMap((w) => w.stations).join(", ")}.</p>}
          {pending.noFly && (affected === null
            ? <p className="ch-muted" role="status">Đang tìm đơn bị ảnh hưởng…</p>
            : affectedError ? <p className="ch-field-error" role="alert">Không tính được đơn bị ảnh hưởng: {affectedError}</p>
            : affected.length === 0 ? <p className="ch-muted">Không có đơn đang xử lý nào bị ảnh hưởng.</p>
            : <><p><b>{affected.length} đơn bị ảnh hưởng.</b> Đơn không bị hủy; điều phối viên đổi trạm ngay trên đơn (đơn đang chuẩn bị thì phải báo giao thất bại trước).</p><AffectedList orders={affected} /></>)}
          {!pending.noFly && <p className="ch-muted">Các tuyến đang bay vòng qua đây sẽ được tính lại khi điều phối.</p>}
          {pending.defaults && <p className="ch-muted">Chỉ thêm đơn vị chưa từng được chỉnh. Phường đã có trong bảng, kể cả phường quản lý đã mở lại, được giữ nguyên.</p>}
          {!pending.defaults && <label className="cf-field">
            <span>Ghi chú (lý do, số văn bản, không bắt buộc)</span>
            <textarea rows={2} maxLength={300} value={note} disabled={busy} onChange={(e) => setNote(e.target.value)} />
          </label>}
          <div className="cu-edit-actions">
            <button type="button" className="ch-btn ghost" disabled={busy} onClick={() => setPending(null)}>Hủy</button>
            <button className={`ch-btn ${pending.noFly ? "danger" : "primary"} inline`} disabled={busy || affected === null}>
              {busy ? "Đang lưu…" : pending.noFly ? "Cấm bay" : "Cho phép bay"}</button>
          </div>
        </div>
      </form>
    </div>}
  </div>;
}

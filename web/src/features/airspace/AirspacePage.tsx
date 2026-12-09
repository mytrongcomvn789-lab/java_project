import { lazy, Suspense, useEffect, useMemo, useState } from "react";
import { MapPinOff, Search, ShieldCheck, X } from "lucide-react";
import { airspaceService, type FlightRoute, type NoFlyZone, type WardRestriction } from "../../lib/airspaceService";
import { stationService, type Station } from "../../lib/stationService";
import { ApiRequestError } from "../../lib/apiClient";

const AirspaceMap = lazy(() => import("./AirspaceMap"));

type Filter = "" | "noFly" | "allowed";
const fold = (s: string) => s.normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "D").toLowerCase();
const when = (v: string) => new Date(v).toLocaleDateString("vi-VN");
const errorText = (e: unknown) =>
  e instanceof ApiRequestError && (e.status === 401 || e.status === 403) ? "Bạn không có quyền quản lý vùng cấm bay."
    : e instanceof Error && e.message ? e.message : "Không tải được dữ liệu vùng cấm bay, hãy thử lại.";

/**
 * Vùng cấm bay giai đoạn 1: bật/tắt cấm bay theo phường, xã, đặc khu. Tuyến thẳng giữa hai trạm đi qua phường
 * cấm bay bị chặn khi duyệt và lên lịch; trạm nằm trong phường cấm bay không được gợi ý.
 */
export default function AirspacePage() {
  const [wards, setWards] = useState<WardRestriction[] | null>(null);
  const [boundaries, setBoundaries] = useState<NoFlyZone[]>([]);
  const [error, setError] = useState("");
  const [query, setQuery] = useState("");
  const [filter, setFilter] = useState<Filter>("");
  const [selected, setSelected] = useState<string | null>(null);
  const [editing, setEditing] = useState<WardRestriction | null>(null);
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  // Thử đường bay giữa hai trạm.
  const [stations, setStations] = useState<Station[]>([]);
  const [fromId, setFromId] = useState("");
  const [toId, setToId] = useState("");
  const [trial, setTrial] = useState<FlightRoute | null>(null);
  const [trialBusy, setTrialBusy] = useState(false);
  const [trialError, setTrialError] = useState("");

  useEffect(() => {
    let active = true;
    Promise.all([airspaceService.wards(), airspaceService.boundaries()])
      .then(([w, b]) => { if (active) { setWards(w); setBoundaries(b); } })
      .catch((e) => active && setError(errorText(e)));
    stationService.list()
      .then((list) => active && setStations(list.filter((x) => x.latitude && x.longitude).sort((a, b) => a.name.localeCompare(b.name, "vi"))))
      .catch(() => undefined);
    return () => { active = false; };
  }, []);

  async function tryRoute() {
    const a = stations.find((x) => x.id === fromId), b = stations.find((x) => x.id === toId);
    if (!a || !b || a.id === b.id) return setTrialError("Chọn hai trạm khác nhau.");
    setTrialBusy(true);
    setTrialError("");
    try {
      const r = await airspaceService.route(a.latitude!, a.longitude!, b.latitude!, b.longitude!);
      setTrial(r);
      if (!r.allowed) setTrialError(r.reason ?? "Không tìm được đường bay.");
    } catch (e) {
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

  function open(w: WardRestriction) {
    setSelected(w.code);
    setEditing(w);
    setNote(w.note ?? "");
    setMessage("");
  }

  async function save() {
    if (!editing) return;
    setBusy(true);
    try {
      const next = await airspaceService.setWard(editing.code, !editing.noFly, note);
      setWards((list) => (list ?? []).map((w) => (w.code === next.code ? next : w)));
      airspaceService.reset(); // các bản đồ tuyến bay tải lại vùng cấm
      setTrial(null); // vùng cấm đổi thì đường thử cũ không còn đúng
      setMessage(next.noFly
        ? `Đã cấm bay ${next.name}.${next.stations.length ? ` ${next.stations.length} trạm bên trong ngừng gửi/nhận bằng drone.` : ""}`
        : `Đã cho phép bay qua ${next.name}.`);
      setEditing(null);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  return <div className="ch cx">
    <header className="cx-head">
      <div>
        <h1>Vùng cấm bay</h1>
        <p>Drone không bay qua ranh giới các phường, xã, đặc khu đang cấm mà bay vòng theo đường ngắn nhất; trạm nằm trong vùng cấm không được cất/hạ cánh.</p>
      </div>
    </header>

    {message && <div className="ch-success" role="status">{message} <button type="button" className="so-dismiss" onClick={() => setMessage("")}>Đóng</button></div>}
    {error && <div className="ch-alert" role="alert">{error}</div>}

    <div className="sm-stats" aria-label="Tổng quan vùng cấm bay">
      <div className="sm-stat"><span>Đơn vị cấm bay</span><strong>{wards ? noFly.size : "–"}</strong><small>trên {wards?.length ?? "–"} phường, xã, đặc khu</small></div>
      <div className="sm-stat"><span>Trạm nằm trong vùng cấm</span><strong>{wards ? grounded : "–"}</strong><small>không dùng được để gửi/nhận</small></div>
      <div className="sm-stat"><span>Cách tính tuyến</span><strong className="as-small">Đường vòng ngắn nhất</strong><small>đồ thị tầm nhìn + Dijkstra, đệm 150 m</small></div>
    </div>

    <div className="as-grid">
      <section className="ch-card as-map-card" aria-label="Bản đồ vùng cấm bay">
        <Suspense fallback={<div className="as-map as-map-wait">Đang tải bản đồ…</div>}>
          {boundaries.length > 0 ? <AirspaceMap boundaries={boundaries} noFly={noFly} selected={selected}
            onSelect={(code) => { const w = wards?.find((x) => x.code === code); if (w) open(w); }}
            route={trial?.allowed ? trial.waypoints : null} />
            : <div className="as-map as-map-wait">{error ? "Không tải được ranh giới" : "Đang tải ranh giới…"}</div>}
        </Suspense>
        <form className="as-trial" onSubmit={(e) => { e.preventDefault(); void tryRoute(); }} aria-label="Thử đường bay giữa hai trạm">
          <strong>Thử đường bay</strong>
          <label className="ch-sr" htmlFor="as-from">Trạm gửi</label>
          <select id="as-from" value={fromId} onChange={(e) => setFromId(e.target.value)}>
            <option value="">Trạm gửi…</option>
            {stations.map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
          </select>
          <label className="ch-sr" htmlFor="as-to">Trạm nhận</label>
          <select id="as-to" value={toId} onChange={(e) => setToId(e.target.value)}>
            <option value="">Trạm nhận…</option>
            {stations.map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
          </select>
          <button type="submit" className="ch-btn primary inline" disabled={trialBusy || !fromId || !toId}>{trialBusy ? "Đang tìm…" : "Tìm đường"}</button>
          {trial?.allowed && <span className="as-trial-result" role="status">
            {trial.detour
              ? <>Bay vòng <b>{trial.distanceKm.toLocaleString("vi-VN")} km</b> (đường thẳng {trial.straightKm.toLocaleString("vi-VN")} km, dài hơn {Math.round((trial.distanceKm / trial.straightKm - 1) * 100)}%)</>
              : <>Bay thẳng <b>{trial.distanceKm.toLocaleString("vi-VN")} km</b>, không đi qua vùng cấm</>}
          </span>}
          {trialError && <span className="ch-field-error" role="alert">{trialError}</span>}
        </form>
        <p className="as-legend"><i className="no" /> Cấm bay <i className="ok" /> Cho phép · Bấm vào một phường để bật/tắt. Ranh giới: © OpenStreetMap.</p>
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
        {wards === null ? <p className="ch-muted ch-pad">{error ? "" : "Đang tải danh sách…"}</p>
          : shown.length === 0 ? <p className="ch-muted ch-pad">Không có phường, xã nào khớp.</p>
          : <ul className="cx-list as-list">
            {shown.map((w) => <li key={w.code} className={`as-row ${selected === w.code ? "on" : ""}`}>
              <button type="button" className="as-name" onClick={() => setSelected(w.code)}>
                <strong>{w.name}</strong>
                <small>{w.stations.length ? w.stations.join(", ") : "Không có trạm"}{w.note ? ` · ${w.note}` : ""}</small>
              </button>
              <span className={`sm-pill ${w.noFly ? "as-no" : "as-ok"}`}>{w.noFly ? "Cấm bay" : "Cho phép"}</span>
              <button type="button" className={`adr-icon ${w.noFly ? "" : "danger"}`} onClick={() => open(w)}>
                {w.noFly ? <><ShieldCheck size={15} aria-hidden="true" /> Cho phép</> : <><MapPinOff size={15} aria-hidden="true" /> Cấm bay</>}
              </button>
            </li>)}
          </ul>}
      </section>
    </div>

    {editing && <div className="rv-backdrop" onMouseDown={(e) => e.target === e.currentTarget && !busy && setEditing(null)}>
      <form className="rv-dialog" role="dialog" aria-modal="true" aria-labelledby="as-title" onSubmit={(e) => { e.preventDefault(); void save(); }}>
        <header className="rv-head">
          <div><h2 id="as-title">{editing.noFly ? `Cho phép bay qua ${editing.name}` : `Cấm bay ${editing.name}`}</h2>
            <small>{editing.noFly ? "Đang cấm bay" : "Đang cho phép"}{editing.updatedAt ? ` · cập nhật ${when(editing.updatedAt)}` : ""}</small></div>
          <button type="button" className="rv-close" aria-label="Đóng" disabled={busy} onClick={() => setEditing(null)}><X size={18} /></button>
        </header>
        <div className="rv-body">
          {!editing.noFly && editing.stations.length > 0 && <p className="ch-alert" role="note">
            {editing.stations.length} trạm nằm trong {editing.name} ({editing.stations.join(", ")}) sẽ ngừng gửi/nhận bằng drone.
            Đơn đã lên lịch qua phường này cần được điều phối kiểm tra lại.</p>}
          {!editing.noFly && <p className="ch-muted">Các tuyến đang bay ngang {editing.name} sẽ tự bay vòng (đường dài hơn, thời gian bay tăng).</p>}
          <label className="cf-field">
            <span>Ghi chú (lý do, số văn bản, không bắt buộc)</span>
            <textarea rows={2} maxLength={300} value={note} disabled={busy} onChange={(e) => setNote(e.target.value)} />
          </label>
          <div className="cu-edit-actions">
            <button type="button" className="ch-btn ghost" disabled={busy} onClick={() => setEditing(null)}>Hủy</button>
            <button className={`ch-btn ${editing.noFly ? "primary" : "danger"} inline`} disabled={busy}>
              {busy ? "Đang lưu…" : editing.noFly ? "Cho phép bay" : "Cấm bay"}</button>
          </div>
        </div>
      </form>
    </div>}
  </div>;
}

import { lazy, Suspense, useEffect, useState, type FormEvent } from "react";
import { PencilLine, Plus, Power, Search, X } from "lucide-react";
import NoFlyBadge from "../../components/ui/NoFlyBadge";
import { ApiRequestError } from "../../lib/apiClient";
import { stationService, type Station, type StationInput, type StationStatus } from "../../lib/stationService";
import { useAuth } from "../auth/AuthContext";
import "../orders/orders.css";

// Thư viện bản đồ khá nặng: chỉ tải khi mở form.
const StationLocationPicker = lazy(() => import("./StationLocationPicker"));

const PAGE_SIZE = 25;
const STATUS_LABEL: Record<StationStatus, string> = { ACTIVE: "Hoạt động", MAINTENANCE: "Bảo trì", INACTIVE: "Ngừng" };
const fold = (s: string) => s.normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "D").toLowerCase();

type TextField = "name" | "address" | "capacity";
type FormValues = Record<keyof StationInput, string>;
type FormErrors = Partial<Record<keyof FormValues, string>>;
const EMPTY: FormValues = { name: "", address: "", capacity: "", latitude: "", longitude: "" };

function validate(values: FormValues): FormErrors {
  const errors: FormErrors = {};
  if (!values.name.trim()) errors.name = "Tên trạm không được để trống";
  else if (values.name.trim().length > 200) errors.name = "Tên trạm tối đa 200 ký tự";
  if (!values.address.trim()) errors.address = "Địa chỉ trạm không được để trống";
  else if (values.address.trim().length > 300) errors.address = "Địa chỉ tối đa 300 ký tự";
  const capacity = Number(values.capacity);
  if (!values.capacity.trim() || !Number.isInteger(capacity) || capacity < 1)
    errors.capacity = "Sức chứa phải là số nguyên dương";
  if (!values.latitude || !values.longitude) errors.latitude = "Cần chọn vị trí trạm trên bản đồ";
  return errors;
}

export default function StationsPage() {
  const { user } = useAuth();
  const canManage = user?.role === "LOGISTICS_MANAGER";
  const [stations, setStations] = useState<Station[] | null>(null);
  const [editing, setEditing] = useState<Station | null>(null);
  const [showForm, setShowForm] = useState(false);
  const [values, setValues] = useState<FormValues>(EMPTY);
  const [fieldErrors, setFieldErrors] = useState<FormErrors>({});
  const [formError, setFormError] = useState("");
  const [loadError, setLoadError] = useState("");
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [revision, setRevision] = useState(0);
  const [query, setQuery] = useState("");
  const [status, setStatus] = useState<StationStatus | "">("");
  const [page, setPage] = useState(1);

  useEffect(() => {
    let active = true;
    setLoadError("");
    setStations(null);
    stationService.list().then(data => {
      if (active) setStations(data);
    }).catch(error => {
      if (active) setLoadError(error instanceof Error ? error.message : "Không thể tải danh sách trạm.");
    });
    return () => { active = false; };
  }, [revision]);

  function openForm(station: Station | null) {
    setEditing(station);
    setValues(station ? {
      name: station.name,
      address: station.address ?? "",
      capacity: String(station.capacity),
      // 0,0 = trạm cũ chưa có vị trí: để trống, buộc chọn lại.
      latitude: station.latitude || station.longitude ? String(station.latitude) : "",
      longitude: station.latitude || station.longitude ? String(station.longitude) : "",
    } : { ...EMPTY });
    setFieldErrors({});
    setFormError("");
    setMessage("");
    setShowForm(true);
  }

  async function save(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    const errors = validate(values);
    setFieldErrors(errors);
    setFormError("");
    setMessage("");
    if (Object.keys(errors).length) return;

    const input: StationInput = {
      name: values.name.trim(),
      address: values.address.trim(),
      capacity: Number(values.capacity),
      latitude: Number(values.latitude),
      longitude: Number(values.longitude),
    };
    setBusy(true);
    try {
      if (editing) await stationService.update(editing.id, input);
      else await stationService.create(input);
      setShowForm(false);
      setEditing(null);
      setMessage("Đã lưu thông tin trạm.");
      setRevision(value => value + 1);
    } catch (error) {
      setFormError(error instanceof Error ? error.message : "Không thể lưu trạm.");
      if (error instanceof ApiRequestError) {
        setFieldErrors(Object.fromEntries((error.errors ?? []).map(item => [item.field, item.message])));
      }
    } finally {
      setBusy(false);
    }
  }

  async function toggleStatus(station: Station) {
    if (busy || !canManage) return;
    setBusy(true);
    setFormError("");
    setMessage("");
    try {
      await stationService.changeStatus(station.id, station.status === "ACTIVE" ? "INACTIVE" : "ACTIVE");
      setMessage(station.status === "ACTIVE" ? "Đã ngừng hoạt động trạm." : "Đã kích hoạt trạm.");
      setRevision(value => value + 1);
    } catch (error) {
      setFormError(error instanceof Error ? error.message : "Không thể đổi trạng thái trạm.");
    } finally {
      setBusy(false);
    }
  }

  function field(name: TextField, label: string, type = "text", extra: Record<string, unknown> = {}) {
    const error = fieldErrors[name];
    return <div className="ch-field" key={name}>
      <label htmlFor={`station-${name}`}>{label} *</label>
      <input id={`station-${name}`} name={name} type={type} required value={values[name]} disabled={busy}
        aria-invalid={!!error} aria-describedby={error ? `station-${name}-error` : undefined}
        onChange={event => setValues(current => ({ ...current, [name]: event.target.value }))} {...extra} />
      {error && <p id={`station-${name}-error`} className="ch-field-error">{error}</p>}
    </div>;
  }

  const q = fold(query.trim());
  const shown = (stations ?? [])
    .filter(st => !status || st.status === status)
    .filter(st => !q || fold(`${st.name} ${st.address ?? ""}`).includes(q))
    .sort((a, b) => a.name.localeCompare(b.name, "vi"));
  const pages = Math.max(1, Math.ceil(shown.length / PAGE_SIZE));
  const visible = shown.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);
  const countOf = (st: StationStatus) => (stations ?? []).filter(x => x.status === st).length;

  return <div className="ch cx">
    <header className="cx-head">
      <div>
        <h1>{canManage ? "Quản lý trạm" : "Danh sách trạm"}</h1>
        <p>{stations ? `${stations.length} trạm` : "Đang tải…"} · vị trí, sức chứa và trạng thái hoạt động</p>
      </div>
      {canManage && <button type="button" className="ch-btn primary inline" disabled={busy} onClick={() => openForm(null)}>
        <Plus size={16} aria-hidden="true" /> Thêm trạm
      </button>}
    </header>

    {message && <div className="ch-success" role="status">{message} <button type="button" className="so-dismiss" onClick={() => setMessage("")}>Đóng</button></div>}
    {formError && !showForm && <div className="ch-alert" role="alert">{formError}</div>}

    <section className="ch-card cx-orders" aria-label="Danh sách trạm">
      <div className="cx-toolbar">
        <div className="ch-search-row cx-search">
          <label htmlFor="st-q" className="ch-sr">Tìm trạm</label>
          <Search size={16} aria-hidden="true" />
          <input id="st-q" value={query} onChange={e => { setQuery(e.target.value); setPage(1); }} placeholder="Tìm theo tên trạm hoặc địa chỉ" />
        </div>
        <div className="ch-chips" role="group" aria-label="Trạng thái">
          <button type="button" aria-pressed={!status} className={!status ? "on" : ""} onClick={() => { setStatus(""); setPage(1); }}>
            Tất cả<span className="ch-count">{stations?.length ?? 0}</span>
          </button>
          {(["ACTIVE", "MAINTENANCE", "INACTIVE"] as StationStatus[]).map(st => (
            <button key={st} type="button" aria-pressed={status === st} className={status === st ? "on" : ""} onClick={() => { setStatus(st); setPage(1); }}>
              {STATUS_LABEL[st]}<span className="ch-count">{countOf(st)}</span>
            </button>
          ))}
        </div>
      </div>

      {loadError ? <div className="ch-alert" role="alert">{loadError} <button type="button" onClick={() => setRevision(value => value + 1)}>Thử lại</button></div>
        : stations === null ? <p className="ch-muted ch-pad">Đang tải danh sách trạm…</p>
        : shown.length === 0 ? <p className="ch-muted ch-pad">Không có trạm nào khớp bộ lọc.</p>
        : <ul className="cx-list">
          {visible.map(station => <li key={station.id} className="st-row">
            <span className="sm-name">
              <strong>{station.name}</strong>
              <small>{station.address ?? "Chưa có địa chỉ"}</small>
              <NoFlyBadge ward={station.inNoFlyZone ? station.noFlyWard : undefined} />
            </span>
            <span className={`sm-pill ${station.status.toLowerCase()}`}>{STATUS_LABEL[station.status]}</span>
            <span className="st-cap"><strong>{station.capacity}</strong> drone cùng lúc</span>
            {canManage ? <span className="adr-actions st-actions">
              <button type="button" className="adr-icon" disabled={busy} onClick={() => openForm(station)}>
                <PencilLine size={15} aria-hidden="true" /> Sửa
              </button>
              <button type="button" className={`adr-icon ${station.status === "ACTIVE" ? "danger" : ""}`} disabled={busy} onClick={() => void toggleStatus(station)}>
                <Power size={15} aria-hidden="true" /> {station.status === "ACTIVE" ? "Ngừng" : "Kích hoạt"}
              </button>
            </span> : <span />}
          </li>)}
        </ul>}

      {pages > 1 && <nav className="cx-pager" aria-label="Phân trang">
        <button type="button" className="ch-btn ghost" disabled={page === 1} onClick={() => setPage(p => p - 1)}>Trang trước</button>
        <span>Trang {page} / {pages} · {shown.length} trạm</span>
        <button type="button" className="ch-btn ghost" disabled={page >= pages} onClick={() => setPage(p => p + 1)}>Trang sau</button>
      </nav>}
    </section>

    {showForm && <div className="rv-backdrop" onMouseDown={e => e.target === e.currentTarget && !busy && setShowForm(false)}>
      <form className="rv-dialog" role="dialog" aria-modal="true" aria-labelledby="st-form-title" onSubmit={save}>
        <header className="rv-head">
          <div><h2 id="st-form-title">{editing ? `Sửa ${editing.name}` : "Thêm trạm"}</h2>
            <small>Sức chứa là số drone tối đa đỗ đồng thời, chưa tính lịch giữ chỗ theo khung giờ.</small></div>
          <button type="button" className="rv-close" aria-label="Đóng" disabled={busy} onClick={() => setShowForm(false)}><X size={18} /></button>
        </header>
        <div className="rv-body">
          <div className="adr-form-grid">
            {field("name", "Tên trạm", "text", { maxLength: 200, placeholder: "Trạm + tên phường" })}
            {field("capacity", "Sức chứa (drone cùng lúc)", "number", { min: 1, step: 1 })}
          </div>
          {field("address", "Địa chỉ", "text", { maxLength: 300, placeholder: "Số nhà, đường, phường, thành phố" })}
          <div className="ch-field">
            <span className="st-picker-label">Vị trí trạm *</span>
            <Suspense fallback={<p className="ch-muted">Đang tải bản đồ…</p>}>
              <StationLocationPicker disabled={busy}
                latitude={values.latitude ? Number(values.latitude) : null}
                longitude={values.longitude ? Number(values.longitude) : null}
                onPick={(lat, lng) => {
                  setValues(current => ({ ...current, latitude: String(lat), longitude: String(lng) }));
                  setFieldErrors(current => ({ ...current, latitude: undefined, longitude: undefined }));
                }} />
            </Suspense>
            {(fieldErrors.latitude ?? fieldErrors.longitude) && <p className="ch-field-error">{fieldErrors.latitude ?? fieldErrors.longitude}</p>}
          </div>
          {formError && <p role="alert" className="ch-field-error">{formError}</p>}
          <div className="cu-edit-actions">
            <button type="button" className="ch-btn ghost" disabled={busy} onClick={() => setShowForm(false)}>Hủy</button>
            <button className="ch-btn primary inline" disabled={busy}>{busy ? "Đang lưu…" : "Lưu trạm"}</button>
          </div>
        </div>
      </form>
    </div>}
  </div>;
}

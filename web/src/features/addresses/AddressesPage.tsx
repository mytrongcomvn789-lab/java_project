import { useEffect, useState, type FormEvent } from "react";
import { ApiRequestError } from "../../lib/apiClient";
import { addressService, type Address, type AddressInput, type AddressPage } from "../../lib/addressService";
import CustomerGate from "./CustomerGate";
import { MapPin, PencilLine, Plus, Search, Star, Trash2 } from "lucide-react";
import { useAuth } from "../auth/AuthContext";
import { defaultPickup, distanceKm, km } from "../../lib/customerOrder";
import { stationService, type Station } from "../../lib/stationService";
import "../home/customer-home.css";
import "../customer/customer-pages.css";

/** Trạm đang hoạt động gần địa chỉ nhất (đường chim bay); trạm chưa có tọa độ thì bỏ qua. */
function nearestStation(a: Address, stations: Station[]): { station: Station; km: number } | null {
  let best: { station: Station; km: number } | null = null;
  for (const s of stations) {
    if (s.status !== "ACTIVE" || !s.latitude || !s.longitude) continue;
    const d = distanceKm(a.latitude, a.longitude, s.latitude, s.longitude);
    if (!best || d < best.km) best = { station: s, km: d };
  }
  return best;
}
const fold = (s: string) => s.normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "D").toLowerCase();

type FormValues = Record<"label" | "recipientName" | "phone" | "addressLine", string>;
const EMPTY: FormValues = { label: "", recipientName: "", phone: "", addressLine: "" };

export default function AddressesPage() {
  return <CustomerGate><AddressBook /></CustomerGate>;
}
function AddressBook() {
  const { user } = useAuth();
  const [stations, setStations] = useState<Station[]>([]);
  const [defaultId, setDefaultId] = useState<string | null>(() => (user ? defaultPickup.get(user.id) : null));
  const [query, setQuery] = useState("");
  const [data, setData] = useState<AddressPage | null>(null);
  const [page, setPage] = useState(1);
  const [revision, setRevision] = useState(0);
  const [loadError, setLoadError] = useState("");
  const [formError, setFormError] = useState("");
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [message, setMessage] = useState("");
  const [values, setValues] = useState<FormValues>(EMPTY);
  const [editing, setEditing] = useState<Address | null>(null);
  const [showForm, setShowForm] = useState(false);
  const [deleting, setDeleting] = useState<Address | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => { stationService.list().then(setStations).catch(() => {}); }, []);
  function toggleDefault(a: Address) {
    if (!user) return;
    const next = defaultId === a.id ? null : a.id;
    defaultPickup.set(user.id, next);
    setDefaultId(next);
    setMessage(next ? `Đã đặt “${a.label}” làm địa chỉ lấy hàng mặc định.` : "Đã bỏ địa chỉ lấy hàng mặc định.");
  }
  useEffect(() => {
    let active = true; setLoadError(""); setData(null);
    addressService.list(page, 10).then(result => {
      if (!active) return;
      if (page > 1 && result.items.length === 0) { setPage(p => p - 1); return; }
      setData(result);
    }).catch(e => { if (active) setLoadError(e.message); });
    return () => { active = false; };
  }, [page, revision]);

  function openForm(address: Address | null) {
    setEditing(address); setDeleting(null); setMessage(""); setFormError(""); setFieldErrors({});
    setValues(address ? {
      label: address.label, recipientName: address.recipientName, phone: address.phone,
      addressLine: address.addressLine,
    } : { ...EMPTY });
    setShowForm(true);
  }
  async function save(event: FormEvent) {
    event.preventDefault(); if (busy) return;
    setBusy(true); setFormError(""); setFieldErrors({}); setMessage("");
    const input: AddressInput = {
      label: values.label.trim(), recipientName: values.recipientName.trim(), phone: values.phone.trim(),
      addressLine: values.addressLine.trim(),
    }; // Tọa độ do server tự tìm từ địa chỉ đầy đủ.
    try {
      if (editing) await addressService.update(editing.id, input);
      else await addressService.create(input);
      setShowForm(false); setEditing(null); setMessage("Đã lưu địa chỉ.");
      setPage(1); setRevision(n => n + 1);
    } catch (e) {
      setFormError(e instanceof Error ? e.message : "Không thể lưu địa chỉ.");
      if (e instanceof ApiRequestError) setFieldErrors(Object.fromEntries((e.errors ?? []).map(f => [f.field, f.message])));
    } finally { setBusy(false); }
  }
  async function remove() {
    if (!deleting || busy) return;
    setBusy(true); setFormError(""); setMessage("");
    try {
      await addressService.remove(deleting.id);
      setDeleting(null); setMessage("Đã xóa địa chỉ khỏi sổ."); setRevision(n => n + 1);
    } catch (e) { setFormError(e instanceof Error ? e.message : "Không thể xóa địa chỉ."); }
    finally { setBusy(false); }
  }
  function field(name: keyof FormValues, label: string, type = "text", extra = {}) {
    return <div className="ch-field" key={name}>
      <label htmlFor={name}>{label} <span aria-hidden="true">*</span></label>
      <input id={name} name={name} type={type} required value={values[name]} disabled={busy}
        aria-invalid={!!fieldErrors[name]} aria-describedby={fieldErrors[name] ? name + "-error" : undefined}
        onChange={e => setValues(v => ({ ...v, [name]: e.target.value }))} {...extra} />
      {fieldErrors[name] && <p id={name + "-error"} className="ch-field-error">{fieldErrors[name]}</p>}
    </div>;
  }
  const count = data ? `${data.total} địa chỉ trong sổ` : "Đang tải…";
  const shown = data?.items.filter(a => !query.trim() || fold(`${a.label} ${a.recipientName} ${a.phone} ${a.addressLine}`).includes(fold(query.trim()))) ?? [];

  return <div className="ch cx">
    <header className="cx-head">
      <div>
        <h1>Quản lí địa chỉ</h1>
        <p>{count} · dùng làm nơi lấy hàng khi tạo đơn</p>
      </div>
      <button type="button" className="ch-btn primary inline" disabled={busy} onClick={() => openForm(null)}>
        <Plus size={16} aria-hidden="true" /> Thêm địa chỉ
      </button>
    </header>

    {message && <div className="ch-success" role="status">{message}</div>}

    {showForm && <form className="ch-card adr-form" onSubmit={save}>
      <h2>{editing ? "Sửa địa chỉ" : "Thêm địa chỉ mới"}</h2>
      <div className="adr-form-grid">
        {field("label", "Nhãn địa chỉ", "text", { maxLength: 500, placeholder: "Nhà riêng, văn phòng…" })}
        {field("recipientName", "Tên người liên hệ", "text", { maxLength: 500, autoComplete: "name" })}
        {field("phone", "Số điện thoại", "tel", { maxLength: 16, pattern: "\\+?[0-9]{9,15}", autoComplete: "tel", title: "9–15 chữ số, có thể bắt đầu bằng +" })}
        {field("addressLine", "Địa chỉ đầy đủ", "text", { maxLength: 500, autoComplete: "street-address", placeholder: "Số nhà, đường, phường, TP.HCM" })}
      </div>
      <p className="ch-note">Hệ thống tự tìm vị trí từ địa chỉ để chọn trạm gần nhất.</p>
      {formError && <p role="alert" className="ch-field-error">{formError}</p>}
      <div className="ch-actions">
        <button type="button" className="ch-btn ghost" disabled={busy} onClick={() => setShowForm(false)}>Hủy</button>
        <button className="ch-btn primary inline" disabled={busy}>{busy ? "Đang lưu…" : "Lưu địa chỉ"}</button>
      </div>
    </form>}

    {deleting && <section className="ch-card adr-form" role="alertdialog" aria-modal="false" aria-labelledby="delete-address-title">
      <h2 id="delete-address-title">Xóa địa chỉ “{deleting.label}”?</h2>
      <p className="ch-muted">Địa chỉ sẽ không còn trong sổ để chọn khi tạo đơn mới.</p>
      {formError && <p role="alert" className="ch-field-error">{formError}</p>}
      <div className="ch-actions">
        <button type="button" className="ch-btn ghost" disabled={busy} onClick={() => setDeleting(null)}>Giữ địa chỉ</button>
        <button type="button" className="ch-btn danger" disabled={busy} onClick={remove}>{busy ? "Đang xóa…" : "Xóa địa chỉ"}</button>
      </div>
    </section>}

    {loadError ? <div className="ch-alert" role="alert">{loadError}{" "}
      <button type="button" onClick={() => setRevision(n => n + 1)}>Thử lại</button></div>
      : !data ? <p className="ch-muted">Đang tải sổ địa chỉ…</p>
      : <>
        {data.total > 3 && <div className="ch-search-row adr-search">
          <Search size={15} aria-hidden="true" />
          <input value={query} onChange={e => setQuery(e.target.value)} placeholder="Tìm theo nhãn, tên, số điện thoại, địa chỉ" aria-label="Tìm địa chỉ" />
        </div>}
        {!data.total && <div className="ch-card ch-empty small">
          <MapPin size={24} aria-hidden="true" />
          <p className="ch-muted">Chưa có địa chỉ nào. Thêm địa chỉ của bạn để dùng làm nơi lấy hàng.</p>
        </div>}
        <div className="adr-grid">
          {shown.map(address => {
            const near = nearestStation(address, stations);
            const isDefault = defaultId === address.id;
            return <article key={address.id} className={`ch-card adr-card ${isDefault ? "default" : ""}`}>
              <div className="adr-title">
                <h3>{address.label}</h3>
                {isDefault && <span className="adr-badge">Mặc định lấy hàng</span>}
              </div>
              <p className="adr-who"><strong>{address.recipientName}</strong> · {address.phone}</p>
              <p className="adr-line">{address.addressLine}</p>
              {near && <p className="adr-near"><MapPin size={14} aria-hidden="true" /> Trạm gần nhất: <strong>{near.station.name}</strong> · {km(near.km)}</p>}
              <div className="adr-actions">
                <button type="button" className={`adr-star ${isDefault ? "on" : ""}`} disabled={busy} aria-pressed={isDefault}
                  onClick={() => toggleDefault(address)}>
                  <Star size={14} aria-hidden="true" /> {isDefault ? "Bỏ mặc định" : "Đặt làm mặc định"}
                </button>
                <span className="adr-spacer" />
                <button type="button" className="adr-icon" disabled={busy} aria-label={`Sửa ${address.label}`} title="Sửa" onClick={() => openForm(address)}>
                  <PencilLine size={15} aria-hidden="true" /> Sửa
                </button>
                <button type="button" className="adr-icon danger" disabled={busy} aria-label={`Xóa ${address.label}`} title="Xóa" onClick={() => {
                  setShowForm(false); setFormError(""); setMessage(""); setDeleting(address);
                }}>
                  <Trash2 size={15} aria-hidden="true" /> Xóa
                </button>
              </div>
            </article>;
          })}
        </div>
        {data.total > 10 && <nav aria-label="Phân trang địa chỉ" className="cx-pager">
          <button type="button" className="ch-btn ghost" disabled={busy || page === 1} onClick={() => setPage(p => p - 1)}>Trang trước</button>
          <span>Trang {page} / {Math.ceil(data.total / 10)}</span>
          <button type="button" className="ch-btn ghost" disabled={busy || page * 10 >= data.total} onClick={() => setPage(p => p + 1)}>Trang sau</button>
        </nav>}
      </>}
  </div>;
}

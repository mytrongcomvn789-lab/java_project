import { Check, House, ImagePlus, Plus, Search, Store, X } from "lucide-react";
import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import SecureImage from "../../components/ui/SecureImage";
import { ApiRequestError } from "../../lib/apiClient";
import { addressService, type Address, type AddressInput } from "../../lib/addressService";
import {
  MAX_WEIGHT_KG,
  PACKAGE_SIZES,
  PACKAGE_SIZE_KEYS,
  PICKUP_METHODS,
  defaultPickup,
  km,
  money,
  stationsNear,
  type PackageSize,
  type PickupMethod,
} from "../../lib/customerOrder";
import { ALLOWED_IMAGE_TYPES, uploadImage } from "../../lib/fileService";
import { explainOrderError } from "../../lib/orderErrors";
import {
  buildOrderRequest,
  hasOrderErrors,
  mapOrderServerErrors,
  validateOrderForm,
  type OrderFormErrors,
  type OrderRequestBody,
} from "../../lib/orderForm";
import { orderService, type PriceQuote } from "../../lib/orderService";
import { stationService, type Station } from "../../lib/stationService";
import {
  EMPTY_PACKAGE_FORM,
  mapServerErrors,
  toPackageInput,
  validatePackageForm,
  type PackageFormValues,
} from "../../lib/packageService";
import { useAuth } from "../auth/AuthContext";
import "../customer/customer-pages.css";
import "../home/customer-home.css";
import PackagingAdvice from "./PackagingAdvice";

export interface OrderFormInitial {
  pkg: PackageFormValues;
  pickupMethod?: PickupMethod;
  dropOffStationId?: string | null;
}

type Snapshot = { name: string; phone: string; addressLine: string };

interface Props {
  initial?: OrderFormInitial;
  // Khi sửa đơn: nơi lấy hàng và người nhận hiện tại (đơn lưu bản chụp; form tự chọn lại địa chỉ trùng trong sổ).
  currentPickup?: Snapshot | null;
  currentRecipient?: Snapshot;
  submitLabel: string;
  // Ném lỗi (ApiRequestError) nếu thất bại; thành công thì trang gọi tự chuyển trang.
  onSubmit: (body: OrderRequestBody) => Promise<void>;
  onCancel?: () => void;
  // Chỉ có khi SỬA đơn: nút "Tải lại đơn" khi gặp lỗi phiên bản/trạng thái.
  onReload?: () => void;
}

const STEPS = ["Địa chỉ", "Gói hàng", "Xác nhận"] as const;
const MAX_PHOTOS = 3; // khớp app.order-package.max-photos của backend
const TIER = { SMALL: "Nhỏ", MEDIUM: "Vừa", BULKY: "Cồng kềnh" } as const;
const fold = (s: string) => s.normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "D").toLowerCase();
const sameAs = (a: Address, s?: Snapshot | null) =>
  !!s && a.addressLine.trim() === s.addressLine.trim() && a.recipientName.trim() === s.name.trim() && a.phone === s.phone;
const sizeOf = (p: PackageFormValues): PackageSize | "custom" =>
  PACKAGE_SIZE_KEYS.find((k) => {
    const [l, w, h] = PACKAGE_SIZES[k].dims;
    return Number(p.lengthCm) === l && Number(p.widthCm) === w && Number(p.heightCm) === h;
  }) ?? (p.lengthCm || p.widthCm || p.heightCm ? "custom" : "S");

// Biểu mẫu đơn dùng chung cho TẠO và SỬA, chia 3 bước, khung giá bên phải cập nhật khi đủ thông tin.
// Khách không chọn trạm: hệ thống gợi ý trạm gần nhất, điều phối viên xác nhận khi duyệt.
export default function OrderForm({ initial, currentPickup, currentRecipient, submitLabel, onSubmit, onCancel, onReload }: Props) {
  const { user } = useAuth();
  const [addresses, setAddresses] = useState<Address[] | null>(null);
  const [pickupId, setPickupId] = useState<string | null>(null);
  const [recipientId, setRecipientId] = useState<string | null>(null);
  const [method, setMethod] = useState<PickupMethod>(initial?.pickupMethod ?? "DROP_OFF");
  const [stations, setStations] = useState<Station[] | null>(null);
  const [stationId, setStationId] = useState<string | null>(initial?.dropOffStationId ?? null);
  const [pkg, setPkg] = useState<PackageFormValues>(() => {
    const start = initial?.pkg ?? EMPTY_PACKAGE_FORM;
    if (start.lengthCm) return start;
    const [l, w, h] = PACKAGE_SIZES.S.dims;
    return { ...start, lengthCm: String(l), widthCm: String(w), heightCm: String(h) };
  });
  const [size, setSize] = useState<PackageSize | "custom">(() => sizeOf(initial?.pkg ?? EMPTY_PACKAGE_FORM));
  const [step, setStep] = useState(0);
  const [errors, setErrors] = useState<OrderFormErrors>({ pkg: {} });
  const [formError, setFormError] = useState("");
  const [mustReload, setMustReload] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [quote, setQuote] = useState<PriceQuote | null>(null);
  const [quoteError, setQuoteError] = useState("");

  // Sổ địa chỉ: khi sửa đơn, chọn lại đúng địa chỉ cũ nếu còn trong sổ; khi tạo, dùng địa chỉ lấy hàng mặc định.
  useEffect(() => {
    addressService.list(1, 100).then((p) => {
      setAddresses(p.items);
      const saved = user ? defaultPickup.get(user.id) : null;
      const pick = currentPickup !== undefined
        ? p.items.find((a) => sameAs(a, currentPickup))
        : p.items.find((a) => a.id === saved) ?? p.items[0];
      const recv = currentRecipient
        ? p.items.find((a) => sameAs(a, currentRecipient))
        : p.items.find((a) => a.id !== pick?.id);
      setPickupId(pick?.id ?? null);
      setRecipientId(recv?.id ?? null);
    }).catch(() => setAddresses([]));
    stationService.list().then(setStations).catch(() => setStations([]));
    // Chỉ chạy một lần khi mở form.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const pickup = addresses?.find((a) => a.id === pickupId) ?? null;
  const recipient = addresses?.find((a) => a.id === recipientId) ?? null;
  // Trạm để khách tự mang kiện đến: gần địa chỉ người gửi nhất lên đầu.
  const near = useMemo(
    () => (pickup && stations ? stationsNear(stations, pickup.latitude, pickup.longitude) : []),
    [pickup, stations],
  );
  useEffect(() => {
    if (near.length && !near.some((n) => n.id === stationId)) setStationId(near[0].id);
  }, [near, stationId]);
  const dropOff = near.find((n) => n.id === stationId) ?? null;
  const values = {
    pickupAddressId: pickupId, addressId: recipientId, pkg, pickupMethod: method,
    dropOffStationId: method === "DROP_OFF" ? stationId : null,
  };

  // Báo giá thật khi đủ địa chỉ và gói hàng hợp lệ; chờ người dùng gõ xong 400 ms.
  const quoteKey = JSON.stringify(values);
  useEffect(() => {
    setQuote(null);
    setQuoteError("");
    if (!pickupId || !recipientId || pickupId === recipientId) return;
    const pkgErrors = validatePackageForm({ ...pkg, description: pkg.description || "Báo giá" });
    if (Object.keys(pkgErrors).length) return;
    let active = true;
    const timer = window.setTimeout(() => {
      orderService
        .quote(buildOrderRequest({ ...values, pkg: { ...pkg, description: pkg.description || "Báo giá" } }))
        .then((q) => active && setQuote(q))
        .catch((e) => active && setQuoteError(e instanceof Error ? e.message : "Chưa tính được giá."));
    }, 400);
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [quoteKey]);

  function check(target: number): boolean {
    const found = validateOrderForm(values);
    if (pickupId && recipientId && pickupId === recipientId) found.address = "Người nhận phải khác địa chỉ người gửi";
    if (method === "DROP_OFF" && !stationId) found.pickup = "Chọn trạm bạn sẽ mang kiện đến";
    const relevant: OrderFormErrors = target === 0
      ? { pickup: found.pickup, address: found.address, pkg: {} }
      : found;
    setErrors(relevant);
    if (hasOrderErrors(relevant)) {
      setFormError("Vui lòng kiểm tra lại các mục báo lỗi.");
      return false;
    }
    setFormError("");
    return true;
  }

  function next(e?: FormEvent) {
    e?.preventDefault();
    if (step === 0 && !check(0)) return;
    if (step === 1 && !check(1)) return;
    setStep((s) => Math.min(2, s + 1));
    window.scrollTo({ top: 0, behavior: "smooth" });
  }

  async function submit() {
    if (submitting || mustReload || !check(1)) return;
    setSubmitting(true);
    setFormError("");
    try {
      await onSubmit(buildOrderRequest(values));
    } catch (err) {
      const api = err instanceof ApiRequestError ? err : null;
      const fieldErrors = { ...mapOrderServerErrors(api?.errors), pkg: mapServerErrors(api?.errors) };
      setErrors(fieldErrors);
      if (onReload) {
        const info = explainOrderError(err);
        setFormError(info.message);
        setMustReload(info.mustReload);
      } else {
        setFormError((err instanceof Error ? err.message : "Không gửi được yêu cầu, vui lòng thử lại.")
          + (api?.status ? "" : " Bạn có thể gửi lại, hệ thống sẽ không tạo đơn trùng."));
      }
      if (fieldErrors.pickup || fieldErrors.address) setStep(0);
      else if (Object.keys(fieldErrors.pkg).length) setStep(1);
    } finally {
      setSubmitting(false);
    }
  }

  function chooseSize(s: PackageSize | "custom") {
    setSize(s);
    if (s !== "custom") {
      const [l, w, h] = PACKAGE_SIZES[s].dims;
      setPkg((p) => ({ ...p, lengthCm: String(l), widthCm: String(w), heightCm: String(h) }));
    }
  }

  const addAddress = (a: Address) => setAddresses((list) => [a, ...(list ?? [])]);
  const setP = <K extends keyof PackageFormValues>(k: K, v: PackageFormValues[K]) => setPkg((p) => ({ ...p, [k]: v }));

  return (
    <div className="ch ofm">
      <ol className="ofm-steps" aria-label="Các bước tạo đơn">
        {STEPS.map((label, i) => (
          <li key={label} className={i === step ? "now" : i < step ? "done" : ""}>
            <button type="button" disabled={i > step} onClick={() => setStep(i)} aria-current={i === step ? "step" : undefined}>
              <span>{i < step ? <Check size={14} /> : i + 1}</span>{label}
            </button>
          </li>
        ))}
      </ol>

      <div className="ofm-grid">
        <form className="ch-card ofm-main" onSubmit={next} noValidate>
          {step === 0 && (
            <>
              <h2>Phương thức giao hàng</h2>
              <div className="ofm-methods" role="radiogroup" aria-label="Phương thức giao hàng">
                {PICKUP_METHODS.map((m) => (
                  <label key={m.value} className={`ofm-method ${method === m.value ? "on" : ""}`}>
                    <input type="radio" name="ofm-method" value={m.value} checked={method === m.value}
                      onChange={() => setMethod(m.value)} />
                    <span className="ofm-radio" aria-hidden="true" />
                    {m.value === "HOME_PICKUP" ? <House size={18} aria-hidden="true" /> : <Store size={18} aria-hidden="true" />}
                    <span><strong>{m.label}</strong><small>{m.hint}</small></span>
                  </label>
                ))}
              </div>
              <h2>Người gửi</h2>
              <AddressSelect id="ofm-pickup" addresses={addresses} value={pickupId} onChange={setPickupId}
                onCreated={(a) => { addAddress(a); setPickupId(a.id); }} placeholder="Chọn địa chỉ người gửi" />
              {currentPickup && !pickup && addresses && (
                <p className="ch-note">Địa chỉ người gửi cũ ({currentPickup.addressLine}) không còn trong sổ: hãy chọn lại.</p>
              )}

              {method === "DROP_OFF" && (
                <div className="ch-field">
                  <label htmlFor="ofm-station">Trạm bạn mang kiện đến</label>
                  {!pickup ? (
                    <p className="ch-note">Chọn địa chỉ người gửi để xem các trạm gần bạn.</p>
                  ) : stations === null ? (
                    <p className="ch-note">Đang tải danh sách trạm…</p>
                  ) : (
                    <select id="ofm-station" value={stationId ?? ""} onChange={(e) => setStationId(e.target.value)}>
                      {near.map((n, i) => (
                        <option key={n.id} value={n.id}>{n.name} · {km(n.km)}{i === 0 ? " (gần nhất)" : ""}</option>
                      ))}
                    </select>
                  )}
                  {dropOff?.address && <p className="ch-note">Địa chỉ trạm: {dropOff.address}</p>}
                </div>
              )}
              {errors.pickup && <p className="ch-field-error" role="alert">{errors.pickup}</p>}

              <h2>Giao cho ai?</h2>
              <AddressSelect id="ofm-recipient" addresses={addresses} value={recipientId} onChange={setRecipientId}
                onCreated={(a) => { addAddress(a); setRecipientId(a.id); }} placeholder="Chọn người nhận" />
              {errors.address && <p className="ch-field-error" role="alert">{errors.address}</p>}
              {currentRecipient && !recipient && addresses && (
                <p className="ch-note">Người nhận cũ ({currentRecipient.name}, {currentRecipient.addressLine}) không còn trong sổ: hãy chọn lại.</p>
              )}
              <p className="ch-note">Trạm nhận là trạm gần người nhận nhất; điều phối viên xác nhận trạm khi duyệt đơn.</p>
            </>
          )}

          {step === 1 && (
            <>
              <h2>Gói hàng</h2>
              <div className="ch-row ofm-row">
                <div className="ch-field grow">
                  <label htmlFor="ofm-desc">Hàng gửi *</label>
                  <input id="ofm-desc" value={pkg.description} maxLength={500} placeholder="Ví dụ: hộp thuốc, tài liệu, linh kiện"
                    aria-invalid={!!errors.pkg.description} onChange={(e) => setP("description", e.target.value)} />
                  {errors.pkg.description && <p className="ch-field-error">{errors.pkg.description}</p>}
                </div>
                <div className="ch-field narrow">
                  <label htmlFor="ofm-weight">Khối lượng (kg) *</label>
                  <input id="ofm-weight" inputMode="decimal" value={pkg.weightKg} placeholder="0,5"
                    aria-invalid={!!errors.pkg.weightKg} onChange={(e) => setP("weightKg", e.target.value)} />
                  {errors.pkg.weightKg && <p className="ch-field-error">{errors.pkg.weightKg}</p>}
                </div>
              </div>
              <p className="ch-note">Drone chở tối đa {MAX_WEIGHT_KG} kg, mỗi cạnh tối đa 50 cm.</p>
              <PackagingAdvice description={pkg.description} />

              <fieldset className="ch-sizes">
                <legend>Kích thước</legend>
                <div className="ofm-sizes">
                  {[...PACKAGE_SIZE_KEYS, "custom" as const].map((s) => (
                    <label key={s} className={`ch-size ${size === s ? "on" : ""}`}>
                      <input type="radio" name="ofm-size" checked={size === s} onChange={() => chooseSize(s)} />
                      <span>
                        <strong>{s === "custom" ? "Tự nhập" : `${PACKAGE_SIZES[s].label} · ${PACKAGE_SIZES[s].dims.join("×")} cm`}</strong>
                        <small>{s === "custom" ? "Nhập kích thước thật của kiện" : PACKAGE_SIZES[s].hint}</small>
                      </span>
                    </label>
                  ))}
                </div>
              </fieldset>
              {size === "custom" && (
                <div className="ofm-dims">
                  {([["lengthCm", "Dài"], ["widthCm", "Rộng"], ["heightCm", "Cao"]] as const).map(([k, label]) => (
                    <div className="ch-field" key={k}>
                      <label htmlFor={`ofm-${k}`}>{label} (cm) *</label>
                      <input id={`ofm-${k}`} inputMode="decimal" value={pkg[k]} aria-invalid={!!errors.pkg[k]}
                        onChange={(e) => setP(k, e.target.value)} />
                      {errors.pkg[k] && <p className="ch-field-error">{errors.pkg[k]}</p>}
                    </div>
                  ))}
                </div>
              )}

              <PhotoPicker ids={pkg.photoFileIds} onChange={(ids) => setP("photoFileIds", ids)} />
              {errors.pkg.photoFileIds && <p className="ch-field-error">{errors.pkg.photoFileIds}</p>}
            </>
          )}

          {step === 2 && (
            <>
              <h2>Kiểm tra lại trước khi gửi</h2>
              <dl className="ofm-review">
                <div><dt>Người gửi</dt><dd>{pickup ? <><strong>{pickup.recipientName}</strong> · {pickup.phone}<br />{pickup.addressLine}</> : "—"}</dd></div>
                <div><dt>Giao hàng</dt><dd>{PICKUP_METHODS.find((m) => m.value === method)!.label}
                  {method === "DROP_OFF" && dropOff && <><br />{dropOff.name}{dropOff.address ? ` · ${dropOff.address}` : ""}</>}</dd></div>
                <div><dt>Người nhận</dt><dd>{recipient ? <><strong>{recipient.recipientName}</strong> · {recipient.phone}<br />{recipient.addressLine}</> : "—"}</dd></div>
                <div><dt>Gói hàng</dt><dd><strong>{pkg.description}</strong><br />{pkg.weightKg} kg · {pkg.lengthCm} × {pkg.widthCm} × {pkg.heightCm} cm · {pkg.photoFileIds.length} ảnh</dd></div>
              </dl>
              {pkg.photoFileIds.length > 0 && (
                <ul className="cod-photos">
                  {pkg.photoFileIds.map((fid, i) => <li key={fid}><SecureImage fileId={fid} alt={`Ảnh ${i + 1}`} className="cod-photo" /></li>)}
                </ul>
              )}
            </>
          )}

          {formError && <p className="ch-field-error" role="alert">{formError}</p>}
          <div className="ofm-nav">
            {step > 0 ? (
              <button type="button" className="ch-btn ghost" disabled={submitting} onClick={() => setStep((s) => s - 1)}>Quay lại</button>
            ) : onCancel ? (
              <button type="button" className="ch-btn ghost" onClick={onCancel}>Hủy chỉnh sửa</button>
            ) : <span />}
            {mustReload && onReload ? (
              <button type="button" className="ch-btn ghost" onClick={onReload}>Tải lại đơn</button>
            ) : step < 2 ? (
              <button type="submit" className="ch-btn primary inline">Tiếp tục</button>
            ) : (
              <button type="button" className="ch-btn primary inline" disabled={submitting || !quote} onClick={() => void submit()}>
                {submitting ? "Đang gửi…" : submitLabel}
              </button>
            )}
          </div>
        </form>

        <aside className="ch-card ofm-price" aria-label="Phí giao dự kiến" aria-live="polite">
          <h2>Phí giao dự kiến</h2>
          {quote ? (
            <>
              <p className="ofm-total">{money(quote.totalFee)}</p>
              <p className="ch-note">{quote.pickupStationName ?? "Trạm gửi"} → {quote.dropoffStationName ?? "Trạm nhận"} · {km(quote.distanceKm)}</p>
              <dl className="cod-fee">
                <div><dt>Phí cơ bản</dt><dd>{money(quote.baseFee)}</dd></div>
                <div><dt>Loại kiện ({TIER[quote.tier]})</dt><dd>{money(quote.categoryFee)}</dd></div>
                <div><dt>Quãng đường</dt><dd>{money(quote.distanceFee)}</dd></div>
              </dl>
              <p className="ch-note">Giá demo, chưa thu tiền. Điều phối đổi trạm làm tăng giá thì cần bạn đồng ý lại.</p>
            </>
          ) : (
            <p className="ch-note">{quoteError || "Chọn hai địa chỉ và nhập khối lượng để xem giá."}</p>
          )}
        </aside>
      </div>
    </div>
  );
}

// ---------------------------------------------------------------- chọn địa chỉ (có tìm kiếm, thêm mới tại chỗ)

function AddressSelect({ id, addresses, value, onChange, onCreated, placeholder }: {
  id: string; addresses: Address[] | null; value: string | null; onChange: (id: string) => void;
  onCreated: (a: Address) => void; placeholder: string;
}) {
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState("");
  const [adding, setAdding] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  const selected = addresses?.find((a) => a.id === value) ?? null;
  const list = useMemo(() => {
    const f = fold(q.trim());
    return (addresses ?? []).filter((a) => !f || fold(`${a.label} ${a.recipientName} ${a.phone} ${a.addressLine}`).includes(f));
  }, [addresses, q]);

  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => { if (!box.current?.contains(e.target as Node)) setOpen(false); };
    document.addEventListener("mousedown", close);
    return () => document.removeEventListener("mousedown", close);
  }, [open]);

  if (addresses === null) return <p className="ch-muted">Đang tải sổ địa chỉ…</p>;
  if (adding) return <NewAddressForm onCancel={() => setAdding(false)} onSaved={(a) => { onCreated(a); setAdding(false); }} />;

  return (
    <div className="ofm-select" ref={box}>
      <button type="button" id={id} className={`ofm-picked ${selected ? "" : "empty"}`} aria-haspopup="listbox" aria-expanded={open}
        onClick={() => setOpen((o) => !o)}>
        {selected ? (
          <span><strong>{selected.label} · {selected.recipientName}</strong><small>{selected.phone} · {selected.addressLine}</small></span>
        ) : <span className="ch-muted">{addresses.length ? placeholder : "Sổ địa chỉ trống"}</span>}
        <span className="ofm-change">{selected ? "Đổi" : "Chọn"}</span>
      </button>
      {open && (
        <div className="ofm-pop">
          <div className="ch-search-row">
            <Search size={15} aria-hidden="true" />
            <input autoFocus value={q} onChange={(e) => setQ(e.target.value)} placeholder="Tìm theo tên, số điện thoại, địa chỉ" aria-label="Tìm địa chỉ" />
          </div>
          <ul role="listbox" aria-label="Sổ địa chỉ">
            {list.map((a) => (
              <li key={a.id} role="option" aria-selected={a.id === value}>
                <button type="button" onClick={() => { onChange(a.id); setOpen(false); setQ(""); }}>
                  <strong>{a.label} · {a.recipientName}</strong><small>{a.phone} · {a.addressLine}</small>
                </button>
              </li>
            ))}
            {list.length === 0 && <li className="ch-muted ofm-none">Không có địa chỉ khớp.</li>}
          </ul>
        </div>
      )}
      <button type="button" className="ofm-add" onClick={() => { setOpen(false); setAdding(true); }}>
        <Plus size={15} aria-hidden="true" /> Thêm địa chỉ mới
      </button>
    </div>
  );
}

function NewAddressForm({ onSaved, onCancel }: { onSaved: (a: Address) => void; onCancel: () => void }) {
  const [v, setV] = useState<AddressInput>({ label: "", recipientName: "", phone: "", addressLine: "" });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [fields, setFields] = useState<Record<string, string>>({});

  async function save() {
    setBusy(true);
    setError("");
    setFields({});
    try {
      onSaved(await addressService.create({
        label: v.label.trim(), recipientName: v.recipientName.trim(), phone: v.phone.trim(), addressLine: v.addressLine.trim(),
      }));
    } catch (e) {
      setError(e instanceof Error ? e.message : "Không lưu được địa chỉ.");
      if (e instanceof ApiRequestError) setFields(Object.fromEntries((e.errors ?? []).map((f) => [f.field, f.message])));
    } finally {
      setBusy(false);
    }
  }

  const input = (k: keyof AddressInput, label: string, extra: Record<string, string> = {}) => (
    <div className="ch-field" key={k}>
      <label htmlFor={`na-${k}`}>{label} *</label>
      <input id={`na-${k}`} value={v[k]} disabled={busy} onChange={(e) => setV((x) => ({ ...x, [k]: e.target.value }))} {...extra} />
      {fields[k] && <p className="ch-field-error">{fields[k]}</p>}
    </div>
  );

  return (
    <div className="ofm-new">
      <strong>Thêm địa chỉ vào sổ</strong>
      <div className="ofm-new-grid">
        {input("label", "Nhãn", { placeholder: "Nhà riêng, văn phòng…", maxLength: "500" })}
        {input("recipientName", "Tên người nhận", { autoComplete: "name", maxLength: "500" })}
        {input("phone", "Số điện thoại", { type: "tel", autoComplete: "tel", maxLength: "16" })}
        {input("addressLine", "Địa chỉ đầy đủ", { placeholder: "Số nhà, đường, phường, TP.HCM", maxLength: "500" })}
      </div>
      <p className="ch-note">Hệ thống tự tìm vị trí từ địa chỉ để chọn trạm gần nhất.</p>
      {error && <p className="ch-field-error" role="alert">{error}</p>}
      <div className="ch-actions">
        <button type="button" className="ch-btn ghost" disabled={busy} onClick={onCancel}>Hủy</button>
        <button type="button" className="ch-btn primary inline" disabled={busy} onClick={() => void save()}>{busy ? "Đang lưu…" : "Lưu địa chỉ"}</button>
      </div>
    </div>
  );
}

// ---------------------------------------------------------------- ảnh gói hàng

function PhotoPicker({ ids, onChange }: { ids: string[]; onChange: (ids: string[]) => void }) {
  const input = useRef<HTMLInputElement>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  const pick = useCallback(async (file: File | undefined) => {
    if (!file) return;
    setError("");
    if (!ALLOWED_IMAGE_TYPES.includes(file.type)) return setError("Chỉ nhận ảnh JPEG, PNG hoặc WebP.");
    if (file.size > 5 * 1024 * 1024) return setError("Ảnh tối đa 5 MB.");
    setBusy(true);
    try {
      const uploaded = await uploadImage(file, "PACKAGE_PHOTO");
      onChange([...ids, uploaded.id]);
    } catch (e) {
      setError(e instanceof ApiRequestError ? e.message : "Tải ảnh thất bại, vui lòng thử lại.");
    } finally {
      setBusy(false);
      if (input.current) input.current.value = "";
    }
  }, [ids, onChange]);

  return (
    <div className="ofm-photos">
      <span className="ofm-label">Ảnh gói hàng <small>(không bắt buộc, tối đa {MAX_PHOTOS} ảnh)</small></span>
      <ul>
        {ids.map((fid, i) => (
          <li key={fid}>
            <SecureImage fileId={fid} alt={`Ảnh gói hàng ${i + 1}`} className="cod-photo" />
            <button type="button" aria-label={`Xóa ảnh ${i + 1}`} onClick={() => onChange(ids.filter((x) => x !== fid))}><X size={14} /></button>
          </li>
        ))}
        {ids.length < MAX_PHOTOS && (
          <li>
            <button type="button" className="ofm-photo-add" disabled={busy} onClick={() => input.current?.click()}>
              <ImagePlus size={20} aria-hidden="true" />
              <span>{busy ? "Đang tải…" : "Thêm ảnh"}</span>
            </button>
            <input ref={input} type="file" hidden accept={ALLOWED_IMAGE_TYPES.join(",")} onChange={(e) => void pick(e.target.files?.[0])} />
          </li>
        )}
      </ul>
      {error && <p className="ch-field-error" role="alert">{error}</p>}
    </div>
  );
}

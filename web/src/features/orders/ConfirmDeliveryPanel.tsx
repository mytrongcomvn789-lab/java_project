import { useRef, useState } from "react";
import ImageUploader from "../../components/ui/ImageUploader";
import { explainConfirmError } from "../../lib/deliveryConfirmationErrors";
import { deliveryConfirmationService, type PickupCredential } from "../../lib/deliveryConfirmationService";
import type { OrderDetail } from "../../lib/orderService";

interface Props {
  order: OrderDetail;
  onConfirmed: (message: string) => void; // trang cha tải lại đơn (đơn đã sang DELIVERED)
  onReload: () => void;
}

type Mode = "phone" | "otp" | "qr";

const MODES: { value: Mode; label: string }[] = [
  { value: "phone", label: "4 số cuối SĐT" },
  { value: "otp", label: "Mã OTP" },
  { value: "qr", label: "Mã QR" },
];

/** Che số điện thoại, giữ 3 số đầu: nhân viên phải hỏi người nhận 4 số cuối chứ không đọc được trên màn hình. */
function maskPhone(phone: string) {
  const digits = phone.replace(/\D/g, "");
  if (digits.length < 7) return "•••";
  return `${digits.slice(0, 3)} ••• ${"•".repeat(4)}`;
}

/**
 * Nhân viên TRẠM NHẬN trao kiện cho người nhận rồi xác nhận: đơn tự sang Đã giao, người gửi không phải làm gì.
 * Mặc định đối chiếu 4 số cuối điện thoại người nhận + ảnh lúc trao kiện; OTP/QR vẫn dùng được nếu khách có mã.
 * Backend kiểm tra lại quyền, trạm, thông tin người nhận, ảnh và phiên bản (If-Match); UI chỉ chặn gửi thiếu.
 */
export default function ConfirmDeliveryPanel({ order, onConfirmed, onReload }: Props) {
  const [mode, setMode] = useState<Mode>("phone");
  const [code, setCode] = useState("");
  const [note, setNote] = useState("");
  const [photoFileId, setPhotoFileId] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [mustReload, setMustReload] = useState(false);
  const inFlight = useRef(false);

  const value = code.trim();
  const credentialReady = mode === "phone" ? /^\d{4}$/.test(value) : mode === "otp" ? value.length >= 4 : value.length > 0;
  const canSubmit = credentialReady && !!photoFileId && !busy && !mustReload;
  // Nút bị khóa thì nói rõ còn thiếu gì, thay vì chỉ làm mờ nút.
  const missing = [
    !credentialReady &&
      (mode === "phone" ? "nhập 4 số cuối điện thoại người nhận" : mode === "otp" ? "nhập mã OTP" : "dán nội dung mã QR"),
    !photoFileId && "tải ảnh lúc trao kiện",
  ].filter(Boolean);

  const credential = (): PickupCredential =>
    mode === "phone" ? { recipientPhoneLast4: value } : mode === "otp" ? { otp: value } : { qrToken: value };

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    if (!canSubmit || inFlight.current || !photoFileId) return;
    inFlight.current = true;
    setBusy(true);
    setError("");
    try {
      await deliveryConfirmationService.confirm(order, credential(), photoFileId, note);
      onConfirmed("Đã xác nhận giao cho người nhận. Đơn chuyển sang Đã giao.");
    } catch (err) {
      const info = explainConfirmError(err);
      setError(info.message);
      setMustReload(info.mustReload);
      if (info.clearCode) setCode("");
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <section className="card customer-panel" aria-label="Xác nhận giao hàng">
      <h3>Xác nhận đã giao cho người nhận</h3>
      <dl className="rc-facts">
        <div><dt>Người nhận</dt><dd>{order.recipient.name}</dd></div>
        <div><dt>Điện thoại</dt><dd className="mono">{maskPhone(order.recipient.phone)}</dd></div>
      </dl>

      {error && <p role="alert" className="ch-field-error">{error}</p>}

      {mustReload ? (
        <button type="button" onClick={onReload}>Tải lại đơn</button>
      ) : (
        <form className="cf-form" onSubmit={(e) => void submit(e)}>
          <div className="ch-chips" role="radiogroup" aria-label="Cách đối chiếu người nhận">
            {MODES.map((m) => (
              <button key={m.value} type="button" role="radio" aria-checked={mode === m.value}
                className={mode === m.value ? "on" : ""} disabled={busy}
                onClick={() => { setMode(m.value); setCode(""); setError(""); }}>
                {m.label}
              </button>
            ))}
          </div>

          <label className="cf-field">
            <span>
              {mode === "phone"
                ? "Hỏi người nhận 4 số cuối số điện thoại"
                : mode === "otp" ? "Mã OTP khách đưa" : "Nội dung mã QR"}
            </span>
            {mode === "qr" ? (
              <input value={code} onChange={(e) => setCode(e.target.value)} autoComplete="off" maxLength={200} disabled={busy} />
            ) : (
              <input
                className="cf-code"
                value={code}
                onChange={(e) => setCode(e.target.value.replace(/\D/g, "").slice(0, mode === "phone" ? 4 : 8))}
                inputMode="numeric"
                autoComplete="off"
                placeholder={mode === "phone" ? "••••" : ""}
                maxLength={mode === "phone" ? 4 : 8}
                disabled={busy}
              />
            )}
          </label>

          <div className="cf-field">
            <span>Ảnh lúc trao kiện (JPEG, PNG hoặc WebP)</span>
            <ImageUploader purpose="CONFIRMATION_PHOTO" onUploaded={setPhotoFileId} />
          </div>

          <label className="cf-field">
            <span>Ghi chú (không bắt buộc)</span>
            <textarea value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} rows={2} disabled={busy}
              placeholder="Ví dụ: người nhận ủy quyền cho người nhà, đã kiểm tra CCCD" />
          </label>

          {!busy && missing.length > 0 && (
            <p className="muted" role="status">Để xác nhận, bạn cần {missing.join(" và ")}.</p>
          )}
          <div className="customer-actions">
            <button type="submit" className="customer-primary" disabled={!canSubmit}>
              {busy ? "Đang xác nhận…" : "Xác nhận đã giao"}
            </button>
          </div>
        </form>
      )}
    </section>
  );
}

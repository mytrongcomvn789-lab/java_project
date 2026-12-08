import { useEffect, useRef, useState } from "react";
import { ApiRequestError } from "../../lib/apiClient";
import type { OrderDetail } from "../../lib/orderService";
import { receiptService, type ReceiptContext } from "../../lib/receiptService";

const when = (v: string) =>
  new Date(v).toLocaleString("vi-VN", { hour: "2-digit", minute: "2-digit", day: "2-digit", month: "2-digit" });

/**
 * Nhân viên trạm gửi nhận kiện thực tế (SCHEDULED → PREPARING), ngay trong cửa sổ đơn.
 * Đối chiếu mã kiện / khung giao, tích "đã kiểm tra", bấm hai lần để chắc chắn (không nhận nhầm).
 */
export default function ReceiptPanel({ order, onReceived, onReload }: {
  order: OrderDetail;
  onReceived: (message: string) => void;
  onReload: () => void;
}) {
  const [ctx, setCtx] = useState<ReceiptContext | null>(null);
  const [error, setError] = useState("");
  const [note, setNote] = useState("");
  const [checked, setChecked] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [mustReload, setMustReload] = useState(false);
  const inFlight = useRef(false);

  useEffect(() => {
    let active = true;
    receiptService.context(order.id).then((v) => active && setCtx(v)).catch((e) => {
      if (active) setError(e instanceof ApiRequestError && [403, 404].includes(e.status ?? 0)
        ? "Bạn không được phân công tại trạm gửi của đơn này."
        : "Không tải được thông tin tiếp nhận.");
    });
    return () => { active = false; };
  }, [order.id, order.version]);

  async function receive() {
    if (!ctx || !checked || inFlight.current || mustReload) return;
    if (!confirming) return setConfirming(true);
    inFlight.current = true;
    setBusy(true);
    setError("");
    try {
      await receiptService.receive(ctx, note.trim());
      onReceived("Đã nhận kiện tại trạm gửi. Đơn chuyển sang Đang chuẩn bị.");
    } catch (e) {
      const status = e instanceof ApiRequestError ? e.status : undefined;
      if (!status || status >= 500 || [403, 404, 409, 412, 428].includes(status)) {
        setMustReload(true);
        setError("Chưa xác nhận được hoặc đơn đã thay đổi. Hãy tải lại để kiểm tra trước khi thử tiếp.");
      } else {
        setError(e instanceof Error ? e.message : "Không thể xác nhận nhận kiện.");
      }
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <section className="card customer-panel" aria-label="Tiếp nhận kiện">
      <h3>Tiếp nhận kiện tại trạm gửi</h3>
      {error && <p role="alert" className="ch-field-error">{error}</p>}
      {mustReload ? (
        <button type="button" onClick={onReload}>Tải lại đơn</button>
      ) : !ctx ? (
        !error && <p className="muted">Đang tải thông tin kiện…</p>
      ) : !ctx.attempt || !ctx.packageId ? (
        <p>Đơn thiếu kiện hoặc chưa có lần giao đang hiệu lực. Liên hệ điều phối viên để kiểm tra lịch.</p>
      ) : (
        <form onSubmit={(e) => { e.preventDefault(); void receive(); }}>
          <dl className="rc-facts">
            <div><dt>Người gửi</dt><dd>{ctx.senderName || "—"}</dd></div>
            <div><dt>Mã kiện</dt><dd className="mono">{ctx.packageId.slice(0, 8).toUpperCase()}</dd></div>
            <div><dt>Khung giao</dt><dd>{when(ctx.attempt.slotStart)} – {when(ctx.attempt.slotEnd).slice(0, 5)}</dd></div>
            <div><dt>Lần giao</dt><dd>{ctx.attempt.attemptNo}</dd></div>
          </dl>
          <label className="rc-note">
            <span>Ghi chú tiếp nhận (không bắt buộc)</span>
            <textarea value={note} maxLength={500} rows={2} disabled={busy}
              placeholder="Ví dụ: hộp hơi móp góc, đã chụp ảnh"
              onChange={(e) => { setNote(e.target.value); setConfirming(false); }} />
          </label>
          <label className="rc-check">
            <input type="checkbox" checked={checked} disabled={busy}
              onChange={(e) => { setChecked(e.target.checked); setConfirming(false); }} />
            Đã kiểm tra đúng mã đơn, mô tả và khối lượng; nhận kiện thực tế tại trạm.
          </label>
          {confirming && <p className="rc-confirm" role="status">Bấm lần nữa để xác nhận. Đơn sẽ chuyển sang Đang chuẩn bị.</p>}
          <div className="customer-actions">
            <button type="submit" className="customer-primary" disabled={!checked || busy}>
              {busy ? "Đang lưu…" : confirming ? "Xác nhận nhận kiện" : "Nhận kiện"}
            </button>
            {confirming && <button type="button" disabled={busy} onClick={() => setConfirming(false)}>Quay lại</button>}
          </div>
        </form>
      )}
    </section>
  );
}

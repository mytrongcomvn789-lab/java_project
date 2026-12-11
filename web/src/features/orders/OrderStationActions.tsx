import { useEffect, useRef, useState } from 'react';
import { ApiRequestError } from '../../lib/apiClient';
import { orderService, type OrderDetail, type StationSuggestions } from '../../lib/orderService';

interface Props {
  order: OrderDetail;
  stationName: (id: string | null) => string;
  onChanged: (order: OrderDetail, message: string) => void;
  onReload: () => void;
}

/**
 * Điều phối viên đổi trạm cho đơn đã duyệt, đã lên lịch hoặc giao thất bại.
 * Danh sách trạm chỉ gồm trạm đang hoạt động và không nằm trong vùng cấm bay.
 */
export default function OrderStationActions({ order, stationName, onChanged, onReload }: Props) {
  const [open, setOpen] = useState(false);
  const [suggest, setSuggest] = useState<StationSuggestions | null>(null);
  const [pickup, setPickup] = useState('');
  const [dropoff, setDropoff] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [mustReload, setMustReload] = useState(false);
  const inFlight = useRef(false);
  // Kiện đã được nhận thì đang nằm ở trạm gửi: chỉ đổi được trạm nhận.
  const received = order.history.some((h) => h.action === 'RECEIVE');

  useEffect(() => {
    if (!open) return;
    let active = true;
    orderService.suggestions(order.id)
      .then((r) => {
        if (!active) return;
        setSuggest(r);
        // Trạm hiện tại không còn trong danh sách (bị cấm/ngừng) thì để trống cho người dùng chọn.
        const keep = (id: string | null, list: StationSuggestions['forPickup']) =>
          list.some((c) => c.stationId === id) ? (id ?? '') : '';
        setPickup(received ? (order.pickupStationId ?? '') : keep(order.pickupStationId, r.forPickup));
        setDropoff(keep(order.dropoffStationId, r.forDropoff));
      })
      .catch((e: unknown) => {
        if (active) setError(e instanceof Error ? e.message : 'Không tải được danh sách trạm.');
      });
    return () => { active = false; };
  }, [open, order.id, order.version, order.pickupStationId, order.dropoffStationId, received]);

  const unusable = (id: string | null, list?: StationSuggestions['forPickup']) =>
    !!list && !list.some((c) => c.stationId === id);
  const pickupUnusable = unusable(order.pickupStationId, suggest?.forPickup);
  const dropoffUnusable = unusable(order.dropoffStationId, suggest?.forDropoff);

  const hint = !pickup || !dropoff
    ? 'Chọn đủ trạm gửi và trạm nhận.'
    : pickup === dropoff ? 'Trạm gửi và trạm nhận phải khác nhau.'
      : pickup === order.pickupStationId && dropoff === order.dropoffStationId ? 'Bạn chưa đổi trạm nào.' : '';

  async function confirm() {
    if (hint || inFlight.current || mustReload) return;
    if (!order.etag) {
      setError('Chưa lấy được phiên bản đơn. Hãy tải lại trước khi đổi trạm.');
      setMustReload(true);
      return;
    }
    inFlight.current = true;
    setBusy(true);
    setError('');
    try {
      const updated = await orderService.changeStations(order.id, order.etag, pickup, dropoff);
      setOpen(false);
      onChanged(updated, 'Đã đổi trạm cho đơn. Khách hàng được thông báo.');
    } catch (e) {
      const status = e instanceof ApiRequestError ? e.status : undefined;
      const code = e instanceof ApiRequestError ? e.code : undefined;
      if (code === 'SLOT_FULL') {
        setError('Trạm mới đã đủ chỗ trong khung giờ của đơn. Hãy chọn trạm khác.');
      } else if (status === 409 || status === 412 || status === 428) {
        setError('Đơn đã thay đổi hoặc không còn cho đổi trạm. Hãy tải lại.');
        setMustReload(true);
      } else if (!status || status >= 500) {
        setError('Chưa xác nhận được kết quả. Hãy tải lại đơn trước khi thử tiếp.');
        setMustReload(true);
      } else {
        setError(e instanceof Error ? e.message : 'Không đổi được trạm.');
      }
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <section className="card customer-panel" aria-label="Đổi trạm">
      <h3>Đổi trạm</h3>
      {error && <p role="alert">{error}</p>}
      {mustReload ? (
        <button type="button" onClick={onReload}>Tải lại đơn</button>
      ) : !open ? (
        <>
          <p className="muted">Dùng khi trạm của đơn bị cấm bay hoặc ngừng hoạt động. Phí đã chốt giữ nguyên.</p>
          <div className="customer-actions">
            <button type="button" onClick={() => setOpen(true)}>Đổi trạm cho đơn</button>
          </div>
        </>
      ) : (
        <form onSubmit={(e) => { e.preventDefault(); void confirm(); }}>
          <fieldset disabled={busy} style={{ border: 0, padding: 0, margin: 0 }}>
            {!received && pickupUnusable && (
              <p role="status">Trạm gửi hiện tại ({stationName(order.pickupStationId)}) không dùng được. Hãy chọn trạm khác.</p>
            )}
            {dropoffUnusable && (
              <p role="status">Trạm nhận hiện tại ({stationName(order.dropoffStationId)}) không dùng được. Hãy chọn trạm khác.</p>
            )}
            {received && pickupUnusable && (
              <p role="alert">
                Kiện đang nằm ở {stationName(order.pickupStationId)} nhưng trạm này không bay được, nên đổi trạm nhận
                cũng không giải quyết được. Hãy báo giao thất bại rồi hoàn hàng.
              </p>
            )}
            <div className="customer-form-grid">
              {received ? (
                <p className="customer-field">
                  <span>Trạm gửi (kiện đã nhận, không đổi được)</span>
                  <strong>{stationName(order.pickupStationId)}</strong>
                </p>
              ) : (
                <label className="customer-field">
                  <span>Trạm gửi mới</span>
                  <select value={pickup} disabled={!suggest} onChange={(e) => setPickup(e.target.value)}>
                    <option value="">— Chọn trạm —</option>
                    {suggest?.forPickup.map((c) => <option key={c.stationId} value={c.stationId}>{c.name}</option>)}
                  </select>
                </label>
              )}
              <label className="customer-field">
                <span>Trạm nhận mới</span>
                <select value={dropoff} disabled={!suggest} onChange={(e) => setDropoff(e.target.value)}>
                  <option value="">— Chọn trạm —</option>
                  {suggest?.forDropoff.map((c) => <option key={c.stationId} value={c.stationId}>{c.name}</option>)}
                </select>
              </label>
            </div>
            {suggest && hint && <p className="muted" role="status">{hint}</p>}
            {order.status === 'SCHEDULED' && <p className="muted">Khung giờ đã đặt được giữ nguyên.</p>}
            <div className="customer-actions">
              <button type="submit" className="customer-primary" disabled={!suggest || !!hint}>
                {busy ? 'Đang xử lý…' : 'Xác nhận đổi trạm'}
              </button>
              <button type="button" onClick={() => { setOpen(false); setError(''); }}>Quay lại</button>
            </div>
          </fieldset>
        </form>
      )}
    </section>
  );
}

import { useEffect, useRef, useState } from 'react';
import DispatchAdvicePanel from './DispatchAdvicePanel';
import { ApiRequestError } from '../../lib/apiClient';
import { orderService, type OrderDetail, type StationCandidate, type StationSuggestions } from '../../lib/orderService';
import type { PriceQuote } from '../../lib/orderService';

const money = (value: number) => `${value.toLocaleString('vi-VN')} ₫`;

const optionLabel = (c: StationCandidate) =>
  `${c.name}${c.distanceKm != null ? ` · cách ${c.distanceKm.toFixed(1)} km` : ' · chưa có tọa độ'}`;

interface Props {
  order: OrderDetail;
  onReviewed: (order: OrderDetail, message: string) => void;
  onReload: () => void;
  /** Cặp trạm đang chọn đổi: trang cha vẽ đường bay dự kiến lên bản đồ. */
  onStationsChange?: (stations: StationPair) => void;
}

export interface StationPair {
  pickup: string;
  dropoff: string;
}

export default function OrderReviewActions({ order, onReviewed, onReload, onStationsChange }: Props) {
  const [choice, setChoice] = useState<'approve' | 'reject' | null>(null);
  const [reason, setReason] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [mustReload, setMustReload] = useState(false);
  const inFlight = useRef(false);
  const [suggest, setSuggest] = useState<StationSuggestions | null>(null);
  const [suggestError, setSuggestError] = useState('');
  const [pickupStation, setPickupStation] = useState('');
  const [dropoffStation, setDropoffStation] = useState('');
  const [defaultPair, setDefaultPair] = useState<StationPair | null>(null);
  const [pricePreview, setPricePreview] = useState<PriceQuote | null>(null);
  const [priceLoading, setPriceLoading] = useState(false);
  const [priceError, setPriceError] = useState('');

  // Nạp trạm gợi ý; mặc định chọn sẵn trạm hệ thống đã gợi ý lúc tạo đơn.
  useEffect(() => {
    let active = true;
    orderService
      .suggestions(order.id)
      .then((r) => {
        if (!active) return;
        setSuggest(r);
        const pickup = order.proposedPickupStationId ?? r.currentPickupStationId ?? r.suggestedPickupStationId ?? r.forPickup[0]?.stationId ?? '';
        const dropoff = order.proposedDropoffStationId ?? r.currentDropoffStationId ?? r.suggestedDropoffStationId
          ?? r.forDropoff.find((candidate) => candidate.stationId !== pickup)?.stationId ?? '';
        const dropoffChoice = dropoff === pickup
          ? r.forDropoff.find((candidate) => candidate.stationId !== pickup)?.stationId ?? ''
          : dropoff;
        setPickupStation(pickup);
        setDropoffStation(dropoffChoice);
        // Cặp đã gửi giá cho khách thì giữ nguyên, không tự đổi.
        setDefaultPair(order.proposedPickupStationId ? null : { pickup, dropoff: dropoffChoice });
      })
      .catch((e: unknown) => {
        if (active) setSuggestError(e instanceof Error ? e.message : 'Không tải được trạm gợi ý.');
      });
    return () => {
      active = false;
    };
  }, [order.id, order.version]);

  useEffect(() => {
    onStationsChange?.({ pickup: pickupStation, dropoff: dropoffStation });
  }, [pickupStation, dropoffStation, onStationsChange]);

  // Mỗi lần đổi trạm: bỏ giá, lỗi và trạng thái chờ của cặp trạm trước rồi tính lại.
  useEffect(() => {
    setPricePreview(null);
    setPriceError('');
    setPriceLoading(false);
    if (!pickupStation || !dropoffStation || pickupStation === dropoffStation || !order.price) return;
    let active = true;
    setPriceLoading(true);
    orderService.pricePreview(order.id, pickupStation, dropoffStation)
      .then((price) => { if (active) setPricePreview(price); })
      .catch((e: unknown) => { if (active) setPriceError(e instanceof Error ? e.message : 'Không tính được giá theo trạm đã chọn.'); })
      .finally(() => { if (active) setPriceLoading(false); });
    return () => { active = false; };
  }, [order.id, order.price, pickupStation, dropoffStation]);

  const sameProposedStations = order.proposedPickupStationId === pickupStation
    && order.proposedDropoffStationId === dropoffStation;
  // Giá tăng chỉ được duyệt khi khách đã đồng ý đúng cặp trạm này và giá không vượt mức đã đồng ý.
  const acceptedForChosenStations = order.proposedPriceAccepted && sameProposedStations
    && !!pricePreview && !!order.proposedPrice
    && pricePreview.totalFee <= order.proposedPrice.totalFee;
  const priceIncrease = order.price && pricePreview ? pricePreview.totalFee - order.price.totalFee : 0;
  // Đã gửi đúng giá này cho đúng cặp trạm này, khách chưa trả lời: không gửi lại.
  const proposalPending = !order.proposedPriceAccepted && sameProposedStations
    && !!pricePreview && order.proposedPrice?.totalFee === pricePreview.totalFee;
  const needsCustomerConsent = choice === 'approve' && priceIncrease > 0
    && !acceptedForChosenStations && !proposalPending;

  // Lý do chưa bấm được nút duyệt, hiện ngay dưới ô chọn trạm.
  const stationHint = !pickupStation || !dropoffStation
    ? 'Chọn đủ trạm gửi và trạm nhận.'
    : pickupStation === dropoffStation ? 'Trạm gửi và trạm nhận phải khác nhau.' : '';
  const approveBlocked = !!stationHint || proposalPending
    || (!!order.price && (priceLoading || !pricePreview));

  async function confirm() {
    if (!choice || inFlight.current || mustReload) return;
    if (choice === 'reject' && (!reason.trim() || reason.length > 500)) {
      setError('Vui lòng nhập lý do từ chối từ 1 đến 500 ký tự.');
      return;
    }
    if (choice === 'approve' && (!pickupStation || !dropoffStation)) {
      setError('Vui lòng chọn cả trạm gửi và trạm nhận.');
      return;
    }
    if (choice === 'approve' && pickupStation === dropoffStation) {
      setError('Trạm gửi và trạm nhận phải khác nhau.');
      return;
    }
    if (choice === 'approve' && approveBlocked) return;
    if (!order.etag) {
      setError('Chưa lấy được phiên bản đơn. Hãy tải lại trước khi xử lý.');
      setMustReload(true);
      return;
    }
    inFlight.current = true;
    setBusy(true);
    setError('');
    try {
      if (needsCustomerConsent) {
        const proposed = await orderService.proposePrice(order.id, order.etag, pickupStation, dropoffStation);
        onReviewed(proposed, 'Đã gửi giá mới cho khách xác nhận; đơn vẫn chờ duyệt.');
        return;
      }
      const updated = await orderService.review(
        order.id, choice, order.etag, reason.trim(),
        choice === 'approve' ? { pickupStationId: pickupStation, dropoffStationId: dropoffStation } : undefined,
      );
      onReviewed(updated, choice === 'approve' ? 'Đã duyệt đơn thành công.' : 'Đã từ chối đơn và lưu lý do.');
    } catch (e) {
      const status = e instanceof ApiRequestError ? e.status : undefined;
      if (status === 409 || status === 412) {
        setError('Đơn đã thay đổi hoặc đã được xử lý. Hãy tải lại để xem kết quả mới nhất.');
        setMustReload(true);
      } else if (status === 403 || status === 404) {
        setError('Bạn không còn quyền xử lý đơn này. Hãy tải lại.');
        setMustReload(true);
      } else if (!status || status >= 500) {
        setError('Chưa xác nhận được kết quả. Hãy tải lại đơn trước khi thử tiếp để tránh xử lý lặp.');
        setMustReload(true);
      } else {
        setError(e instanceof Error ? e.message : 'Không thể xử lý đơn.');
      }
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  return (
    <section className="card customer-panel" aria-label="Xử lý yêu cầu giao hàng">
      <h3>Duyệt yêu cầu giao hàng</h3>
      <p>Kiểm tra nơi lấy hàng, người nhận và gói hàng, rồi xác nhận trạm gửi/trạm nhận trước khi duyệt.</p>
      {error && <p role="alert">{error}</p>}
      {mustReload ? (
        <button type="button" onClick={onReload}>Tải lại đơn</button>
      ) : !choice ? (
        <div className="customer-actions">
          <button type="button" className="customer-primary" onClick={() => setChoice('approve')}>Duyệt đơn</button>
          <button type="button" onClick={() => setChoice('reject')}>Từ chối đơn</button>
        </div>
      ) : (
        <form onSubmit={(e) => { e.preventDefault(); void confirm(); }}>
          <fieldset disabled={busy} style={{ border: 0, padding: 0, margin: 0 }}>
            <legend>{choice === 'approve' ? 'Xác nhận duyệt yêu cầu này?' : 'Lý do từ chối'}</legend>
            {choice === 'approve' && (
              <DispatchAdvicePanel key={order.id} orderId={order.id} defaultPair={defaultPair} pickupStation={pickupStation} dropoffStation={dropoffStation}
                disabled={!suggest}
                onPick={(pickup, dropoff) => { setPickupStation(pickup); setDropoffStation(dropoff); }} />
            )}
            {choice === 'approve' && (
              <div className="customer-form-grid">
                {suggestError && <p role="alert">{suggestError}</p>}
                {([
                  ['review-pickup', 'Trạm gửi (gần nơi lấy hàng)', pickupStation, setPickupStation, suggest?.forPickup],
                  ['review-dropoff', 'Trạm nhận (gần nơi giao hàng)', dropoffStation, setDropoffStation, suggest?.forDropoff],
                ] as const).map(([id, label, value, set, list]) => (
                  <label key={id} className="customer-field" htmlFor={id}>
                    <span>{label}</span>
                    <select id={id} value={value} disabled={!list} onChange={(e) => set(e.target.value)}>
                      <option value="">— Chọn trạm —</option>
                      {list?.map((c) => (
                        <option key={c.stationId} value={c.stationId}>{optionLabel(c)}</option>
                      ))}
                    </select>
                  </label>
                ))}
              </div>
            )}
            {choice === 'approve' && stationHint && <p className="muted" role="status">{stationHint}</p>}
            {choice === 'approve' && order.price && !stationHint && (
              <dl className="review-price" aria-live="polite">
                <div><dt>Phí đã báo</dt><dd>{money(order.price.totalFee)}</dd></div>
                <div>
                  <dt>Giá theo trạm đã chọn</dt>
                  <dd>{priceLoading ? 'Đang tính…' : pricePreview ? money(pricePreview.totalFee) : '—'}</dd>
                </div>
                {pricePreview && priceIncrease !== 0 && (
                  <div>
                    <dt>Chênh lệch</dt>
                    <dd><strong>{priceIncrease > 0 ? '+' : '−'}{money(Math.abs(priceIncrease))}</strong></dd>
                  </div>
                )}
              </dl>
            )}
            {choice === 'approve' && priceError && <p role="alert">{priceError}</p>}
            {choice === 'approve' && proposalPending && order.proposedPrice && (
              <p role="status">
                Đã gửi giá {money(order.proposedPrice.totalFee)} cho cặp trạm này, đang chờ khách đồng ý.
                Bạn có thể chọn cặp trạm khác hoặc từ chối đơn.
              </p>
            )}
            {choice === 'approve' && acceptedForChosenStations && priceIncrease > 0 && (
              <p role="status">Khách đã đồng ý giá mới cho cặp trạm này. Có thể duyệt.</p>
            )}
            {choice === 'approve' && needsCustomerConsent && (
              <p role="status">Giá tăng so với phí đã báo: cần gửi cho khách đồng ý trước khi duyệt.</p>
            )}
            {choice === 'reject' && (
              <label className="customer-field">
                <span>Lý do từ chối (bắt buộc, tối đa 500 ký tự)</span>
                <textarea value={reason} maxLength={500} rows={3} required
                  style={{ width: '100%', boxSizing: 'border-box', font: 'inherit', padding: 10 }}
                  onChange={(e) => setReason(e.target.value)} />
              </label>
            )}
            <div className="customer-actions">
              <button type="submit" className="customer-primary" disabled={choice === 'approve' && approveBlocked}>
                {busy ? 'Đang xử lý…' : needsCustomerConsent
                  ? 'Gửi giá mới cho khách' : choice === 'approve' ? 'Xác nhận duyệt' : 'Xác nhận từ chối'}
              </button>
              <button type="button" onClick={() => { setChoice(null); setError(''); }}>Quay lại</button>
            </div>
          </fieldset>
        </form>
      )}
    </section>
  );
}

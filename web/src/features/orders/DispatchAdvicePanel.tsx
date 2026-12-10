import { useEffect, useRef, useState } from 'react';
import AiSourceBadge from '../../components/ui/AiSourceBadge';
import { aiService, type DispatchAdviceResult } from '../../lib/aiService';
import { formatMinutes } from '../../lib/formatDuration';
import { orderService, type DispatchOption, type DispatchOptions } from '../../lib/orderService';
import { useAiTask } from '../../lib/useAiTask';

const SHOWN_FIRST = 4;
const km = (value: number) => `${value.toLocaleString('vi-VN', { maximumFractionDigits: 1 })} km`;
const money = (value: number) => `${value.toLocaleString('vi-VN')} ₫`;

/** Giờ:phút; khác ngày hôm nay thì kèm ngày/tháng. */
function when(iso: string) {
  const d = new Date(iso);
  const time = d.toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' });
  return d.toDateString() === new Date().toDateString()
    ? time
    : `${time} ngày ${d.toLocaleDateString('vi-VN', { day: '2-digit', month: '2-digit' })}`;
}

interface Props {
  orderId: string;
  pickupStation: string;
  dropoffStation: string;
  /** Cặp trạm chọn sẵn lúc mở đơn; không nằm trong các phương án thì đổi sang A. null: giữ nguyên. */
  defaultPair: { pickup: string; dropoff: string } | null;
  disabled: boolean;
  onPick: (pickupStationId: string, dropoffStationId: string) => void;
}

/** Các cặp trạm hệ thống đã tính và xếp hạng; bấm một phương án để điền hai ô trạm. */
export default function DispatchAdvicePanel({ orderId, pickupStation, dropoffStation, defaultPair, disabled, onPick }: Props) {
  const [data, setData] = useState<DispatchOptions | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [showAll, setShowAll] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError('');
    orderService.dispatchOptions(orderId)
      .then((r) => { if (active) setData(r); })
      .catch((e: unknown) => {
        if (!active) return;
        setData(null);
        setError(e instanceof Error ? e.message : 'Không tính được phương án.');
      })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [orderId, reloadKey]);

  const { state: ai, start: askAi, canRetry } = useAiTask<DispatchAdviceResult>(
    (signal) => aiService.dispatchAdvice(orderId, signal), `${orderId}:${reloadKey}`, false,
  );
  const opinion = ai.status === 'success' ? ai.envelope.result : null;
  // Server tính lại phương án lúc hỏi AI: dùng bảng đó để chữ cái trong lời giải thích khớp với bảng.
  useEffect(() => {
    if (opinion) setData(opinion.dispatch);
  }, [opinion]);
  const differs = !!opinion && opinion.preferred !== opinion.recommended;

  // Chỉ đổi một lần cho mỗi lượt chọn sẵn; sau đó điều phối viên vẫn tự chọn lại cặp cũ được.
  const checkedPair = useRef<Props['defaultPair']>(null);
  const [replaced, setReplaced] = useState(false);
  useEffect(() => {
    const best = data?.options[0];
    if (!best || !defaultPair || checkedPair.current === defaultPair) return;
    checkedPair.current = defaultPair;
    const untouched = pickupStation === defaultPair.pickup && dropoffStation === defaultPair.dropoff;
    const usable = data.options.some((o) =>
      o.pickupStationId === defaultPair.pickup && o.dropoffStationId === defaultPair.dropoff);
    if (!untouched || usable) return;
    setReplaced(true);
    onPick(best.pickupStationId, best.dropoffStationId);
  }, [data, defaultPair, pickupStation, dropoffStation, onPick]);

  const isChosen = (o: DispatchOption) =>
    o.pickupStationId === pickupStation && o.dropoffStationId === dropoffStation;
  // Phương án đang chọn luôn hiện, kể cả khi nó nằm trong phần thu gọn.
  const shown = data?.options.filter((o, i) => showAll || i < SHOWN_FIRST || isChosen(o)) ?? [];
  const hidden = (data?.options.length ?? 0) - shown.length;

  return (
    <section className="advice" aria-label="Phương án điều phối" aria-busy={loading}>
      <div className="advice-head">
        <div>
          <h4>Phương án điều phối</h4>
          <p className="muted">Ưu tiên giao sớm, rồi giá thấp, đường bộ ngắn, trạm ít tải. Bấm để chọn cặp trạm.</p>
        </div>
        <button type="button" className="advice-btn advice-link" disabled={loading} onClick={() => setReloadKey((k) => k + 1)}>
          {loading ? 'Đang tính…' : 'Tính lại'}
        </button>
      </div>

      {error && <p role="alert">{error} Bạn vẫn có thể tự chọn trạm bên dưới.</p>}
      {data && data.options.length === 0 && (
        <p role="status">Không có cặp trạm hợp lý cho đơn này. Bạn có thể tự chọn trạm bên dưới hoặc từ chối đơn.</p>
      )}

      {replaced && data?.options[0] && isChosen(data.options[0]) && (
        <p role="status">Cặp trạm chọn sẵn không còn phù hợp nên đã chuyển sang phương án A. Hãy kiểm tra lại trước khi duyệt.</p>
      )}

      {shown.length > 0 && (
        <ul className="advice-list">
          {shown.map((o) => (
            <li key={o.label}>
              <button type="button" className="advice-btn advice-option" aria-pressed={isChosen(o)} disabled={disabled}
                onClick={() => onPick(o.pickupStationId, o.dropoffStationId)}>
                <span className="advice-letter" aria-hidden="true">{o.label}</span>
                <span className="advice-body">
                  <span className="advice-title">
                    <span className="sr-only">Phương án {o.label}: </span>
                    {o.pickupStationName} → {o.dropoffStationName}
                  </span>
                  <span className="advice-facts">
                    <span>Giao dự kiến <strong>{when(o.estimatedDeliveryAt)}</strong></span>
                    <span>Bay {km(o.flightKm)}, {formatMinutes(o.flightMinutes)}</span>
                    {o.price != null && (
                      <span>
                        {money(o.price)}
                        {o.priceChange ? ` (${o.priceChange > 0 ? '+' : '−'}${money(Math.abs(o.priceChange))})` : ''}
                      </span>
                    )}
                    <span>Trạm đã đặt {o.loadPercent}%</span>
                    {o.pickupDistanceKm != null && <span>Nơi lấy cách trạm {km(o.pickupDistanceKm)}</span>}
                    {o.dropoffDistanceKm != null && <span>Người nhận cách trạm {km(o.dropoffDistanceKm)}</span>}
                  </span>
                  <span className="advice-tags">
                    {o.label === 'A' && <span className="badge ok">Hệ thống đề xuất</span>}
                    {o.current && <span className="badge st-approved">Trạm hiện tại</span>}
                    {o.needsCustomerConsent && <span className="badge st-pending">Cần khách đồng ý giá</span>}
                    {o.detour && <span className="badge st-preparing">Bay vòng vùng cấm</span>}
                  </span>
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}

      {data && (hidden > 0 || showAll) && data.options.length > SHOWN_FIRST && (
        <button type="button" className="advice-btn advice-link" aria-expanded={showAll} onClick={() => setShowAll(!showAll)}>
          {showAll ? 'Thu gọn' : `Xem thêm ${hidden} phương án`}
        </button>
      )}
      {data && data.rejected.length > 0 && (
        <details className="advice-rejected" open={data.options.length === 0}>
          <summary>{data.rejected.length} cặp trạm không dùng được</summary>
          <ul>
            {data.rejected.map((r) => (
              <li key={`${r.pickupStationName}|${r.dropoffStationName}`}>
                {r.pickupStationName} → {r.dropoffStationName}: {r.reason}
              </li>
            ))}
          </ul>
        </details>
      )}
      {data && data.options.length > 0 && (
        <div className="advice-ai" aria-live="polite">
          {ai.status !== 'loading' && !opinion && (ai.status === 'idle' || canRetry) && (
            <button type="button" disabled={loading} onClick={askAi}>
              {ai.status === 'error' ? 'Hỏi lại AI' : 'Hỏi ý kiến AI'}
            </button>
          )}
          {ai.status === 'loading' && <p className="muted" role="status">AI đang xem các phương án…</p>}
          {ai.status === 'error' && <p role="alert">{ai.error.message}</p>}
          {ai.status === 'success' && opinion && (
            <div className={differs ? 'advice-opinion differs' : 'advice-opinion'}>
              <strong>
                {opinion.mode !== 'AI_VERIFIED'
                  ? `Vì sao hệ thống đề xuất phương án ${opinion.recommended}`
                  : differs
                    ? `Ý kiến khác của AI: cân nhắc phương án ${opinion.preferred}`
                    : `AI đồng ý với phương án ${opinion.recommended}`}
              </strong>
              <ul>{opinion.reasons.map((r) => <li key={r}>{r}</li>)}</ul>
              {opinion.tradeoffs.length > 0 && (
                <>
                  <span className="muted">Điểm cần cân nhắc:</span>
                  <ul>{opinion.tradeoffs.map((t) => <li key={t}>{t}</li>)}</ul>
                </>
              )}
              {differs && (
                <p className="muted">Hệ thống vẫn đề xuất phương án {opinion.recommended}. Bạn là người quyết định.</p>
              )}
              <AiSourceBadge envelope={ai.envelope} />
            </div>
          )}
        </div>
      )}
      {data && data.options.length > 0 && (
        <p className="muted advice-note">
          Giờ giao là ước tính: gồm đường bộ theo đường thẳng ở {data.groundSpeedKmh} km/h và khung giờ trống sớm nhất.
        </p>
      )}
    </section>
  );
}

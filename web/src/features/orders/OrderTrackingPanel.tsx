import { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react';
import { ApiRequestError } from '../../lib/apiClient';
import type { MapStation } from '../../components/map/DroneRouteMap';
import { dispatchService, type DispatchView } from '../../lib/dispatchService';
import {
  mergeTimeline,
  trackingService,
  type Tracking,
} from '../../lib/trackingService';

const POLL_MS = 10000; // Tạm dùng REST định kỳ; thay bằng kênh realtime 4.3 khi nhánh đó được merge.
const when = (v: string) => new Date(v).toLocaleString('vi-VN');
// Thư viện bản đồ khá nặng: chỉ tải khi mở phần theo dõi.
const DroneRouteMap = lazy(() => import('../../components/map/DroneRouteMap'));

interface Props {
  orderId: string;
  /** Gọi khi phiên bản đơn đổi, để trang cha tải lại dữ liệu đơn. */
  onVersionChange?: (version: number) => void;
  /** Đơn chờ duyệt: cặp trạm điều phối viên đang chọn, để vẽ trước đường bay. */
  preview?: { pickup: MapStation; dropoff: MapStation } | null;
}

export default function OrderTrackingPanel({
  orderId,
  onVersionChange,
  preview,
}: Props) {
  const [t, setT] = useState<Tracking | null>(null);
  // Giờ cất cánh / đến dự kiến của chuyến (để drone trên bản đồ di chuyển theo thời gian); không có thì bỏ qua.
  const [flight, setFlight] = useState<DispatchView | null>(null);
  const [offline, setOffline] = useState(false);
  const [error, setError] = useState('');
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const lastVersion = useRef<number | null>(null);
  // Giữ callback của trang cha trong ref: nếu để trong deps của `load`, mỗi lần trang cha render lại
  // (callback mới) thì `load` đổi, effect chạy lại và gọi API ngay, gây vòng lặp tải lại liên tục.
  const onVersionChangeRef = useRef(onVersionChange);
  onVersionChangeRef.current = onVersionChange;
  const inFlight = useRef(false);

  const load = useCallback(async () => {
    try {
      const next = await trackingService.get(orderId);
      setT((prev) => {
        // Timeline hợp nhất theo orderVersion; nếu có khoảng trống thì dùng nguyên bản REST (đầy đủ).
        if (!prev) return next;
        const { merged, hasGap } = mergeTimeline(prev.timeline, next.timeline);
        return { ...next, timeline: hasGap ? next.timeline : merged };
      });
      setOffline(false);
      setError('');
      if (lastVersion.current !== null && lastVersion.current !== next.version)
        onVersionChangeRef.current?.(next.version);
      lastVersion.current = next.version;
      dispatchService.forOrder(orderId).then(setFlight).catch(() => setFlight(null));
    } catch (e) {
      const status = e instanceof ApiRequestError ? e.status : undefined;
      if (status === 404)
        setError(
          'Không tìm thấy đơn hoặc bạn không có quyền theo dõi đơn này.',
        );
      else setOffline(true); // mất kết nối/5xx: giữ dữ liệu cũ, báo rõ trạng thái
    }
  }, [orderId]);

  useEffect(() => {
    void load();
    const timer = window.setInterval(() => void load(), POLL_MS);
    const onOnline = () => void load(); // reconnect: lấy lại lịch sử REST, không mất bước
    window.addEventListener('online', onOnline);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener('online', onOnline);
    };
  }, [load]);

  async function act(action: 'dispatch' | 'arrive') {
    if (!t?.etag || inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setError('');
    try {
      await trackingService.advance(orderId, action, t.etag, note);
      setNote('');
      await load();
    } catch (e) {
      const status = e instanceof ApiRequestError ? e.status : undefined;
      setError(
        status === 409 ||
          status === 412 ||
          status === 428 ||
          status === 404 ||
          status === 403
          ? 'Đơn đã thay đổi hoặc bạn không còn quyền thao tác. Đã tải lại để kiểm tra.'
          : 'Chưa xác nhận được kết quả. Hãy kiểm tra lại đơn trước khi thử tiếp.',
      );
      await load();
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  if (error && !t)
    return (
      <section className="card customer-panel" role="alert">
        {error}
      </section>
    );
  if (!t) return <p role="status">Đang tải tiến độ giao hàng…</p>;
  const canDispatch = t.allowedActions.includes('DISPATCH'),
    canArrive = t.allowedActions.includes('ARRIVE');

  return (
    <section className="card customer-panel" aria-label="Tiến độ giao hàng">
      <h3>Tiến độ giao hàng</h3>
      {offline && (
        <p role="alert">
          ⚠ Mất kết nối tới máy chủ. Đang hiển thị dữ liệu lúc{' '}
          {when(t.generatedAt)}; sẽ tự tải lại khi có mạng.
        </p>
      )}
      {error && <p role="alert">{error}</p>}
      <p className="muted">
        Cập nhật định kỳ 10 giây qua REST (chưa phải realtime). Tải lúc{' '}
        {when(t.generatedAt)}.
      </p>
      <div className="tracking-map">
        <Suspense fallback={<p className="muted">Đang tải bản đồ…</p>}>
          <DroneRouteMap
            pickup={preview?.pickup ?? t.pickup}
            dropoff={preview?.dropoff ?? t.dropoff}
            route={preview ? undefined : t.route?.waypoints}
            status={t.status}
            departureAt={flight?.plannedDepartureAt}
            arrivalAt={flight?.plannedArrivalAt}
          />
        </Suspense>
      </div>
      <p className="muted">
        {t.position.simulated
          ? 'Vị trí drone là MÔ PHỎNG theo giờ cất cánh và giờ đến dự kiến của chuyến, không phải GPS thật.'
          : t.map.note}
      </p>
      {(canDispatch || canArrive) && (
        <div className="customer-actions">
          <label className="customer-field">
            <span>Ghi chú (tùy chọn, tối đa 500 ký tự)</span>
            <input
              value={note}
              maxLength={500}
              disabled={busy}
              onChange={(e) => setNote(e.target.value)}
            />
          </label>
          {canDispatch && (
            <button
              className="customer-primary"
              disabled={busy}
              onClick={() => void act('dispatch')}
            >
              {busy ? 'Đang xử lý…' : 'Xác nhận xuất phát'}
            </button>
          )}
          {canArrive && (
            <button
              className="customer-primary"
              disabled={busy}
              onClick={() => void act('arrive')}
            >
              {busy ? 'Đang xử lý…' : 'Xác nhận drone đã đến trạm'}
            </button>
          )}
        </div>
      )}
      <ol style={{ paddingLeft: 18 }}>
        {t.timeline.map((e) => (
          <li key={e.orderVersion}>
            <strong>{e.toStatusLabel}</strong> · {when(e.occurredAt)}
            {e.attemptNo !== null && <> · lần giao {e.attemptNo}</>}
            {e.reason && (
              <>
                <br />
                <small>{e.reason}</small>
              </>
            )}
          </li>
        ))}
      </ol>
    </section>
  );
}

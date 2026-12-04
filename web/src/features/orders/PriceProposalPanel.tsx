import { useState } from 'react';
import { orderService, type OrderDetail } from '../../lib/orderService';

const money = (value: number) => `${value.toLocaleString('vi-VN')} ₫`;

interface Props {
  order: OrderDetail;
  isCustomer: boolean;
  stationName: (id: string | null) => string;
  onAccepted: (message: string) => void;
}

/** Giá mới do điều phối đổi trạm: khách đồng ý tại đây, các vai trò khác chỉ xem trạng thái. */
export default function PriceProposalPanel({ order, isCustomer, stationName, onAccepted }: Props) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const proposed = order.proposedPrice;
  if (!proposed || !order.price || order.status !== 'PENDING') return null;
  const increase = proposed.totalFee - order.price.totalFee;
  const accepted = order.proposedPriceAccepted;

  async function accept() {
    if (busy) return;
    setBusy(true);
    setError('');
    try {
      await orderService.acceptPrice(order.id, order.etag ?? `"${order.version}"`);
      onAccepted('Đã đồng ý giá mới. Đơn đang chờ điều phối duyệt.');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không xác nhận được giá mới. Hãy tải lại đơn rồi thử lại.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card customer-panel order-action-needed" aria-label="Giá mới do thay đổi trạm">
      <h3>{isCustomer && !accepted ? 'Cần bạn đồng ý giá mới' : 'Giá mới do thay đổi trạm'}</h3>
      {order.proposedPickupStationId && order.proposedDropoffStationId && (
        <p>
          Trạm mới: <strong>{stationName(order.proposedPickupStationId)} → {stationName(order.proposedDropoffStationId)}</strong>
        </p>
      )}
      <dl className="review-price">
        <div><dt>Phí đã báo</dt><dd>{money(order.price.totalFee)}</dd></div>
        <div><dt>Giá mới</dt><dd>{money(proposed.totalFee)}</dd></div>
        <div><dt>Chênh lệch</dt><dd><strong>+{money(increase)}</strong></dd></div>
      </dl>
      {accepted ? (
        <p role="status">
          {isCustomer ? 'Bạn đã đồng ý giá mới. Đơn đang chờ điều phối duyệt.' : 'Khách đã đồng ý giá mới. Có thể duyệt theo cặp trạm này.'}
        </p>
      ) : isCustomer ? (
        <>
          <p>Điều phối viên đổi trạm nên phí tăng. Đơn chỉ được duyệt theo trạm mới sau khi bạn đồng ý.</p>
          {error && <p role="alert" className="customer-error">{error}</p>}
          <div className="customer-actions">
            <button type="button" className="customer-primary" disabled={busy} onClick={() => void accept()}>
              {busy ? 'Đang gửi…' : `Đồng ý giá ${money(proposed.totalFee)}`}
            </button>
          </div>
        </>
      ) : (
        <p role="status">Đang chờ khách đồng ý giá mới.</p>
      )}
    </section>
  );
}

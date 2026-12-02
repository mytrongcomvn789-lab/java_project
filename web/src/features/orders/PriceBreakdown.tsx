import type { PriceQuote } from '../../lib/orderService';

const money = (value: number) => `${value.toLocaleString('vi-VN')} ₫`;
const tierName = { SMALL: 'Nhỏ', MEDIUM: 'Trung', BULKY: 'Cồng kềnh' };

export default function PriceBreakdown({ quote, title = 'Phí giao dự kiến' }: { quote: PriceQuote; title?: string }) {
  return <section className="card customer-panel" aria-label={title}>
    <h3>{title}</h3>
    <p>Loại kiện: <strong>{tierName[quote.tier]}</strong> · Quãng đường ước tính: {quote.distanceKm.toFixed(2)} km</p>
    <p>Phí cơ bản {money(quote.baseFee)} + loại kiện {money(quote.categoryFee)} + khoảng cách {money(quote.distanceFee)}</p>
    <p><strong>Tổng dự kiến: {money(quote.totalFee)}</strong></p>
    <small className="muted">Khoảng cách tính theo đường chim bay qua hai trạm; đây là giá demo, chưa thu tiền.
      {quote.approximate ? ' Có trạm chưa có tọa độ nên khoảng cách chỉ tính giữa hai địa chỉ.' : ''}</small>
  </section>;
}

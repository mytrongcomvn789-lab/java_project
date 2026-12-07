import type { PriceQuote } from '../../lib/orderService';

const money = (value: number) => `${value.toLocaleString('vi-VN')} ₫`;
const tierName = { SMALL: 'Nhỏ', MEDIUM: 'Trung', BULKY: 'Cồng kềnh' };

export default function PriceBreakdown({ quote, title = 'Phí giao dự kiến' }: { quote: PriceQuote; title?: string }) {
  return <section className="card customer-panel" aria-label={title}>
    <h3>{title}</h3>
    {quote.pickupStationName && quote.dropoffStationName &&
      <p>Trạm dự kiến: <strong>{quote.pickupStationName} → {quote.dropoffStationName}</strong></p>}
    <p>Loại kiện: <strong>{tierName[quote.tier]}</strong> · Quãng đường ước tính: {quote.distanceKm.toFixed(2)} km</p>
    <p>Phí cơ bản {money(quote.baseFee)} + loại kiện {money(quote.categoryFee)} + khoảng cách {money(quote.distanceFee)}</p>
    <p><strong>Tổng dự kiến: {money(quote.totalFee)}</strong></p>
    <small className="muted">Cước dựa trên khoảng cách đường chim bay giữa trạm gửi và trạm nhận. Giá mỗi km giảm sau mốc 5 và 15 km; tổng cước vẫn tăng theo quãng đường. Đây là giá demo, chưa thu tiền.</small>
  </section>;
}

import { useEffect, useState } from "react";
import apiClient from "../../lib/apiClient";

type Policy = { revision: number; baseFee: number; mediumFee: number; bulkyFee: number; perKmFee: number };
type StationDistance = { firstStationName: string; secondStationName: string; distanceKm: number | null; distanceFee: number | null };
const fields: { key: keyof Omit<Policy, "revision">; label: string }[] = [
  { key: "baseFee", label: "Phí cơ bản (đ)" },
  { key: "mediumFee", label: "Phụ phí hàng trung (đ)" },
  { key: "bulkyFee", label: "Phụ phí hàng cồng kềnh (đ)" },
  { key: "perKmFee", label: "Đơn giá 5 km đầu (đ/km); các bậc sau bằng 75% và 50%" },
];

export default function PricePolicySettings() {
  const [policy, setPolicy] = useState<Policy | null>(null);
  const [stationDistances, setStationDistances] = useState<StationDistance[]>([]);
  const [message, setMessage] = useState("");
  const [saving, setSaving] = useState(false);
  useEffect(() => {
    apiClient.get<Policy>("/v1/pricing/policy")
      .then((r) => setPolicy(r.data))
      .catch((e: Error) => setMessage(e.message || "Không tải được bảng giá."));
    apiClient.get<StationDistance[]>("/v1/pricing/station-distances")
      .then((r) => setStationDistances(r.data))
      .catch(() => setStationDistances([]));
  }, []);
  async function save() {
    if (!policy) return;
    if (fields.some(({ key }) => !Number.isSafeInteger(policy[key]) || policy[key] < 0)
      || policy.bulkyFee < policy.mediumFee) {
      setMessage("Giá phải là số nguyên không âm; phụ phí cồng kềnh không thấp hơn hàng trung.");
      return;
    }
    setSaving(true); setMessage("");
    try {
      const { baseFee, mediumFee, bulkyFee, perKmFee } = policy;
      const { data } = await apiClient.put<Policy>("/v1/pricing/policy",
        { baseFee, mediumFee, bulkyFee, perKmFee });
      setPolicy(data);
      const pairs = await apiClient.get<StationDistance[]>("/v1/pricing/station-distances");
      setStationDistances(pairs.data);
      setMessage(`Đã lưu bảng giá phiên bản ${data.revision}. Đơn cũ giữ giá đã báo.`);
    } catch (e) { setMessage((e as Error).message); }
    finally { setSaving(false); }
  }
  return <section className="card settings-group">
    <h3>Bảng giá giao hàng demo</h3>
    <p className="muted">Quản trị viên thiết lập giá; khách xem báo giá trước khi gửi đơn. Đây là giá mô phỏng, chưa tích hợp thanh toán.</p>
    {policy ? <>
      <p>Phiên bản {policy.revision}</p>
      {fields.map(({ key, label }) => <div className="setting-row" key={key}>
        <div className="setting-text"><label htmlFor={`price-${key}`}>{label}</label></div>
        <div className="setting-input"><input id={`price-${key}`} type="number" min="0" step="1"
          value={policy[key]} onChange={(e) => setPolicy({ ...policy, [key]: Number(e.target.value) })} /></div>
      </div>)}
      <button type="button" className="btn-dark inline" disabled={saving} onClick={save}>
        {saving ? "Đang lưu..." : "Lưu bảng giá"}
      </button>
      <h4>Khoảng cách giữa các trạm đang hoạt động</h4>
      <p className="muted">Mỗi cặp được liệt kê một lần; phí dưới đây chỉ là phần khoảng cách, chưa cộng phí cơ bản và loại kiện.</p>
      {stationDistances.length === 0 ? <p>Chưa có cặp trạm đủ điều kiện.</p> :
        <div style={{ overflowX: 'auto' }}><table><thead><tr><th>Cặp trạm</th><th>Khoảng cách</th><th>Phí khoảng cách</th></tr></thead><tbody>
          {stationDistances.map((pair) => <tr key={`${pair.firstStationName}-${pair.secondStationName}`}>
            <td>{pair.firstStationName} ↔ {pair.secondStationName}</td>
            <td>{pair.distanceKm == null ? 'Thiếu tọa độ' : `${pair.distanceKm.toFixed(2)} km`}</td>
            <td>{pair.distanceFee == null ? 'Chưa tính được' : `${pair.distanceFee.toLocaleString('vi-VN')} đ`}</td>
          </tr>)}
        </tbody></table></div>}
    </> : <p>Đang tải bảng giá...</p>}
    {message && <p role="status">{message}</p>}
  </section>;
}

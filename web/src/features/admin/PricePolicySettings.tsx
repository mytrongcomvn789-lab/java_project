import { useEffect, useState } from "react";
import apiClient from "../../lib/apiClient";

type Policy = { revision: number; baseFee: number; mediumFee: number; bulkyFee: number; perKmFee: number };
const fields: { key: keyof Omit<Policy, "revision">; label: string }[] = [
  { key: "baseFee", label: "Phí cơ bản (đ)" },
  { key: "mediumFee", label: "Phụ phí hàng trung (đ)" },
  { key: "bulkyFee", label: "Phụ phí hàng cồng kềnh (đ)" },
  { key: "perKmFee", label: "Phí mỗi km (đ)" },
];

export default function PricePolicySettings() {
  const [policy, setPolicy] = useState<Policy | null>(null);
  const [message, setMessage] = useState("");
  const [saving, setSaving] = useState(false);
  useEffect(() => {
    apiClient.get<Policy>("/v1/pricing/policy")
      .then((r) => setPolicy(r.data))
      .catch((e: Error) => setMessage(e.message || "Không tải được bảng giá."));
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
    </> : <p>Đang tải bảng giá...</p>}
    {message && <p role="status">{message}</p>}
  </section>;
}

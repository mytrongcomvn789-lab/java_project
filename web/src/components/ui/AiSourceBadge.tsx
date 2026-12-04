import { describeAiSource, type AiEnvelope } from "../../lib/aiService";

/** Nhãn nguồn kết quả: AI thật / giả lập (MOCK) / dự phòng (FALLBACK) / công thức (FORMULA). */
export default function AiSourceBadge({
  envelope,
}: {
  envelope: Pick<AiEnvelope<unknown>, "source" | "mock" | "degraded" | "model" | "fallbackReason">;
}) {
  const info = describeAiSource(envelope);
  // Ước tính theo công thức (ETA) không cần nhãn; độ tin cậy đã ghi ngay trong nội dung.
  if (info.tone === "formula") return null;
  return (
    <span className={`ai-source ai-source-${info.tone}`} title={info.detail}>
      <strong>{info.label}</strong>
      <small> · {info.detail}</small>
    </span>
  );
}

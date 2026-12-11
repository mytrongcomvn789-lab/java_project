import AiSourceBadge from "../../components/ui/AiSourceBadge";
import { aiService, type ChatResult } from "../../lib/aiService";
import { useAiTask } from "../../lib/useAiTask";

/**
 * Gợi ý đóng gói theo mô tả món hàng, dùng chat chỉ đọc có sẵn (7.4). Chỉ là lời khuyên: không chặn tạo đơn,
 * giới hạn cân nặng và kích thước vẫn do form và máy chủ kiểm tra.
 */
export default function PackagingAdvice({ description }: { description: string }) {
  const item = description.trim();
  const { state, start, canRetry } = useAiTask<ChatResult>(
    (signal) =>
      aiService.chat({ message: `Tư vấn cách đóng gói an toàn để gửi món hàng này: ${item}` }, signal),
    item, // sửa mô tả thì bỏ lời khuyên cũ
    false,
  );
  const result = state.status === "success" ? state.envelope.result : null;

  return (
    <div className="ai-panel" aria-live="polite">
      {(state.status === "idle" || state.status === "loading") && (
        <button type="button" className="ch-btn ghost" onClick={start} disabled={!item || state.status === "loading"}>
          {state.status === "loading" ? "Đang gợi ý…" : "Gợi ý cách đóng gói"}
        </button>
      )}
      {state.status === "error" && (
        <div role="alert">
          <p className="ch-note">{state.error.message}</p>
          {canRetry && (
            <button type="button" className="ch-btn ghost" onClick={start}>
              Thử lại
            </button>
          )}
        </div>
      )}
      {state.status === "success" && (
        <>
          <AiSourceBadge envelope={state.envelope} />
          <p style={{ whiteSpace: "pre-line" }}>{result?.reply ?? "Chưa có gợi ý. Vui lòng thử lại sau."}</p>
          <p className="ch-note">Chỉ là gợi ý, bạn vẫn tạo đơn bình thường.</p>
        </>
      )}
    </div>
  );
}

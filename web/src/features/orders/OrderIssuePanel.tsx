import { Link } from "react-router-dom";
import AiSourceBadge from "../../components/ui/AiSourceBadge";
import { aiService, type ChatResult } from "../../lib/aiService";
import { useAiTask } from "../../lib/useAiTask";

const ISSUE_STATUSES = ["REJECTED", "FAILED", "RETURNING", "RETURNED"];
export const hasDeliveryIssue = (status: string) => ISSUE_STATUSES.includes(status);

// Câu hỏi cố định gửi cho trợ lý (7.4): khách không phải tự gõ.
const QUESTION = "Vì sao đơn giao hàng này gặp sự cố, và bây giờ tôi nên làm gì?";

/**
 * Giải thích đơn bị từ chối / giao thất bại / hoàn hàng bằng lời dễ hiểu. Dùng chat chỉ đọc có sẵn;
 * chỉ gọi AI khi khách bấm nút. Văn bản render dạng text thuần.
 */
export default function OrderIssuePanel({
  orderId,
  status,
  version,
}: {
  orderId: string;
  status: string;
  version: number;
}) {
  const { state, start, canRetry } = useAiTask<ChatResult>(
    (signal) => aiService.chat({ message: QUESTION, orderId }, signal),
    `${orderId}:${status}:${version}`,
    false,
  );
  const result = state.status === "success" ? state.envelope.result : null;

  return (
    <section className="card customer-panel ai-panel" aria-live="polite">
      <header className="ai-panel-head">
        <h3>Đơn gặp sự cố?</h3>
        {state.status === "success" && <AiSourceBadge envelope={state.envelope} />}
      </header>

      {state.status === "idle" && (
        <>
          <p className="muted">Trợ lý giải thích lý do và việc bạn nên làm tiếp. Chỉ đọc, không thay đổi đơn.</p>
          <button type="button" onClick={start}>
            Giải thích giúp tôi
          </button>
        </>
      )}
      {state.status === "loading" && <p role="status">Đang giải thích…</p>}
      {state.status === "error" && (
        <div role="alert">
          <p>{state.error.message}</p>
          {state.error.traceId && <small className="muted">Mã tra cứu: {state.error.traceId}</small>}
          {canRetry && (
            <p>
              <button type="button" onClick={start}>
                Thử lại
              </button>
            </p>
          )}
        </div>
      )}
      {state.status === "success" && !result && <p>Chưa có nội dung giải thích. Vui lòng thử lại sau.</p>}
      {result && (
        <>
          <p style={{ whiteSpace: "pre-line" }}>{result.reply}</p>
          <p className="muted">Trạng thái và lý do chính thức xem ở phần Lịch sử cập nhật bên dưới.</p>
          <Link to={`/assistant?orderId=${orderId}`}>Hỏi thêm trợ lý về đơn này</Link>
        </>
      )}
    </section>
  );
}

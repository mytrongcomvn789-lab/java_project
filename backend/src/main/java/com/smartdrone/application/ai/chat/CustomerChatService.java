package com.smartdrone.application.ai.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.security.access.prepost.PreAuthorize;
import com.smartdrone.application.ai.*;
import com.smartdrone.application.common.*;
import com.smartdrone.domain.enums.RoleName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Customer-only orchestration; provider cannot select users, fetch data, or execute business commands. */
@Service
@PreAuthorize("hasRole('CUSTOMER')")
public class CustomerChatService {
    private final AiService ai;
    private final AiDataAccessGuard guard;
    private final AiProperties properties;
    private final ChatHistoryStore history;
    private final ChatKnowledge knowledge;
    private final ObjectMapper json = new ObjectMapper();

    public CustomerChatService(AiService ai, AiDataAccessGuard guard, AiProperties properties,
            ChatHistoryStore history, ChatKnowledge knowledge) {
        this.ai = ai; this.guard = guard; this.properties = properties;
        this.history = history; this.knowledge = knowledge;
    }

    /**
     * Trả lời tin nhắn của khách: kiểm tra quyền đơn, mở lượt hội thoại, gửi quy tắc và dữ liệu đơn đã che cho AI, lưu
     * lịch sử.
     */
    public AiResult chat(UUID userId, RoleName role, UUID conversationId, UUID orderId, String message) {
        if (role != RoleName.CUSTOMER) throw new ApiException(ErrorCode.FORBIDDEN);
        if (message == null || message.isBlank() || message.length() > properties.maxChatMessageChars())
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Tin nhắn không hợp lệ hoặc quá dài.");
        // Check a supplied order before creating any conversation or calling a provider.
        if (orderId != null) guard.orderBlocks(AiTask.CHAT, userId, role, orderId);
        var ticket = history.begin(userId, conversationId, orderId);
        try {
            List<AiDataBlock> blocks = new ArrayList<>();
            blocks.add(knowledge.block());
            if (ticket.orderId() != null) {
                // Recheck on EVERY turn (including omitted orderId); never trust a previous snapshot.
                blocks.addAll(guard.orderBlocks(AiTask.CHAT, userId, role, ticket.orderId()));
            }
            blocks.add(new AiDataBlock("untrusted_conversation_history", ticket.history()));
            String question = clean(message);
            blocks.add(new AiDataBlock("user_message", question));
            AiResult generated = ai.run(userId, role, AiTask.CHAT, blocks);
            String reply = generated.degraded()
                ? "Dịch vụ AI đang tạm thời không sẵn sàng. Vui lòng xem trạng thái trong chi tiết đơn hoặc thử lại sau. "
                  + "Chatbot chưa thực hiện bất kỳ thao tác nào trên đơn."
                : clean(generated.result().path("reply").asString())
                    .replace(ChatKnowledge.HOTLINE_PLACEHOLDER, ChatKnowledge.HOTLINE);
            if (reply.isBlank()) throw new ApiException(ErrorCode.AI_RESPONSE_INVALID);
            // Whitelist output fields; ignore tool calls, arbitrary links and conversation IDs from the model.
            var result = json.createObjectNode()
                .put("reply", reply)
                .put("conversationId", ticket.conversationId().toString())
                .put("knowledgeVersion", ChatKnowledge.VERSION)
                .put("readOnly", true)
                .put("offTopic", !ChatTopic.isRelated(question));
            if (ticket.orderId() != null) result.put("orderId", ticket.orderId().toString());
            else result.putNull("orderId");
            result.set("sources", json.valueToTree(knowledge.sources()));
            result.set("suggestions", json.valueToTree(generated.degraded()
                ? List.of() : followUps(generated.result().path("suggestions"), question, ticket.orderId() != null)));
            history.complete(ticket, question, reply);
            return new AiResult(result, generated.model(), generated.mock(), generated.degraded(),
                generated.source(), generated.usage(), generated.requestId(), generated.generatedAt(),
                generated.fallbackReason());
        } catch (RuntimeException error) {
            history.abandon(ticket);
            throw error;
        }
    }

    /**
     * Câu hỏi gợi ý do AI đề xuất, coi là dữ liệu không tin cậy: chỉ nhận chuỗi ngắn, đúng chủ đề giao hàng,
     * không nhắc OTP, không trùng nhau hay trùng câu vừa hỏi; tối đa 3 câu. Thiếu hoặc sai kiểu thì bỏ qua.
     */
    static List<String> suggestions(JsonNode node, String question) {
        List<String> out = new ArrayList<>();
        if (node == null || !node.isArray()) return out;
        for (JsonNode item : node) {
            if (!item.isString()) continue;
            String text = clean(item.asString());
            if (text.isBlank() || text.length() > 120 || text.toLowerCase().contains("otp")
                    || !ChatTopic.isRelated(text) || text.equalsIgnoreCase(question)
                    || out.stream().anyMatch(text::equalsIgnoreCase)) continue;
            out.add(text);
            if (out.size() == 3) break;
        }
        return out;
    }

    /** Gợi ý của AI nếu đủ dùng (từ 2 câu); model nhỏ hay bỏ trống thì lấy câu soạn sẵn theo chủ đề vừa hỏi. */
    static List<String> followUps(JsonNode node, String question, boolean hasOrder) {
        List<String> fromAi = suggestions(node, question);
        if (fromAi.size() >= 2) return fromAi;
        String q = question.toLowerCase();
        List<String> pool;
        if (hasOrder) {
            pool = List.of("Khi nào đơn của tôi được giao?", "Phí giao đơn này là bao nhiêu?",
                    "Tôi cần làm gì tiếp với đơn này?", "Đơn của tôi đang ở trạng thái nào?");
        } else if (mentions(q, "cân", "nặng", "kích thước", "đóng gói", "gói hàng")) {
            pool = List.of("Kích thước kiện hàng tối đa là bao nhiêu?", "Hàng dễ vỡ nên đóng gói thế nào?",
                    "Làm sao để tạo yêu cầu giao hàng?", "Cần mấy ảnh gói hàng khi tạo đơn?");
        } else if (mentions(q, "mã", "nhận hàng")) {
            pool = List.of("Mã nhận hàng có hiệu lực bao lâu?", "Nhập sai mã nhận hàng thì sao?",
                    "Tôi xem mã nhận hàng ở đâu?", "Đơn giao thất bại thì xử lý thế nào?");
        } else if (mentions(q, "tạo", "gửi", "sửa", "hủy", "huỷ")) {
            pool = List.of("Gói hàng được nặng tối đa bao nhiêu?", "Tôi sửa hoặc hủy đơn được khi nào?",
                    "Tôi đặt lịch giao xa nhất được bao nhiêu ngày?", "Mã nhận hàng dùng như thế nào?");
        } else {
            pool = List.of("Làm sao để tạo yêu cầu giao hàng?", "Gói hàng được nặng tối đa bao nhiêu?",
                    "Mã nhận hàng dùng như thế nào?", "Một đơn được giao tối đa mấy lần?");
        }
        return pool.stream().filter(s -> !s.equalsIgnoreCase(question)).limit(3).toList();
    }

    private static boolean mentions(String text, String... words) {
        for (String w : words) if (text.contains(w)) return true;
        return false;
    }

    /** Always redact chat content even when another AI task opts in to PII. */
    private static String clean(String text) {
        String safe = PersonalDataRedactor.redact(text, false);
        return safe.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").strip();
    }
}

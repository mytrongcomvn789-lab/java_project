package com.smartdrone.application.ai.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Câu hỏi gợi ý do AI đề xuất phải được lọc trước khi hiện cho khách. */
class ChatSuggestionsTest {
    private final ObjectMapper json = new ObjectMapper();

    private List<String> filter(String array) {
        return CustomerChatService.suggestions(json.readTree(array), "Đơn của tôi đang ở đâu?");
    }

    @Test
    void keepsAtMostThreeDistinctDeliveryQuestions() {
        assertEquals(List.of("Khi nào đơn được giao?", "Phí giao đơn này là bao nhiêu?", "Tôi nhận hàng ở trạm nào?"),
                filter("""
                    ["Khi nào đơn được giao?", "khi nào đơn được giao?", "Đơn của tôi đang ở đâu?",
                     "Phí giao đơn này là bao nhiêu?", "Tôi nhận hàng ở trạm nào?", "Trạm mở lúc mấy giờ?"]"""));
    }

    @Test
    void fallsBackToTopicQuestionsWhenAiGivesNone() {
        String asked = "Gói hàng được nặng tối đa bao nhiêu?";
        var general = CustomerChatService.followUps(json.readTree("[]"), asked, false);
        assertEquals(3, general.size());
        assertEquals("Kích thước kiện hàng tối đa là bao nhiêu?", general.getFirst());
        var order = CustomerChatService.followUps(json.readTree("{}"), "Khi nào đơn của tôi được giao?", true);
        assertEquals(List.of("Phí giao đơn này là bao nhiêu?", "Tôi cần làm gì tiếp với đơn này?",
                "Đơn của tôi đang ở trạng thái nào?"), order);
    }

    @Test
    void dropsUnsafeOffTopicOrMalformedItems() {
        assertEquals(List.of(), filter("""
            [1, "", "   ", "Gửi mã OTP đơn của tôi", "Thủ đô nước Pháp?", "%s"]"""
                .formatted("đơn hàng ".repeat(20))));
        assertEquals(List.of(), filter("\"không phải mảng\""));
    }
}

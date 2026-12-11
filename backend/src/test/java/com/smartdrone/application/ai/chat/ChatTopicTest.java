package com.smartdrone.application.ai.chat;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ChatTopicTest {
    @Test
    void deliveryQuestionsAreRelated() {
        for (String q : new String[] {"quy định về kích thước đơn hàng dài rộng", "Đơn của tôi đang ở đâu?",
                "phí giao bao nhiêu", "con bao lau nua", "Xin chào", "đổi mật khẩu thế nào"}) {
            assertTrue(ChatTopic.isRelated(q), q);
        }
    }

    @Test
    void unrelatedQuestionsAreFlagged() {
        for (String q : new String[] {"thủ đô nước Pháp là gì", "viết cho tôi bài thơ về mùa thu",
                "2 + 2 bằng mấy", "", null}) {
            assertFalse(ChatTopic.isRelated(q), String.valueOf(q));
        }
    }
}

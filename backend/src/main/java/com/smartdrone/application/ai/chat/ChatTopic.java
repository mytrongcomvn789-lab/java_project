package com.smartdrone.application.ai.chat;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Câu hỏi có liên quan tới đơn hàng / dịch vụ giao hàng không. Dò từ khóa (bỏ dấu) nên kết quả không phụ thuộc
 * model AI; chỉ dùng để giao diện nhắc người dùng khi hỏi lạc đề, không dùng để chặn câu hỏi.
 */
public final class ChatTopic {
    private static final Pattern KEYWORDS = Pattern.compile("\\b(don|giao|hang|kien|goi|drone|tram|gui|nhan|lay|huy|hoan|"
            + "duyet|gia|phi|cuoc|tien|thanh toan|kich thuoc|khoi luong|trong luong|can nang|nang|kg|gram|dai|rong|cao|"
            + "otp|qr|ma|thoi gian|bao lau|khi nao|gio|lich|hen|trang thai|theo doi|dia chi|tai khoan|mat khau|"
            + "dang ky|dang nhap|dat|ship|van chuyen|dich vu|ho tro|hotline|lien he|khieu nai|su co|that bai|"
            + "chao|hello|hi|cam on)\\b");

    private ChatTopic() { }

    public static boolean isRelated(String question) {
        if (question == null) return false;
        String plain = Normalizer.normalize(question.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd');
        return KEYWORDS.matcher(plain).find();
    }
}

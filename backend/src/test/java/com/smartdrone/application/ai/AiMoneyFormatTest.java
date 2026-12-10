package com.smartdrone.application.ai;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Phí giao gửi cho AI phải còn nguyên sau khi che dữ liệu cá nhân. Trước đây "45000" bị coi là dãy số dài (OTP)
 * và đổi thành [number], nên trợ lý trả lời "Phí giao là [number] VND".
 */
class AiMoneyFormatTest {

    @Test
    void moneyIsGroupedAndSurvivesRedaction() {
        for (long vnd : new long[] {9_000, 45_000, 123_456, 1_250_000, 12_500_000}) {
            String text = "price: " + AiDataAccessGuard.money(vnd);
            assertEquals(text, PersonalDataRedactor.redact(text, false), "không được che phí " + vnd);
        }
        assertEquals("45,000 VND", AiDataAccessGuard.money(45_000L));
        assertEquals("1,250,000 VND", AiDataAccessGuard.money(1_250_000L));
        assertEquals("chưa có", AiDataAccessGuard.money(null));
    }

    @Test
    void distanceIsRoundedAndSurvivesRedaction() {
        assertEquals("12.3", AiDataAccessGuard.km(12.3456789));
        String text = "khoảng cách " + AiDataAccessGuard.km(12.3456789) + " km";
        assertEquals(text, PersonalDataRedactor.redact(text, false));
        assertEquals("không rõ", AiDataAccessGuard.km(null));
    }

    @Test
    void otpAndPhoneAreStillRedacted() {
        String s = PersonalDataRedactor.redact("mã 482913, gọi 0901 234 567", false);
        assertFalse(s.contains("482913"));
        assertFalse(s.contains("234 567"));
    }
}

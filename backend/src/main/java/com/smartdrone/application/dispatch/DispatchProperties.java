package com.smartdrone.application.dispatch;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình ghép đơn (app.dispatch.*). Không có giá trị mặc định trong code: thiếu hoặc sai thì ứng dụng dừng lúc khởi động.
 *
 * batchWindowMinutes: đơn đã nhận kiện chờ tối đa bấy nhiêu phút để ghép với đơn cùng tuyến (0 = không chờ,
 * vẫn ghép những đơn đang có sẵn). maxPayloadGrams: tổng khối lượng tối đa của các đơn trên một chuyến drone.
 */
@ConfigurationProperties(prefix = "app.dispatch")
public record DispatchProperties(Integer batchWindowMinutes, Integer maxPayloadGrams) {
    public static final int MAX_WINDOW_MINUTES = 240;

    public DispatchProperties {
        if (batchWindowMinutes == null || batchWindowMinutes < 0 || batchWindowMinutes > MAX_WINDOW_MINUTES) {
            throw new IllegalStateException(
                    "app.dispatch.batch-window-minutes chưa cấu hình hoặc không hợp lệ (0.." + MAX_WINDOW_MINUTES + ")");
        }
        if (maxPayloadGrams == null || maxPayloadGrams <= 0) {
            throw new IllegalStateException("app.dispatch.max-payload-grams chưa cấu hình (phải > 0)");
        }
    }
}

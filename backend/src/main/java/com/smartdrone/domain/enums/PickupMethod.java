package com.smartdrone.domain.enums;

/** Cách kiện hàng tới trạm gửi: khách tự mang tới trạm, hoặc nhân viên trạm tới địa chỉ lấy hàng để nhận. */
public enum PickupMethod {
    DROP_OFF("Khách mang tới trạm"),
    HOME_PICKUP("Nhân viên tới lấy tại nhà");

    private final String label;

    PickupMethod(String label) {
        this.label = label;
    }

    /** Nhãn tiếng Việt để hiển thị. */
    public String label() { return label; }
}

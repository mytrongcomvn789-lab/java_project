package com.smartdrone.application.orders.dto;

import com.smartdrone.domain.entity.PickupSnapshot;

/** Nơi lấy hàng của đơn; null với đơn cũ tạo trước khi có địa chỉ lấy hàng. */
public record PickupView(String name, String phone, String addressLine,
                         Double latitude, Double longitude) {
    /** Đổi địa chỉ lấy hàng đã lưu trong đơn thành dữ liệu trả về; đơn cũ không có thì null. */
    public static PickupView from(PickupSnapshot p) {
        if (p == null || p.getAddressLine() == null) return null;
        return new PickupView(p.getName(), p.getPhone(), p.getAddressLine(),
                p.getLatitude(), p.getLongitude());
    }
}

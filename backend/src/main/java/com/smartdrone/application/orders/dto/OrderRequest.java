package com.smartdrone.application.orders.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.smartdrone.application.packages.dto.PackageInput;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/** Tên trường là tạm, phải khớp OpenAPI APDDMP-9 (chốt với Trọng, Nhã, Hòa, Luật). */
public record OrderRequest(
        @NotNull(message = "Cần chọn địa chỉ lấy hàng") UUID pickupAddressId,
        // Người nhận: chọn từ sổ địa chỉ (recipientAddressId) HOẶC nhập trực tiếp (recipient), đúng một trong hai.
        UUID recipientAddressId,
        @JsonProperty("package")
        @NotNull(message = "Cần nhập thông tin gói hàng") @Valid PackageInput packageInfo,
        // Cách kiện tới trạm gửi; bỏ trống (client cũ, app mobile) = khách tự mang tới trạm.
        com.smartdrone.domain.enums.PickupMethod pickupMethod,
        // Trạm khách tự mang kiện tới (chỉ khi pickupMethod = DROP_OFF); bỏ trống = hệ thống chọn trạm gần nhất.
        UUID dropOffStationId,
        // Người nhận nhập trực tiếp (thay cho recipientAddressId).
        @Valid RecipientInput recipient) {

    /** Yêu cầu không ghi cách giao kiện: mặc định khách tự mang tới trạm. */
    public OrderRequest(UUID pickupAddressId, UUID recipientAddressId, PackageInput packageInfo) {
        this(pickupAddressId, recipientAddressId, packageInfo, null, null, null);
    }

    /** Người nhận chọn từ sổ địa chỉ. */
    public OrderRequest(UUID pickupAddressId, UUID recipientAddressId, PackageInput packageInfo,
                        com.smartdrone.domain.enums.PickupMethod pickupMethod, UUID dropOffStationId) {
        this(pickupAddressId, recipientAddressId, packageInfo, pickupMethod, dropOffStationId, null);
    }

    // Giống PackageInput: không cho thuộc tính thừa, để khách không thể gửi kèm status, customerId...
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Thuộc tính không được hỗ trợ");
    }
}
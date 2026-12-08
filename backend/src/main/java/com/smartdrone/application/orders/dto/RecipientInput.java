package com.smartdrone.application.orders.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Người nhận nhập trực tiếp khi tạo đơn (không cần lưu vào sổ địa chỉ).
 * Tọa độ tùy chọn: bỏ trống thì server tự tìm từ addressLine; nếu gửi thì phải đủ cả hai.
 */
public record RecipientInput(
        @NotBlank(message = "Tên người nhận không được để trống")
        @Size(max = 500, message = "Tên người nhận tối đa 500 ký tự") String name,
        @NotBlank(message = "Số điện thoại người nhận không được để trống")
        @Pattern(regexp = "^\\+?[0-9]{9,15}$", message = "Số điện thoại gồm 9–15 chữ số, có thể bắt đầu bằng +")
        String phone,
        @NotBlank(message = "Địa chỉ giao hàng không được để trống")
        @Size(max = 500, message = "Địa chỉ tối đa 500 ký tự") String addressLine,
        @DecimalMin("-90") @DecimalMax("90") Double latitude,
        @DecimalMin("-180") @DecimalMax("180") Double longitude) {

    public RecipientInput {
        if ((latitude == null) != (longitude == null)) {
            throw new IllegalArgumentException("Vĩ độ và kinh độ phải được gửi cùng nhau");
        }
        name = trim(name); phone = trim(phone); addressLine = trim(addressLine);
    }

    private static String trim(String value) { return value == null ? null : value.strip(); }

    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Thuộc tính không được hỗ trợ");
    }
}

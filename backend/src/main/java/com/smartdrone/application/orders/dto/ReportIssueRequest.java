package com.smartdrone.application.orders.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Khách báo sự cố khi nhận hàng: bắt buộc mô tả ngắn. */
public record ReportIssueRequest(
        @NotBlank(message = "Vui lòng mô tả sự cố") @Size(max = 500, message = "Mô tả tối đa 500 ký tự") String note) {
}

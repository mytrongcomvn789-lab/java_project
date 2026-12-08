package com.smartdrone.application.pickup.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Đúng MỘT trong otp / qrToken / recipientPhoneLast4 (4 số cuối điện thoại người nhận, nhân viên hỏi khi trao kiện).
 * Người thao tác và thời điểm luôn lấy từ server. toString() che mã.
 */
public record ConfirmDeliveryRequest(@Size(max = 16) String otp, @Size(max = 200) String qrToken,
                                     @NotNull UUID photoFileId, @Size(max = 500) String note,
                                     @Pattern(regexp = "\\d{4}", message = "Nhập đúng 4 chữ số")
                                     String recipientPhoneLast4) {

    /** Giữ cho nơi gọi cũ (OTP/QR). */
    public ConfirmDeliveryRequest(String otp, String qrToken, UUID photoFileId, String note) {
        this(otp, qrToken, photoFileId, note, null);
    }

    @JsonIgnore
    public boolean hasOtp() { return otp != null && !otp.isBlank(); }

    @JsonIgnore
    public boolean hasQr() { return qrToken != null && !qrToken.isBlank(); }

    @JsonIgnore
    public boolean hasPhone() { return recipientPhoneLast4 != null && !recipientPhoneLast4.isBlank(); }

    /** Từ chối mọi trường JSON lạ để client không gửi nhầm dữ liệu mà tưởng đã được xử lý. */
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Thuộc tính không được hỗ trợ");
    }

    /** In ra log mà không lộ mã OTP/QR. */
    @Override
    public String toString() {
        return "ConfirmDeliveryRequest[photoFileId=" + photoFileId + ", credential=***]";
    }
}
package com.smartdrone.application.pickup.dto;

import java.time.Instant;
import java.util.UUID;

/** Mã chỉ trả cho customer chủ đơn; luôn gửi kèm Cache-Control: no-store. toString() không lộ mã. */
public record PickupCodeView(UUID challengeId, UUID orderId, String otp, String qrPayload, Instant expiresAt) {
    /** In ra log mà không lộ OTP và mã QR. */
    @Override
    public String toString() {
        return "PickupCodeView[challengeId=" + challengeId + ", orderId=" + orderId + ", expiresAt=" + expiresAt + "]";
    }
}
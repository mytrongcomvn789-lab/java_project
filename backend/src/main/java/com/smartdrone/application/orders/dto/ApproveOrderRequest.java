package com.smartdrone.application.orders.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/**
 * Body tùy chọn khi duyệt đơn. Không gửi gì = giữ trạm gợi ý đã lưu lúc tạo đơn.
 * Gửi thì phải gửi đủ cả hai trạm.
 */
public record ApproveOrderRequest(UUID pickupStationId, UUID dropoffStationId) {

    /** Từ chối mọi trường JSON lạ để client không gửi nhầm dữ liệu mà tưởng đã được xử lý. */
    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Thuộc tính không được hỗ trợ");
    }
}

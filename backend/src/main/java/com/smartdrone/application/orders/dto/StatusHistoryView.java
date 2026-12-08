package com.smartdrone.application.orders.dto;

import java.time.Instant;
import java.util.UUID;
import com.smartdrone.domain.entity.OrderStatusHistory;
import com.smartdrone.domain.enums.*;

public record StatusHistoryView(UUID eventId, long orderVersion, OrderStatus fromStatus, OrderStatus toStatus,
                                OrderAction action, RoleName actorRole, ChangeSource source,
                                String reason, FailureReason reasonCode, Instant occurredAt) {
    /** Đổi một dòng lịch sử trạng thái thành dữ liệu trả về. */
    public static StatusHistoryView from(OrderStatusHistory h) {
        return new StatusHistoryView(h.getId(), h.getOrderVersion(), h.getFromStatus(), h.getToStatus(),
                h.getAction(), h.getActorRole(), h.getSource(), h.getReason(), h.getReasonCode(), h.getOccurredAt());
    }
}
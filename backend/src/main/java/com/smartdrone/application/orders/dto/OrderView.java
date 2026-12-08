package com.smartdrone.application.orders.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.smartdrone.application.packages.dto.PackageView;
import com.smartdrone.application.pricing.PriceQuote;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.enums.OrderStatus;

/** Read DTO tạm, cần chốt với Luật (3.7). statusLabel để UI khỏi tự đoán nhãn. */
public record OrderView(
        UUID id,
        long version,                 // dùng làm ETag
        OrderStatus status,
        String statusLabel,
        UUID pickupStationId,
        UUID dropoffStationId,
        PickupView pickup,
        RecipientView recipient,
        @JsonProperty("package") PackageView packageInfo,
        PriceQuote price,
        com.smartdrone.domain.enums.PickupMethod pickupMethod,
        Instant createdAt,
        Instant updatedAt) {

    /** Dựng dữ liệu trả về của đơn từ entity và gói hàng. */
    public static OrderView from(Order o, PackageView pkg) {
        return new OrderView(o.getId(), o.getVersion(), o.getStatus(), o.getStatus().label(),
                o.getPickupStationId(), o.getDropoffStationId(),
                PickupView.from(o.getPickup()), RecipientView.from(o.getRecipient()), pkg, o.getPrice(), o.getPickupMethod(), o.getCreatedAt(), o.getUpdatedAt());
    }
}

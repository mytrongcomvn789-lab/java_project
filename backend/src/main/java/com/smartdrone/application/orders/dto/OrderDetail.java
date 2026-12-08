package com.smartdrone.application.orders.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonProperty; // giữ import giống OrderView hiện có trong repo
import com.smartdrone.application.packages.dto.PackageView;
import com.smartdrone.application.pricing.PriceQuote;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.enums.OrderStatus;

public record OrderDetail(UUID id, long version, OrderStatus status, String statusLabel,
                          UUID pickupStationId, UUID dropoffStationId,
                          PickupView pickup, RecipientView recipient, @JsonProperty("package") PackageView packageInfo,
                          List<StatusHistoryView> history, Instant createdAt, Instant updatedAt,
                          PriceQuote price, PriceQuote proposedPrice, boolean proposedPriceAccepted,
                          UUID proposedPickupStationId, UUID proposedDropoffStationId,
                          com.smartdrone.domain.enums.PickupMethod pickupMethod,
                          // Trạm gửi gợi ý (đơn chờ duyệt): trạm khách chọn mang kiện tới, hoặc trạm gần nhất.
                          UUID suggestedPickupStationId) {
    /** Constructor rút gọn cho đơn không có thông tin giá (giữ tương thích code và test cũ). */
    public OrderDetail(UUID id, long version, OrderStatus status, String statusLabel,
                       UUID pickupStationId, UUID dropoffStationId, PickupView pickup,
                       RecipientView recipient, PackageView packageInfo, List<StatusHistoryView> history,
                       Instant createdAt, Instant updatedAt) {
        this(id, version, status, statusLabel, pickupStationId, dropoffStationId, pickup,
                recipient, packageInfo, history, createdAt, updatedAt, null, null, false, null, null,
                com.smartdrone.domain.enums.PickupMethod.DROP_OFF, null);
    }
    /** Dựng chi tiết đơn từ entity, gói hàng và lịch sử trạng thái, gồm cả giá và đề xuất giá. */
    public static OrderDetail from(Order o, PackageView pkg, List<StatusHistoryView> history) {
        return new OrderDetail(o.getId(), o.getVersion(), o.getStatus(), o.getStatus().label(),
                o.getPickupStationId(), o.getDropoffStationId(), PickupView.from(o.getPickup()), RecipientView.from(o.getRecipient()),
                pkg, history, o.getCreatedAt(), o.getUpdatedAt(), o.getPrice(),
                o.getProposedPrice(), o.isProposedPriceAccepted(),
                o.getProposedPickupStationId(), o.getProposedDropoffStationId(), o.getPickupMethod(),
                o.getSuggestedPickupStationId());
    }
}

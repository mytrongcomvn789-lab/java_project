package com.smartdrone.application.orders;

import java.util.UUID;

import com.smartdrone.domain.enums.OrderStatus;

/** Đơn vừa được đổi trạm; phát trong transaction, xử lý sau khi commit. */
public record OrderStationsChanged(UUID orderId, UUID customerId, OrderStatus status, long version,
                                   UUID oldPickupStationId, UUID pickupStationId,
                                   UUID oldDropoffStationId, UUID dropoffStationId) { }

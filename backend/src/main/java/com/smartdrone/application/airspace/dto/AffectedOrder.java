package com.smartdrone.application.airspace.dto;

import java.util.UUID;

/** Một đơn chưa kết thúc bị ảnh hưởng khi bật cấm bay, kèm lý do. Không tự hủy đơn: nhân viên đổi trạm. */
public record AffectedOrder(UUID orderId, String status, String statusLabel, UUID pickupStationId,
                            String pickupStationName, UUID dropoffStationId, String dropoffStationName,
                            String reason) { }

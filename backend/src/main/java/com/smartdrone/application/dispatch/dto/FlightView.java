package com.smartdrone.application.dispatch.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Một chuyến bay: các đơn cùng tuyến dùng chung một drone. Mọi mốc thời gian là ước tính theo công thức.
 *
 * status: ASSIGNED (đã gán drone, chờ khởi hành), IN_FLIGHT (đang bay), COMPLETED, CANCELLED.
 * canDepart / canArrive: nhân viên đang xem có làm được thao tác "khởi hành cả chuyến" / "xác nhận đã đến" không;
 * blockReason giải thích khi chưa làm được (null nếu làm được hoặc không liên quan tới người xem).
 */
public record FlightView(UUID flightId, String status, String droneCode, String pickupStationName,
                         String dropoffStationName, List<Item> orders, int totalGrams, int maxPayloadGrams,
                         Instant plannedDepartureAt, Instant plannedArrivalAt, long waitMinutes, String waitReason,
                         boolean canDepart, boolean canArrive, String blockReason, String source,
                         Instant generatedAt) {
    /** weightGrams null nếu đơn chưa có thông tin khối lượng. */
    public record Item(UUID orderId, String orderStatus, Integer weightGrams) { }
}

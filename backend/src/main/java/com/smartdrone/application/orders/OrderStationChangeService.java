package com.smartdrone.application.orders;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.airspace.AirspaceService;
import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.orders.dto.OrderDetail;
import com.smartdrone.application.orders.dto.StatusHistoryView;
import com.smartdrone.application.orders.scope.OrderScopeResolver;
import com.smartdrone.application.orders.scope.OrderSpecs;
import com.smartdrone.application.packages.PackageService;
import com.smartdrone.application.scheduling.SlotCapacityService;
import com.smartdrone.application.stations.StationDirectory;
import com.smartdrone.domain.entity.DeliveryAttempt;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.enums.AttemptStatus;
import com.smartdrone.domain.enums.OrderAction;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.DeliveryAttemptRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.OrderStatusHistoryRepository;

/**
 * Điều phối viên đổi trạm cho đơn đã duyệt, đã lên lịch hoặc giao thất bại (thường do vùng cấm bay mới bật).
 * Không đổi trạng thái đơn và không đổi phí đã chốt với khách. Đơn đã lên lịch giữ nguyên khung giờ.
 * Kiện đã được nhận thì đang nằm ở trạm gửi, nên chỉ được đổi trạm nhận.
 */
@Service
@PreAuthorize("hasRole('DISPATCHER')")
public class OrderStationChangeService {
    private static final Set<OrderStatus> CHANGEABLE =
            Set.of(OrderStatus.APPROVED, OrderStatus.SCHEDULED, OrderStatus.FAILED);

    private final OrderRepository orders;
    private final OrderScopeResolver scopes;
    private final OrderStatusHistoryRepository history;
    private final PackageService packages;
    private final DeliveryAttemptRepository attempts;
    private final SlotCapacityService slotCapacity;
    private final StationDirectory stationDirectory;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public OrderStationChangeService(OrderRepository orders, OrderScopeResolver scopes,
            OrderStatusHistoryRepository history, PackageService packages, DeliveryAttemptRepository attempts,
            SlotCapacityService slotCapacity, StationDirectory stationDirectory, AuditService audit,
            ApplicationEventPublisher events, Clock clock) {
        this.orders = orders; this.scopes = scopes; this.history = history; this.packages = packages;
        this.attempts = attempts; this.slotCapacity = slotCapacity; this.stationDirectory = stationDirectory;
        this.audit = audit; this.events = events; this.clock = clock;
    }

    /** Vùng cấm bay: cặp trạm mới phải bay được. Không có bean thì không kiểm tra. */
    private AirspaceService airspace;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAirspace(AirspaceService airspace) { this.airspace = airspace; }

    @Transactional
    public OrderDetail change(UUID actorId, UUID orderId, long version, UUID pickup, UUID dropoff) {
        var scope = scopes.resolve(actorId, RoleName.DISPATCHER);
        Order order = orders.findOne(OrderSpecs.inScope(scope).and(OrderSpecs.hasId(orderId)))
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        if (order.getVersion() != version) throw new ApiException(ErrorCode.VERSION_CONFLICT);
        if (!CHANGEABLE.contains(order.getStatus())) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Chỉ đổi trạm được cho đơn đã duyệt, đã lên lịch hoặc giao thất bại");
        }
        UUID oldPickup = order.getPickupStationId();
        UUID oldDropoff = order.getDropoffStationId();
        validate(oldPickup, oldDropoff, pickup, dropoff);

        var entries = history.findByOrderIdOrderByOrderVersionAsc(orderId);
        if (!pickup.equals(oldPickup) && entries.stream().anyMatch(h -> h.getAction() == OrderAction.RECEIVE)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "Kiện đã được nhận tại trạm gửi nên chỉ đổi được trạm nhận");
        }

        if (order.getStatus() == OrderStatus.SCHEDULED) moveAttempt(order, pickup, dropoff);

        Instant now = clock.instant();
        order.assignStations(pickup, dropoff, now);
        orders.saveAndFlush(order); // tăng version: ai đang mở bản cũ sẽ nhận 409
        audit.record(actorId, "ORDER_STATIONS_CHANGED", "ORDER", orderId.toString(),
                "pickup=" + oldPickup + "->" + pickup + ", dropoff=" + oldDropoff + "->" + dropoff);
        events.publishEvent(new OrderStationsChanged(orderId, order.getCustomerId(), order.getStatus(),
                order.getVersion(), oldPickup, pickup, oldDropoff, dropoff));
        return OrderDetail.from(order, packages.findByOrderId(orderId).orElse(null),
                entries.stream().map(StatusHistoryView::from).toList());
    }

    private void validate(UUID oldPickup, UUID oldDropoff, UUID pickup, UUID dropoff) {
        if (pickup == null || dropoff == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Cần chọn cả hai trạm");
        }
        if (pickup.equals(dropoff)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Trạm gửi và trạm nhận phải khác nhau");
        }
        if (pickup.equals(oldPickup) && dropoff.equals(oldDropoff)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Bạn chưa đổi trạm nào");
        }
        if (!stationDirectory.isActive(pickup)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Trạm gửi không tồn tại hoặc không hoạt động");
        }
        if (!stationDirectory.isActive(dropoff)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Trạm nhận không tồn tại hoặc không hoạt động");
        }
        if (airspace != null) airspace.requireRouteAllowed(pickup, dropoff);
    }

    /** Chuyển chỗ đang giữ sang trạm mới, cùng khung giờ; trạm mới đầy thì SLOT_FULL và không đổi gì. */
    private void moveAttempt(Order order, UUID pickup, UUID dropoff) {
        DeliveryAttempt attempt = attempts.findByOrderIdAndStatus(order.getId(), AttemptStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_STATE_TRANSITION,
                        "Đơn đã lên lịch nhưng không còn lần giao đang hiệu lực"));
        slotCapacity.lockAndCheck(pickup, dropoff, attempt.getSlotStart(), attempt.getSlotEnd(),
                Set.of(attempt.getPickupStationId(), attempt.getDropoffStationId()));
        attempt.moveTo(pickup, dropoff);
    }
}

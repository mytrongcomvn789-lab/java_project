package com.smartdrone.application.orders;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.dispatch.DroneDispatchService;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.orders.dto.DeliveryProgressRequest;
import com.smartdrone.application.orders.dto.OrderDetail;
import com.smartdrone.application.orders.dto.StatusHistoryView;
import com.smartdrone.application.orders.scope.OrderSpecs;
import com.smartdrone.application.packages.PackageService;
import com.smartdrone.application.stations.StaffStationScope;
import com.smartdrone.application.workflow.OrderTransitionService;
import com.smartdrone.application.workflow.TransitionCommand;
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
 * 4.4: hai thao tác vận hành còn thiếu của state machine.
 * DISPATCH (PREPARING → IN_TRANSIT) do nhân viên ở TRẠM GỬI làm;
 * ARRIVE (IN_TRANSIT → AWAITING_PICKUP) do nhân viên ở TRẠM NHẬN làm.
 * Cả hai đi qua OrderTransitionService (không tự set status) và phát sự kiện sau commit
 * bằng publisher sẵn có (cùng nguồn với 4.1/4.3), không tạo publisher thứ hai.
 */
@Service
// Endpoint từng đơn chỉ dành cho nhân viên trạm (chặn ở controller và RbacPolicy); điều phối viên chỉ vào được
// qua FlightService (khởi hành/đến cho cả chuyến), nên service cho phép cả hai vai trò.
@PreAuthorize("hasAnyRole('STATION_OPERATOR','DISPATCHER')")
public class OrderDeliveryProgressService {
    private final OrderRepository orders;
    private final DeliveryAttemptRepository attempts;
    private final OrderStatusHistoryRepository history;
    private final PackageService packages;
    private final StaffStationScope stations;
    private final OrderTransitionService transitions;
    private final OrderReviewEventPublisher events;
    private final DroneDispatchService droneDispatch;

    public OrderDeliveryProgressService(OrderRepository orders, DeliveryAttemptRepository attempts,
            OrderStatusHistoryRepository history, PackageService packages, StaffStationScope stations,
            OrderTransitionService transitions, OrderReviewEventPublisher events,
            DroneDispatchService droneDispatch) {
        this.droneDispatch = droneDispatch;
        this.orders = orders; this.attempts = attempts; this.history = history; this.packages = packages;
        this.stations = stations; this.transitions = transitions; this.events = events;
    }

    /** Nhân viên trạm gửi xác nhận đơn đã xuất phát (PREPARING → IN_TRANSIT). */
    @Transactional
    public OrderDetail dispatch(UUID actor, UUID orderId, long version, DeliveryProgressRequest request) {
        return dispatchAs(actor, RoleName.STATION_OPERATOR, orderId, version, request);
    }

    /** Nhân viên trạm nhận xác nhận đơn đã tới nơi (IN_TRANSIT → AWAITING_PICKUP). */
    @Transactional
    public OrderDetail arrive(UUID actor, UUID orderId, long version, DeliveryProgressRequest request) {
        return arriveAs(actor, RoleName.STATION_OPERATOR, orderId, version, request);
    }

    /** Khởi hành với vai trò cho trước (nhân viên trạm, hoặc điều phối viên làm thay trong trạm được phân công). */
    @Transactional
    public OrderDetail dispatchAs(UUID actor, RoleName role, UUID orderId, long version, DeliveryProgressRequest request) {
        return advance(actor, role, orderId, version, request, OrderAction.DISPATCH, OrderStatus.PREPARING, true);
    }

    /**
     * Xác nhận đơn đã tới trạm nhận với vai trò cụ thể (nhân viên trạm, hoặc điều phối viên khi thao tác cả chuyến
     * bay).
     */
    @Transactional
    public OrderDetail arriveAs(UUID actor, RoleName role, UUID orderId, long version, DeliveryProgressRequest request) {
        return advance(actor, role, orderId, version, request, OrderAction.ARRIVE, OrderStatus.IN_TRANSIT, false);
    }

    /**
     * Bước chung cho khởi hành/đến nơi: kiểm tra vai trò, phạm vi trạm, phiên bản và lần giao rồi chuyển trạng thái,
     * báo cho điều phối drone.
     */
    private OrderDetail advance(UUID actor, RoleName role, UUID orderId, long version, DeliveryProgressRequest request,
            OrderAction action, OrderStatus expected, boolean pickupEnd) {
        if (role != RoleName.STATION_OPERATOR && role != RoleName.DISPATCHER) throw new ApiException(ErrorCode.FORBIDDEN);
        String note = note(request);
        // Phạm vi theo đúng đầu: ngoài trạm được gán (hoặc không tồn tại) đều là 404, không lộ gì.
        Order order = orders.findOne(atEnd(actor, role, pickupEnd).and(OrderSpecs.hasId(orderId)))
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        if (version != order.getVersion()) throw new ApiException(ErrorCode.VERSION_CONFLICT);
        if (order.getStatus() != expected) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Không thể " + action + " khi đơn đang ở trạng thái " + order.getStatus());
        }
        DeliveryAttempt attempt = currentAttempt(order);
        if (action == OrderAction.DISPATCH) droneDispatch.requireFlyable(order); // vùng cấm: không cho cất cánh
        var result = transitions.transition(order, new TransitionCommand(action, actor,
                role, version, note, attempt.getId(), null));
        // Drone cất cánh khi đơn khởi hành, hạ cánh và cắm sạc khi đơn đến trạm nhận.
        if (action == OrderAction.DISPATCH) droneDispatch.onDispatched(order);
        else droneDispatch.onArrived(order);
        var entries = history.findByOrderIdOrderByOrderVersionAsc(orderId);
        var entry = entries.stream().filter(h -> h.getOrderVersion() == result.newVersion())
                .findFirst().orElseThrow();
        events.afterCommit(new OrderReviewedEvent(entry.getId(), orderId, order.getCustomerId(),
                order.getPickupStationId(), order.getDropoffStationId(), result.newVersion(),
                entry.getFromStatus(), entry.getToStatus(), action, result.event(),
                actor, role, entry.getReason(), entry.getOccurredAt()));
        return OrderDetail.from(order, packages.findByOrderId(orderId).orElse(null),
                entries.stream().map(StatusHistoryView::from).toList());
    }

    /** Điều kiện lọc đơn thuộc trạm được phân công ở đầu gửi (pickupEnd) hoặc đầu nhận. */
    private Specification<Order> atEnd(UUID actor, RoleName role, boolean pickupEnd) {
        var ids = stations.stationIdsFor(actor, role);
        String column = pickupEnd ? "pickupStationId" : "dropoffStationId";
        return (root, query, cb) -> ids.isEmpty() ? cb.disjunction() : root.get(column).in(ids);
    }

    /** Phải có đúng một lần giao ACTIVE, khớp hai trạm của đơn và khớp lần SCHEDULE gần nhất. */
    private DeliveryAttempt currentAttempt(Order order) {
        List<DeliveryAttempt> active = attempts.findByOrderIdOrderByAttemptNoAsc(order.getId()).stream()
                .filter(a -> a.getStatus() == AttemptStatus.ACTIVE).toList();
        if (active.size() != 1) throw invalidAttempt();
        DeliveryAttempt attempt = active.getFirst();
        var lastScheduled = history.findByOrderIdOrderByOrderVersionAsc(order.getId()).stream()
                .filter(h -> h.getAction() == OrderAction.SCHEDULE).reduce((a, b) -> b);
        if (!attempt.getPickupStationId().equals(order.getPickupStationId())
                || !attempt.getDropoffStationId().equals(order.getDropoffStationId())
                || lastScheduled.isEmpty() || !attempt.getId().equals(lastScheduled.get().getAttemptId())) {
            throw invalidAttempt();
        }
        return attempt;
    }

    /** Chuẩn hóa ghi chú: rỗng thì null, quá 500 ký tự thì báo lỗi. */
    private static String note(DeliveryProgressRequest request) {
        if (request == null || request.note() == null || request.note().isBlank()) return null;
        if (request.note().length() > 500) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Ghi chú tối đa 500 ký tự");
        }
        return request.note().strip();
    }

    /** Lỗi khi lần giao không còn hiệu lực hoặc không khớp lịch của đơn. */
    private static ApiException invalidAttempt() {
        return new ApiException(ErrorCode.INVALID_STATE_TRANSITION,
                "Lần giao không còn hiệu lực hoặc chưa khớp lịch của đơn. Hãy tải lại và kiểm tra với điều phối viên.");
    }
}

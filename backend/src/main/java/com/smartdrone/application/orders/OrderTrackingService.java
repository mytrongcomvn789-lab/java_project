package com.smartdrone.application.orders;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.smartdrone.application.airspace.AirspaceService;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.orders.dto.TrackingView;
import com.smartdrone.application.orders.scope.OrderScopeResolver;
import com.smartdrone.application.orders.scope.OrderSpecs;
import com.smartdrone.application.stations.StaffStationScope;
import com.smartdrone.application.scheduling.ScheduleProperties;
import com.smartdrone.domain.workflow.TransitionRules;
import com.smartdrone.domain.entity.DeliveryAttempt;
import com.smartdrone.domain.entity.DroneAssignment;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.OrderStatusHistory;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.AssignmentStatus;
import com.smartdrone.domain.enums.AttemptStatus;
import com.smartdrone.domain.enums.OrderAction;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.DeliveryAttemptRepository;
import com.smartdrone.infrastructure.persistence.DroneAssignmentRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.OrderStatusHistoryRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;

/**
 * 4.4: truy vấn timeline/theo dõi. Nguồn duy nhất của timeline là order_status_history (3.5):
 * không có bảng/nguồn trạng thái thứ hai. Phạm vi xem đơn giống 3.7 (GET /orders/{id}).
 */
@Service
@PreAuthorize("hasAnyRole('CUSTOMER','DISPATCHER','STATION_OPERATOR','LOGISTICS_MANAGER')")
public class OrderTrackingService {
    private final OrderRepository orders;
    private final OrderStatusHistoryRepository history;
    private final DeliveryAttemptRepository attempts;
    private final StationRepository stations;
    private final OrderScopeResolver scopes;
    private final StaffStationScope staffScope;
    private final Clock clock;
    private final ScheduleProperties props;
    private final DroneAssignmentRepository assignments;

    public OrderTrackingService(OrderRepository orders, OrderStatusHistoryRepository history,
            DeliveryAttemptRepository attempts, StationRepository stations, OrderScopeResolver scopes,
            StaffStationScope staffScope, Clock clock, ScheduleProperties props,
            DroneAssignmentRepository assignments) {
        this.assignments = assignments;
        this.props = props;
        this.orders = orders; this.history = history; this.attempts = attempts; this.stations = stations;
        this.scopes = scopes; this.staffScope = staffScope; this.clock = clock;
    }

    /**
     * Dữ liệu theo dõi đơn: vị trí drone theo giai đoạn, trạm hai đầu, lần giao hiện tại và dòng thời gian trạng thái.
     */
    @Transactional(readOnly = true)
    public TrackingView get(UUID actorId, RoleName role, UUID orderId) {
        var scope = scopes.resolve(actorId, role);
        Order order = orders.findOne(OrderSpecs.inScope(scope).and(OrderSpecs.hasId(orderId)))
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));

        List<DeliveryAttempt> all = attempts.findByOrderIdOrderByAttemptNoAsc(orderId);
        Map<UUID, Integer> attemptNos = new HashMap<>();
        all.forEach(a -> attemptNos.put(a.getId(), a.getAttemptNo()));
        var timeline = history.findByOrderIdOrderByOrderVersionAsc(orderId).stream()
                .map(h -> entry(h, attemptNos, role)).toList();

        DeliveryAttempt active = all.stream().filter(a -> a.getStatus() == AttemptStatus.ACTIVE)
                .reduce((a, b) -> b).orElse(null);

        Map<UUID, Station> byId = new HashMap<>();
        var stationIds = new java.util.HashSet<UUID>();
        if (order.getPickupStationId() != null) stationIds.add(order.getPickupStationId());
        if (order.getDropoffStationId() != null) stationIds.add(order.getDropoffStationId());
        stations.findAllById(stationIds)
                .forEach(s -> byId.put(s.getId(), s));

        return new TrackingView(order.getId(), order.getVersion(), order.getStatus(),
                order.getStatus().label(), order.getStatus().isTerminal(),
                active == null ? null : new TrackingView.Attempt(active.getId(), active.getAttemptNo(),
                        active.getSlotStart(), active.getSlotEnd()),
                point(order.getPickupStationId(), byId.get(order.getPickupStationId())),
                point(order.getDropoffStationId(), byId.get(order.getDropoffStationId())),
                new TrackingView.MapInfo("STATIONS_ONLY", false,
                        "Chưa có GPS drone thật: bản đồ chỉ hiển thị vị trí hai trạm."),
                TrackingView.Position.of(order.getStatus()), timeline, allowedActions(actorId, role, order, all.size()),
                all.stream().map(a -> new TrackingView.AttemptView(a.getId(), a.getAttemptNo(), a.getStatus(),
                        a.getSlotStart(), a.getSlotEnd(), a.getCreatedAt(), a.getReleasedAt())).toList(),
                props.maxAttempts(), Instant.now(clock), flightPath(order));
    }

    private AirspaceService airspace;

    @Autowired(required = false)
    public void setAirspace(AirspaceService airspace) { this.airspace = airspace; }

    /** Đường bay đã lưu của lần điều phối gần nhất; chưa cất cánh mà nay đi qua vùng cấm thì không trả. */
    private TrackingView.RoutePath flightPath(Order order) {
        var a = assignments.findByOrderIdIn(List.of(order.getId())).stream()
                .filter(x -> x.getStatus() != AssignmentStatus.CANCELLED && !x.routePoints().isEmpty()
                        && x.getPickupStationId().equals(order.getPickupStationId())
                        && x.getDropoffStationId().equals(order.getDropoffStationId()))
                .max(Comparator.comparing(DroneAssignment::getUpdatedAt)).orElse(null);
        if (a == null) return null;
        var path = a.routePoints();
        if (a.getStatus() == AssignmentStatus.ASSIGNED && airspace != null
                && airspace.activeNoFly().stream().anyMatch(w -> w.crossedByPath(path))) {
            return null;
        }
        return new TrackingView.RoutePath(path, a.getFlightKm());
    }

    /** Đổi một dòng lịch sử thành mốc thời gian; khách không thấy ghi chú nội bộ, chỉ thấy lý do từ chối/thất bại. */
    private static TrackingView.TimelineEntry entry(OrderStatusHistory h, Map<UUID, Integer> attemptNos, RoleName role) {
        // Ghi chú nội bộ của nhân viên không gửi cho khách; khách chỉ thấy lý do từ chối/thất bại.
        boolean showReason = role != RoleName.CUSTOMER || h.getAction() == OrderAction.REJECT || h.getAction() == OrderAction.FAIL;
        return new TrackingView.TimelineEntry(h.getId(), h.getOrderVersion(), h.getFromStatus(),
                h.getToStatus(), h.getToStatus().label(), h.getAction(), h.getActorRole(), h.getSource(),
                showReason ? h.getReason() : null, showReason ? h.getReasonCode() : null,
                h.getAttemptId(), h.getAttemptId() == null ? null : attemptNos.get(h.getAttemptId()),
                h.getOccurredAt());
    }

    /** Thiếu trạm hoặc toạ độ không hợp lệ (NaN, ngoài miền, hoặc đúng 0/0) → null, không đoán. */
    static TrackingView.StationPoint point(UUID id, Station s) {
        if (s == null) return new TrackingView.StationPoint(id, null, null, null, null);
        boolean valid = Double.isFinite(s.getLatitude()) && Double.isFinite(s.getLongitude())
                && Math.abs(s.getLatitude()) <= 90 && Math.abs(s.getLongitude()) <= 180
                && !(s.getLatitude() == 0 && s.getLongitude() == 0);
        return new TrackingView.StationPoint(id, s.getName(), valid ? s.getLatitude() : null,
                valid ? s.getLongitude() : null, s.getStatus());
    }

    /**
     * Gợi ý cho UI (server vẫn kiểm lại khi ghi).
     * Điều phối viên (đơn đã nằm trong phạm vi vì được nạp qua OrderSpecs.inScope): lấy từ bảng luật,
     * trừ giao lại khi đã hết số lần (4.8). Operator: DISPATCH/ARRIVE (4.4) và COMPLETE_RETURN ở trạm gửi (4.8).
     */
    private List<OrderAction> allowedActions(UUID actorId, RoleName role, Order order, int attemptCount) {
        if (role == RoleName.DISPATCHER) {
            // DISPATCH/ARRIVE của điều phối viên chỉ làm qua chuyến bay, không có nút từng đơn.
            return TransitionRules.allowedActions(order.getStatus(), RoleName.DISPATCHER).stream()
                    .filter(a -> a != OrderAction.DISPATCH && a != OrderAction.ARRIVE)
                    .filter(a -> !(a == OrderAction.SCHEDULE && order.getStatus() == OrderStatus.FAILED
                            && attemptCount >= props.maxAttempts()))
                    .toList();
        }
        if (role != RoleName.STATION_OPERATOR) return List.of();
        var mine = staffScope.stationIdsFor(actorId, RoleName.STATION_OPERATOR);
        if (order.getStatus() == OrderStatus.RETURNING && mine.contains(order.getPickupStationId())) {
            return List.of(OrderAction.COMPLETE_RETURN);
        }
        if (order.getStatus() == OrderStatus.PREPARING && mine.contains(order.getPickupStationId())) {
            return List.of(OrderAction.DISPATCH);
        }
        if (order.getStatus() == OrderStatus.IN_TRANSIT && mine.contains(order.getDropoffStationId())) {
            return List.of(OrderAction.ARRIVE);
        }
        return List.of();
    }
}

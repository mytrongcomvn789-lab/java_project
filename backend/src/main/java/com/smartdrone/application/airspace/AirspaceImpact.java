package com.smartdrone.application.airspace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import com.smartdrone.application.airspace.WardBoundaryCatalog.Ward;
import com.smartdrone.application.airspace.dto.AffectedOrder;
import com.smartdrone.application.airspace.dto.RoutePlan;
import com.smartdrone.domain.entity.DroneAssignment;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.AssignmentStatus;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.infrastructure.persistence.DroneAssignmentRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;

/**
 * Tìm các đơn chưa kết thúc bị ảnh hưởng nếu cấm bay thêm một số phường. Chỉ đọc: không hủy, không đổi đơn.
 * Đơn bị ảnh hưởng khi: một trạm nằm trong phường vừa cấm; hoặc không còn đường bay hợp lệ; hoặc đường bay
 * đang dùng (đơn đang bay hoặc đã phân công drone) đi qua phường vừa cấm.
 */
@Component
public class AirspaceImpact {
    /** Đơn đã duyệt trở đi và còn phải bay. PENDING được kiểm tra lúc duyệt; AWAITING_PICKUP đã tới nơi. */
    static final Set<OrderStatus> OPEN = EnumSet.of(OrderStatus.APPROVED, OrderStatus.SCHEDULED,
            OrderStatus.PREPARING, OrderStatus.IN_TRANSIT, OrderStatus.FAILED);

    private final OrderRepository orders;
    private final StationRepository stations;
    private final DroneAssignmentRepository assignments;

    public AirspaceImpact(OrderRepository orders, StationRepository stations, DroneAssignmentRepository assignments) {
        this.orders = orders;
        this.stations = stations;
        this.assignments = assignments;
    }

    /** Đơn chưa kết thúc đã có đủ hai trạm. */
    List<Order> openOrders() {
        return orders.findAll((root, q, cb) -> cb.and(root.get("status").in(OPEN),
                cb.isNotNull(root.get("pickupStationId")), cb.isNotNull(root.get("dropoffStationId"))));
    }

    /**
     * @param current các phường đang cấm
     * @param added   các phường sắp cấm thêm (chưa nằm trong current)
     */
    List<AffectedOrder> find(AirspaceService airspace, List<Ward> current, List<Ward> added) {
        if (added.isEmpty()) return List.of();
        var open = openOrders();
        if (open.isEmpty()) return List.of();
        var byId = stations.findAll().stream().collect(Collectors.toMap(Station::getId, Function.identity()));
        Map<UUID, DroneAssignment> assigned = assignments.findByOrderIdIn(open.stream().map(Order::getId).toList())
                .stream().filter(DroneAssignment::isActive)
                .collect(Collectors.toMap(DroneAssignment::getOrderId, Function.identity(), (a, b) -> b));
        var before = airspace.finder(current);
        var after = airspace.finder(Stream.concat(current.stream(), added.stream()).toList());
        var cacheBefore = new HashMap<String, RoutePlan>();
        var cacheAfter = new HashMap<String, RoutePlan>();

        var out = new ArrayList<AffectedOrder>();
        for (Order o : open) {
            Station p = byId.get(o.getPickupStationId()), d = byId.get(o.getDropoffStationId());
            if (p == null || d == null) continue;
            String reason = insideReason(added, p, d);
            if (reason == null) {
                String pair = p.getId() + ">" + d.getId();
                RoutePlan was = cacheBefore.computeIfAbsent(pair, k -> before.apply(p, d));
                if (was.blocked()) continue; // đã không bay được từ trước, không phải do lần đổi này
                var a = assigned.get(o.getId());
                List<double[]> path = a != null && !a.routePoints().isEmpty() ? a.routePoints() : was.waypoints();
                var crossed = added.stream().filter(w -> w.crossedByPath(path)).findFirst().orElse(null);
                if (crossed == null) continue;
                RoutePlan next = cacheAfter.computeIfAbsent(pair, k -> after.apply(p, d));
                boolean flying = o.getStatus() == OrderStatus.IN_TRANSIT
                        || (a != null && a.getStatus() == AssignmentStatus.IN_FLIGHT);
                if (next.blocked()) {
                    reason = "Không còn đường bay hợp lệ: " + next.reason();
                } else if (flying) {
                    reason = "Drone đang bay theo đường đi qua " + crossed.name();
                } else if (a != null) {
                    reason = "Đường bay đã điều phối đi qua " + crossed.name();
                } else {
                    continue; // chưa điều phối và vẫn bay vòng được: tính đường mới lúc điều phối
                }
            }
            out.add(new AffectedOrder(o.getId(), o.getStatus().name(), o.getStatus().label(), p.getId(), p.getName(),
                    d.getId(), d.getName(), reason));
        }
        out.sort(Comparator.comparing(AffectedOrder::pickupStationName).thenComparing(AffectedOrder::orderId));
        return out;
    }

    private static String insideReason(List<Ward> added, Station p, Station d) {
        for (Ward w : added) {
            if (AirspaceService.hasCoordinates(p) && w.contains(p.getLatitude(), p.getLongitude())) {
                return "Trạm gửi " + p.getName() + " nằm trong " + w.name();
            }
            if (AirspaceService.hasCoordinates(d) && w.contains(d.getLatitude(), d.getLongitude())) {
                return "Trạm nhận " + d.getName() + " nằm trong " + w.name();
            }
        }
        return null;
    }
}

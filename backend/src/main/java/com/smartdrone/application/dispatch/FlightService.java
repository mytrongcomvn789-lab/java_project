package com.smartdrone.application.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.dispatch.dto.FlightView;
import com.smartdrone.application.orders.OrderDeliveryProgressService;
import com.smartdrone.application.stations.StaffStationScope;
import com.smartdrone.domain.entity.Drone;
import com.smartdrone.domain.entity.DroneAssignment;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.OrderPackage;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.AssignmentStatus;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.DroneAssignmentRepository;
import com.smartdrone.infrastructure.persistence.DroneRepository;
import com.smartdrone.infrastructure.persistence.OrderPackageRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;

/**
 * Chuyến bay (nhiều đơn dùng chung một drone): nhân viên trạm xác nhận khởi hành và đến nơi cho cả chuyến bằng một thao tác.
 * Mỗi đơn vẫn đi qua đúng state machine (DISPATCH / ARRIVE) trong cùng một giao dịch: hoặc cả chuyến cùng chuyển, hoặc không đơn nào.
 */
@Service
public class FlightService {
    public static final String SOURCE = DroneDispatchService.SOURCE;
    private static final Set<AssignmentStatus> ACTIVE = EnumSet.of(AssignmentStatus.ASSIGNED, AssignmentStatus.IN_FLIGHT);

    private final DroneAssignmentRepository assignments;
    private final OrderRepository orders;
    private final OrderPackageRepository packages;
    private final DroneRepository drones;
    private final StationRepository stations;
    private final StaffStationScope staffScope;
    private final OrderDeliveryProgressService progress;
    private final DispatchProperties props;
    private final Clock clock;
    private final DroneDispatchService dispatch;

    public FlightService(DroneAssignmentRepository assignments, OrderRepository orders, OrderPackageRepository packages,
            DroneRepository drones, StationRepository stations, StaffStationScope staffScope,
            OrderDeliveryProgressService progress, DispatchProperties props, Clock clock, DroneDispatchService dispatch) {
        this.dispatch = dispatch;
        this.assignments = assignments;
        this.orders = orders;
        this.packages = packages;
        this.drones = drones;
        this.stations = stations;
        this.staffScope = staffScope;
        this.progress = progress;
        this.props = props;
        this.clock = clock;
    }

    /** Các chuyến đang chờ khởi hành hoặc đang bay có đầu gửi hoặc đầu nhận thuộc trạm của người xem. */
    @Transactional(readOnly = true)
    public List<FlightView> list(UUID actor, RoleName role) {
        var ids = staffScope.stationIdsFor(actor, role);
        if (ids.isEmpty()) return List.of();
        var groups = new LinkedHashMap<UUID, List<DroneAssignment>>();
        assignments.findByStatusIn(ACTIVE).stream()
                .sorted(Comparator.comparing(DroneAssignment::getCreatedAt))
                .forEach(a -> groups.computeIfAbsent(a.flightKey(), k -> new ArrayList<>()).add(a));
        Instant now = Instant.now(clock);
        return groups.entrySet().stream()
                .filter(e -> {
                    var head = e.getValue().getFirst();
                    return ids.contains(head.getPickupStationId()) || ids.contains(head.getDropoffStationId());
                })
                .map(e -> view(e.getKey(), e.getValue(), role, ids, now))
                .toList();
    }

    /** Xác nhận khởi hành cả chuyến: mọi đơn đang chờ lên drone cùng chuyển sang IN_TRANSIT, drone cất cánh. */
    @Transactional
    public FlightView depart(UUID actor, RoleName role, UUID flightId) {
        requireStaff(role);
        var ids = staffScope.stationIdsFor(actor, role);
        var members = members(flightId);
        if (members.isEmpty() || !ids.contains(members.getFirst().getPickupStationId())) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND); // ngoài trạm gửi của người này: không lộ chuyến
        }
        Instant now = Instant.now(clock);
        var waiting = members.stream().filter(a -> a.getStatus() == AssignmentStatus.ASSIGNED).toList();
        if (waiting.isEmpty()) throw new ApiException(ErrorCode.REQUEST_ERROR, "Chuyến này không còn đơn nào chờ khởi hành");
        var byId = ordersOf(members);
        var head = byId.get(waiting.getFirst().getOrderId());
        if (head != null) dispatch.requireFlyable(head);
        String block = departBlock(waiting, byId, now);
        if (block != null) throw new ApiException(ErrorCode.REQUEST_ERROR, block);
        waiting.stream().map(a -> byId.get(a.getOrderId())).sorted(Comparator.comparing(Order::getCreatedAt))
                .forEach(o -> progress.dispatchAs(actor, role, o.getId(), o.getVersion(), null));
        return view(flightId, members(flightId), role, ids, now);
    }

    /** Xác nhận cả chuyến đã đến trạm nhận: mọi đơn đang bay chuyển sang AWAITING_PICKUP, drone hạ cánh và cắm sạc. */
    @Transactional
    public FlightView arrive(UUID actor, RoleName role, UUID flightId) {
        requireStaff(role);
        var ids = staffScope.stationIdsFor(actor, role);
        var members = members(flightId);
        if (members.isEmpty() || !ids.contains(members.getFirst().getDropoffStationId())) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        var byId = ordersOf(members);
        var flying = members.stream().filter(a -> a.getStatus() == AssignmentStatus.IN_FLIGHT)
                .map(a -> byId.get(a.getOrderId())).filter(o -> o != null && o.getStatus() == OrderStatus.IN_TRANSIT)
                .sorted(Comparator.comparing(Order::getCreatedAt)).toList();
        if (flying.isEmpty()) throw new ApiException(ErrorCode.REQUEST_ERROR, "Chuyến này chưa có đơn nào đang bay");
        flying.forEach(o -> progress.arriveAs(actor, role, o.getId(), o.getVersion(), null));
        return view(flightId, members(flightId), role, ids, Instant.now(clock));
    }

    // ---------------------------------------------------------------- nội bộ

    /** Chỉ nhân viên trạm hoặc điều phối viên (trong trạm được phân công) thao tác được trên chuyến. */
    private static boolean canAct(RoleName role) {
        return role == RoleName.STATION_OPERATOR || role == RoleName.DISPATCHER;
    }

    /** Chặn nếu không phải nhân viên trạm hoặc điều phối viên. */
    private static void requireStaff(RoleName role) {
        if (!canAct(role)) throw new ApiException(ErrorCode.FORBIDDEN);
    }

    /** Chuyến theo flightId; dữ liệu cũ chưa có flightId thì flightId chính là id của phân công. */
    private List<DroneAssignment> members(UUID flightId) {
        var list = assignments.findByFlightId(flightId);
        if (!list.isEmpty()) return list;
        return assignments.findById(flightId).filter(a -> a.getFlightId() == null).map(List::of).orElse(List.of());
    }

    /** Map id đơn → đơn của các thành viên trong chuyến. */
    private Map<UUID, Order> ordersOf(List<DroneAssignment> members) {
        return orders.findAllById(members.stream().map(DroneAssignment::getOrderId).toList()).stream()
                .collect(Collectors.toMap(Order::getId, Function.identity()));
    }

    /** Lý do chưa cho khởi hành (null nếu được). */
    private String departBlock(List<DroneAssignment> waiting, Map<UUID, Order> byId, Instant now) {
        for (var a : waiting) {
            var o = byId.get(a.getOrderId());
            if (o == null || o.getStatus() != OrderStatus.PREPARING) {
                return "Có đơn trong chuyến không còn ở trạng thái đang chuẩn bị; hãy chờ hệ thống xếp lại chuyến";
            }
        }
        String banned = dispatch.blockedReason(byId.get(waiting.getFirst().getOrderId()));
        if (banned != null) return banned;
        Instant departure = waiting.getFirst().getPlannedDepartureAt();
        if (departure.isAfter(now)) {
            long minutes = (Duration.between(now, departure).getSeconds() + 59) / 60;
            return "Drone chưa sẵn sàng khởi hành, còn khoảng " + minutes + " phút";
        }
        return null;
    }

    /**
     * Dựng thông tin chuyến: các đơn, tổng khối lượng, drone, hai trạm, giờ đi/đến và có được bấm khởi hành/đến nơi
     * không.
     */
    private FlightView view(UUID flightId, List<DroneAssignment> members, RoleName role, Set<UUID> ids, Instant now) {
        var head = members.getFirst();
        var byId = ordersOf(members);
        var weights = packages.findByOrderIdIn(byId.keySet()).stream().collect(
                Collectors.toMap(OrderPackage::getOrderId, OrderPackage::getWeightGrams, (x, y) -> x));
        var items = members.stream().map(a -> {
            var o = byId.get(a.getOrderId());
            return new FlightView.Item(a.getOrderId(), o == null ? "?" : o.getStatus().name(), weights.get(a.getOrderId()));
        }).toList();
        int total = items.stream().mapToInt(i -> i.weightGrams() == null ? props.maxPayloadGrams() : i.weightGrams()).sum();
        var names = stations.findAllById(Set.of(head.getPickupStationId(), head.getDropoffStationId())).stream()
                .collect(Collectors.toMap(Station::getId, Station::getName));
        String drone = drones.findById(head.getDroneId()).map(Drone::getCode).orElse(null);

        boolean anyWaiting = members.stream().anyMatch(a -> a.getStatus() == AssignmentStatus.ASSIGNED);
        boolean anyFlying = members.stream().anyMatch(a -> a.getStatus() == AssignmentStatus.IN_FLIGHT);
        String status = anyWaiting ? "ASSIGNED" : anyFlying ? "IN_FLIGHT"
                : members.stream().allMatch(a -> a.getStatus() == AssignmentStatus.CANCELLED) ? "CANCELLED" : "COMPLETED";
        boolean operator = canAct(role);

        boolean canDepart = false;
        String blockReason = null;
        if (operator && anyWaiting && ids.contains(head.getPickupStationId())) {
            var waiting = members.stream().filter(a -> a.getStatus() == AssignmentStatus.ASSIGNED).toList();
            blockReason = departBlock(waiting, byId, now);
            canDepart = blockReason == null;
        }
        boolean canArrive = operator && anyFlying && ids.contains(head.getDropoffStationId())
                && members.stream().anyMatch(a -> a.getStatus() == AssignmentStatus.IN_FLIGHT
                        && byId.get(a.getOrderId()) != null && byId.get(a.getOrderId()).getStatus() == OrderStatus.IN_TRANSIT);
        boolean flyingNow = !anyWaiting;
        return new FlightView(flightId, status, drone, names.get(head.getPickupStationId()),
                names.get(head.getDropoffStationId()), items, total, props.maxPayloadGrams(),
                head.getPlannedDepartureAt(), head.getPlannedArrivalAt(), flyingNow ? 0 : head.getWaitMinutes(),
                flyingNow ? DispatchPlanner.WAIT_NONE : head.getWaitReason(), canDepart, canArrive, blockReason,
                SOURCE, now);
    }
}

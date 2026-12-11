package com.smartdrone.application.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.airspace.AirspaceService;
import com.smartdrone.application.airspace.dto.RoutePlan;
import com.smartdrone.application.charging.ChargingRules;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.dispatch.DispatchPlanner.DestinationDevice;
import com.smartdrone.application.dispatch.DispatchPlanner.DroneCandidate;
import com.smartdrone.application.dispatch.DispatchPlanner.Geo;
import com.smartdrone.application.dispatch.DispatchPlanner.Outcome;
import com.smartdrone.application.dispatch.DispatchPlanner.Plan;
import com.smartdrone.application.dispatch.dto.DispatchBoardView;
import com.smartdrone.application.dispatch.dto.DispatchView;
import com.smartdrone.application.eta.EtaProperties;
import com.smartdrone.application.eta.GeoDistance;
import com.smartdrone.application.orders.scope.OrderScopeResolver;
import com.smartdrone.application.orders.scope.OrderSpecs;
import com.smartdrone.application.stations.StaffStationScope;
import com.smartdrone.domain.entity.ChargingDevice;
import com.smartdrone.domain.entity.Drone;
import com.smartdrone.domain.entity.DroneAssignment;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.OrderPackage;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.AssignmentStatus;
import com.smartdrone.domain.enums.ChargerState;
import com.smartdrone.domain.enums.DroneStatus;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.ChargingDeviceRepository;
import com.smartdrone.infrastructure.persistence.DroneAssignmentRepository;
import com.smartdrone.infrastructure.persistence.DroneRepository;
import com.smartdrone.infrastructure.persistence.OrderPackageRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;

/**
 * Điều phối drone tự động: chọn drone (ưu tiên trạm gửi, rồi trạm gần nhất), đặt trước thiết bị sạc ở trạm đích,
 * tính thời gian chờ. Gắn vào luồng đơn bằng ba mốc: nhận kiện (PREPARING) → phân công, khởi hành → cất cánh,
 * đến trạm → hạ cánh và cắm sạc. Nếu hệ thống chưa có drone nào thì mọi hook không làm gì (giữ nguyên luồng cũ).
 */
@Service
public class DroneDispatchService {
    private static final Logger log = LoggerFactory.getLogger(DroneDispatchService.class);
    public static final String SOURCE = "FORMULA";
    private static final Set<AssignmentStatus> ACTIVE = EnumSet.of(AssignmentStatus.ASSIGNED, AssignmentStatus.IN_FLIGHT);
    private static final Set<OrderStatus> PLANNABLE = EnumSet.of(OrderStatus.SCHEDULED, OrderStatus.PREPARING);

    private final DroneRepository drones;
    private final ChargingDeviceRepository devices;
    private final DroneAssignmentRepository assignments;
    private final OrderRepository orders;
    private final OrderPackageRepository packages;
    private final DispatchProperties props;
    private final StationRepository stations;
    private final OrderScopeResolver scopes;
    private final StaffStationScope staffScope;
    private final EtaProperties eta;
    private final AuditService audit;
    private final Clock clock;

    public DroneDispatchService(DroneRepository drones, ChargingDeviceRepository devices,
            DroneAssignmentRepository assignments, OrderRepository orders, OrderPackageRepository packages,
            DispatchProperties props, StationRepository stations, OrderScopeResolver scopes,
            StaffStationScope staffScope, EtaProperties eta, AuditService audit, Clock clock) {
        this.drones = drones;
        this.devices = devices;
        this.assignments = assignments;
        this.orders = orders;
        this.packages = packages;
        this.props = props;
        this.stations = stations;
        this.scopes = scopes;
        this.staffScope = staffScope;
        this.eta = eta;
        this.audit = audit;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- đọc

    @Transactional(readOnly = true)
    public DispatchView view(UUID actorId, RoleName role, UUID orderId) {
        var scope = scopes.resolve(actorId, role);
        Order order = orders.findOne(OrderSpecs.inScope(scope).and(OrderSpecs.hasId(orderId)))
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        return viewOf(order, role != RoleName.CUSTOMER, Instant.now(clock), stationNames(List.of(order)));
    }

    /** Bảng điều phối: đội drone kèm pin và vị trí, cùng các đơn đang chờ hoặc đang bay của trạm được phân công. */
    @Transactional(readOnly = true)
    public DispatchBoardView board(UUID actorId, RoleName role) {
        Instant now = Instant.now(clock);
        var ids = staffScope.stationIdsFor(actorId, role);
        var all = new ArrayList<Order>();
        if (!ids.isEmpty()) {
            all.addAll(orders.findAll((root, q, cb) -> cb.and(
                    root.get("status").in(OrderStatus.SCHEDULED, OrderStatus.PREPARING, OrderStatus.IN_TRANSIT),
                    cb.or(root.get("pickupStationId").in(ids), root.get("dropoffStationId").in(ids)))));
        }
        var names = stationNames(all);
        var rows = all.stream()
                .sorted(java.util.Comparator.comparing(Order::getCreatedAt))
                .map(o -> new DispatchBoardView.Row(o.getId(), o.getStatus().name(),
                        names.getOrDefault(o.getPickupStationId(), "?"), names.getOrDefault(o.getDropoffStationId(), "?"),
                        viewOf(o, true, now, names)))
                .toList();

        var stationById = stations.findAll().stream().collect(Collectors.toMap(Station::getId, Station::getName));
        var fleet = drones.findAll().stream()
                .sorted(java.util.Comparator.comparing(Drone::getCode))
                .map(d -> new DispatchBoardView.FleetDrone(d.getId(), d.getCode(), d.getStatus().name(),
                        currentBattery(d, now), d.getStationId() == null ? null : stationById.get(d.getStationId())))
                .toList();
        return new DispatchBoardView(fleet, rows, SOURCE, now);
    }

    // ---------------------------------------------------------------- ghi (người dùng)

    /** Phân công (hoặc tính lại) drone cho đơn đang ở trạm gửi. Nhân viên trạm gửi của đơn mới được làm. */
    @Transactional
    public DispatchView assignManually(UUID actorId, UUID orderId) {
        var ids = staffScope.stationIdsFor(actorId, RoleName.STATION_OPERATOR);
        Order order = orders.findOne(OrderSpecs.hasId(orderId)).filter(o -> ids.contains(o.getPickupStationId()))
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        if (order.getStatus() != OrderStatus.PREPARING) {
            throw new ApiException(ErrorCode.REQUEST_ERROR, "Chỉ điều phối drone cho đơn đã nhận kiện tại trạm gửi");
        }
        Instant now = Instant.now(clock);
        requireFlyable(order);
        // Điều phối thủ công là đơn gấp: đi ngay, không chờ ghép (vẫn ghép được với đơn cùng tuyến đang có sẵn).
        dispatchRoute(order.getPickupStationId(), order.getDropoffStationId(), now, Set.of(order.getId()));
        Optional<DroneAssignment> saved = assignments.findFirstByOrderIdAndStatusIn(order.getId(), ACTIVE);
        saved.ifPresent(a -> audit.record(actorId, "DRONE_ASSIGNED", "ORDER", orderId.toString(),
                "Điều phối drone cho đơn (chờ " + a.getWaitMinutes() + " phút)"));
        return viewOf(order, true, now, stationNames(List.of(order)));
    }

    // ---------------------------------------------------------------- hook vào luồng đơn

    /** Sau khi trạm gửi nhận kiện (đơn sang PREPARING): tự phân công nếu có drone. Không bao giờ làm hỏng luồng đơn. */
    @Transactional
    public void onReceived(Order order) {
        if (drones.count() == 0) return;
        try {
            dispatchRoute(order.getPickupStationId(), order.getDropoffStationId(), Instant.now(clock), Set.of());
        } catch (RuntimeException e) {
            log.warn("Không tự phân công được drone cho đơn {}: {}", order.getId(), e.toString());
        }
    }

    /** Đơn khởi hành: drone đã phân công cất cánh, nhả thiết bị sạc đang cắm. */
    @Transactional
    public void onDispatched(Order order) {
        var assignment = assignments.findFirstByOrderIdAndStatusIn(order.getId(), EnumSet.of(AssignmentStatus.ASSIGNED));
        if (assignment.isEmpty()) return;
        Instant now = Instant.now(clock);
        var a = assignment.get();
        // Vùng cấm có thể đã đổi từ lúc phân công: lưu đúng đường bay lúc cất cánh.
        if (airspace != null) {
            var route = airspace.plan(order.getPickupStationId(), order.getDropoffStationId());
            if (!route.blocked()) a.route(route.waypoints(), route.km());
        }
        var drone = drones.findById(a.getDroneId()).orElse(null);
        if (drone == null) return;
        if (drone.getStatus() == DroneStatus.IN_FLIGHT) { // đơn ghép cùng chuyến: drone đã cất cánh cùng đơn trước
            a.markInFlight(now);
            return;
        }
        int battery = currentBattery(drone, now);
        devices.findByDroneId(drone.getId()).ifPresent(ChargingDevice::unplug);
        drone.takeOff(battery);
        a.markInFlight(now);
    }

    /** Đơn đến trạm nhận: drone hạ cánh, cắm vào thiết bị đã đặt trước (hoặc thiết bị trống khác, hoặc đỗ chờ). */
    @Transactional
    public void onArrived(Order order) {
        var assignment = assignments.findFirstByOrderIdAndStatusIn(order.getId(), EnumSet.of(AssignmentStatus.IN_FLIGHT));
        if (assignment.isEmpty()) return;
        Instant now = Instant.now(clock);
        var a = assignment.get();
        var drone = drones.findById(a.getDroneId()).orElse(null);
        if (drone == null) return;
        if (drone.getStatus() != DroneStatus.IN_FLIGHT) { // đơn ghép cùng chuyến: drone đã hạ cánh cùng đơn trước
            a.complete(now);
            return;
        }
        int landed = Math.max(0, drone.getBatteryPercent() - a.getConsumptionPercent());
        var atStation = devices.findByStationIdOrderByCode(order.getDropoffStationId());
        Optional<ChargingDevice> target = atStation.stream()
                .filter(d -> d.getId().equals(a.getReservedChargerId()) && isFree(d, now)).findFirst()
                .or(() -> atStation.stream().filter(d -> isFree(d, now)).findFirst());
        drone.land(order.getDropoffStationId(), landed);
        target.ifPresent(d -> {
            d.plug(drone.getId(), landed, now, 100);
            drone.startCharging();
        });
        a.complete(now);
    }

    // ---------------------------------------------------------------- tự động (định kỳ)

    /**
     * Gom và gán drone cho các đơn PREPARING theo từng tuyến, tính lại kế hoạch của chuyến đã gán,
     * hủy kế hoạch của đơn không còn chờ.
     */
    @Transactional
    public void sweep() {
        if (drones.count() == 0) return;
        Instant now = Instant.now(clock);
        for (var a : assignments.findByStatusIn(EnumSet.of(AssignmentStatus.ASSIGNED))) {
            var order = orders.findById(a.getOrderId()).orElse(null);
            if (order == null || order.getStatus() != OrderStatus.PREPARING) a.cancel(now);
        }
        assignments.flush();
        var waiting = orders.findAll((root, q, cb) -> cb.equal(root.get("status"), OrderStatus.PREPARING));
        var routes = new java.util.LinkedHashSet<List<UUID>>();
        waiting.forEach(o -> routes.add(List.of(o.getPickupStationId(), o.getDropoffStationId())));
        for (var route : routes) {
            try {
                dispatchRoute(route.get(0), route.get(1), now, Set.of());
            } catch (RuntimeException e) {
                log.warn("Sweep điều phối lỗi với tuyến {} -> {}: {}", route.get(0), route.get(1), e.toString());
            }
        }
    }

    // ---------------------------------------------------------------- nội bộ

    /**
     * Ghép và phân công cho các đơn PREPARING cùng một tuyến (cùng trạm gửi và trạm nhận):
     *  1. Chuyến đã gán nhưng drone đã bay đi cùng đơn khác thì hủy, đơn đó được xếp lại.
     *  2. Đơn chưa có chuyến được "đi nhờ" ngay vào chuyến đã gán còn đủ tải (không phải chờ).
     *  3. Đơn còn lại được xếp thành các chuyến (BatchPlanner); chuyến nào đến hạn (đủ cửa sổ chờ, đủ tải
     *     hoặc có đơn gấp trong forceDue) thì chọn drone, chuyến chưa đến hạn thì chờ thêm đơn.
     *  4. Tính lại kế hoạch của mọi chuyến đã gán. Đơn đã cất cánh được giữ nguyên.
     */
    private void dispatchRoute(UUID pickupId, UUID dropoffId, Instant now, Set<UUID> forceDue) {
        var waiting = orders.findAll((root, q, cb) -> cb.and(cb.equal(root.get("status"), OrderStatus.PREPARING),
                cb.equal(root.get("pickupStationId"), pickupId), cb.equal(root.get("dropoffStationId"), dropoffId)));
        if (waiting.isEmpty()) return;
        int max = props.maxPayloadGrams();
        Map<UUID, Order> byId = waiting.stream().collect(Collectors.toMap(Order::getId, Function.identity()));
        Map<UUID, Integer> weights = weightsOf(byId.keySet());

        // Nhóm các đơn đã gán (chưa bay) theo chuyến (flightId).
        var flights = new java.util.LinkedHashMap<UUID, List<DroneAssignment>>();
        var assigned = new java.util.HashSet<UUID>();
        for (var a : assignments.findByOrderIdIn(byId.keySet())) {
            if (!a.isActive()) continue;
            assigned.add(a.getOrderId());
            if (a.getStatus() == AssignmentStatus.ASSIGNED) {
                flights.computeIfAbsent(a.flightKey(), k -> new ArrayList<>()).add(a);
            }
        }
        for (var it = flights.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            var drone = drones.findById(e.getValue().getFirst().getDroneId()).orElse(null);
            if (drone == null || drone.getStatus() == DroneStatus.IN_FLIGHT) { // drone đã bay đi, đơn này bị bỏ lại
                e.getValue().forEach(a -> { a.cancel(now); assigned.remove(a.getOrderId()); });
                it.remove();
            }
        }
        var members = new java.util.LinkedHashMap<UUID, List<Order>>();
        var used = new HashMap<UUID, Integer>();
        flights.forEach((droneId, list) -> {
            members.put(droneId, new ArrayList<>(list.stream().map(a -> byId.get(a.getOrderId())).toList()));
            used.put(droneId, list.stream().mapToInt(a -> weightOrMax(weights, a.getOrderId())).sum());
        });

        var free = waiting.stream().filter(o -> !assigned.contains(o.getId()))
                .sorted(java.util.Comparator.comparing((Order o) -> weightOrMax(weights, o.getId())).reversed()
                        .thenComparing(Order::getUpdatedAt)).toList();
        var unplaced = new ArrayList<Order>();
        for (Order o : free) {
            Integer w = weights.get(o.getId());
            UUID best = null;
            if (w != null && w < max) {
                for (var e : members.keySet()) {
                    int left = max - used.get(e) - w;
                    if (left >= 0 && (best == null || left < max - used.get(best) - w)) best = e;
                }
            }
            if (best == null) { unplaced.add(o); continue; }
            members.get(best).add(o);
            used.merge(best, w, Integer::sum);
        }

        var loads = unplaced.stream().map(o -> new BatchPlanner.Load(o.getId(), weights.get(o.getId()), o.getUpdatedAt())).toList();
        var newFlights = new ArrayList<List<Order>>();
        for (var f : BatchPlanner.pack(loads, max, Duration.ofMinutes(props.batchWindowMinutes()), now, forceDue)) {
            if (f.due()) newFlights.add(f.loads().stream().map(l -> byId.get(l.orderId())).toList());
        }

        var existingByOrder = new HashMap<UUID, DroneAssignment>();
        flights.values().forEach(list -> list.forEach(a -> existingByOrder.put(a.getOrderId(), a)));
        for (var list : members.values()) planFlight(list, existingByOrder, now);
        for (var list : newFlights) planFlight(list, existingByOrder, now);
    }

    /** Chọn drone cho cả chuyến và ghi cùng một kế hoạch cho mọi đơn trong chuyến. Không gán được thì hủy kế hoạch cũ. */
    private void planFlight(List<Order> flight, Map<UUID, DroneAssignment> existing, Instant now) {
        if (flight.isEmpty()) return;
        Order head = flight.getFirst();
        Set<UUID> except = flight.stream().map(o -> existing.get(o.getId())).filter(java.util.Objects::nonNull)
                .map(DroneAssignment::getId).collect(Collectors.toSet());
        Computed computed = computePlan(head, now, except);
        Plan plan = computed == null ? null : computed.plan();
        if (plan == null || !plan.assignable()) { // gồm cả trường hợp vùng cấm: không giao drone
            flight.forEach(o -> { var a = existing.get(o.getId()); if (a != null) a.cancel(now); });
            return;
        }
        UUID flightId = flight.stream().map(o -> existing.get(o.getId())).filter(java.util.Objects::nonNull)
                .map(DroneAssignment::getFlightId).filter(java.util.Objects::nonNull).findFirst()
                .orElseGet(UUID::randomUUID);
        for (Order o : flight) {
            var a = existing.get(o.getId());
            if (a == null) a = new DroneAssignment(o.getId(), o.getPickupStationId(), o.getDropoffStationId(), now);
            a.applyPlan(plan.drone().droneId(), plan.drone().stationId(), plan.chargerId(), plan.repositionKm(),
                    plan.flightKm(), plan.consumptionPercent(), plan.batteryAtDeparture(), plan.departureAt(),
                    plan.arrivalAt(), plan.waitMinutes(), plan.waitReason(), now);
            a.joinFlight(flightId);
            if (computed.route() != null) a.route(computed.route().waypoints(), computed.route().km());
            assignments.save(a);
        }
    }

    /** Khối lượng kiện (gram) của từng đơn. */
    private Map<UUID, Integer> weightsOf(Collection<UUID> orderIds) {
        return packages.findByOrderIdIn(orderIds).stream().collect(
                Collectors.toMap(OrderPackage::getOrderId, OrderPackage::getWeightGrams, (x, y) -> x));
    }

    /** Đơn chưa biết khối lượng được coi là đầy tải: không ghép với ai. */
    private int weightOrMax(Map<UUID, Integer> weights, UUID orderId) {
        return weights.getOrDefault(orderId, props.maxPayloadGrams());
    }

    /** Đường bay né vùng cấm: thời gian bay và pin tính theo đường vòng, bị chặn thì không giao drone. */
    private AirspaceService airspace;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAirspace(AirspaceService airspace) { this.airspace = airspace; }

    /** Lý do đơn không bay được (vùng cấm, trạm chưa có tọa độ); null nếu bay được hoặc hệ thống chưa dùng drone. */
    String blockedReason(Order order) {
        if (airspace == null || drones.count() == 0) return null;
        var route = airspace.plan(order.getPickupStationId(), order.getDropoffStationId());
        return route.blocked() ? route.reason() : null;
    }

    /** Ném NO_FLY_ZONE nếu không được giao drone cho đơn này (đơn giữ nguyên, nhân viên đổi trạm). */
    public void requireFlyable(Order order) {
        String reason = blockedReason(order);
        if (reason != null) throw new ApiException(ErrorCode.NO_FLY_ZONE, reason);
    }

    /** Kế hoạch dự kiến; plan = null khi bị chặn (blocked nói lý do). route = đường bay trạm gửi → trạm nhận. */
    private record Computed(Plan plan, String blocked, RoutePlan route) { }

    /** null nếu trạm chưa có tọa độ hợp lệ (không tính được khoảng cách). exceptAssignments: kế hoạch của chính chuyến này không chiếm chỗ. */
    private Computed computePlan(Order order, Instant now, Set<UUID> exceptAssignments) {
        var byId = stations.findAllById(java.util.Set.of(order.getPickupStationId(), order.getDropoffStationId())).stream()
                .collect(Collectors.toMap(Station::getId, Function.identity()));
        Station pickup = byId.get(order.getPickupStationId());
        Station dropoff = byId.get(order.getDropoffStationId());
        if (pickup == null || dropoff == null || !GeoDistance.isValid(pickup.getLatitude(), pickup.getLongitude())
                || !GeoDistance.isValid(dropoff.getLatitude(), dropoff.getLongitude())) {
            return null;
        }
        RoutePlan route = airspace == null ? null
                : airspace.plan(order.getPickupStationId(), order.getDropoffStationId());
        if (route != null && route.blocked()) return new Computed(null, route.reason(), route);
        var active = assignments.findByStatusIn(ACTIVE).stream()
                .filter(a -> !exceptAssignments.contains(a.getId())).toList();
        Set<UUID> busyDrones = active.stream().map(DroneAssignment::getDroneId).collect(Collectors.toSet());
        Set<UUID> reservedChargers = active.stream().map(DroneAssignment::getReservedChargerId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());

        var geo = stations.findAll().stream().filter(s -> GeoDistance.isValid(s.getLatitude(), s.getLongitude()))
                .collect(Collectors.toMap(Station::getId, s -> new Geo(s.getLatitude(), s.getLongitude())));
        var candidates = new ArrayList<DroneCandidate>();
        var legs = new HashMap<UUID, RoutePlan>(); // đường bay từ trạm của drone tới trạm gửi
        for (Drone d : drones.findAll()) {
            if (busyDrones.contains(d.getId()) || d.getStationId() == null || geo.get(d.getStationId()) == null) continue;
            if (d.getStatus() != DroneStatus.IDLE && d.getStatus() != DroneStatus.CHARGING) continue;
            boolean onCharger = d.getStatus() == DroneStatus.CHARGING;
            Double repositionKm = null;
            if (airspace != null && !d.getStationId().equals(order.getPickupStationId())) {
                var leg = legs.computeIfAbsent(d.getStationId(), id -> airspace.plan(id, order.getPickupStationId()));
                if (leg.blocked()) continue; // không có đường tới trạm gửi: không phải ứng viên
                repositionKm = leg.km();
            }
            candidates.add(new DroneCandidate(d.getId(), d.getCode(), d.getStationId(), geo.get(d.getStationId()),
                    currentBattery(d, now), onCharger, repositionKm));
        }
        var destination = new ArrayList<DestinationDevice>();
        for (ChargingDevice c : devices.findByStationIdOrderByCode(order.getDropoffStationId())) {
            destination.add(new DestinationDevice(c.getId(), c.getCode(), c.isMaintenance(),
                    reservedChargers.contains(c.getId()), freeAt(c, now)));
        }
        return new Computed(DispatchPlanner.plan(order.getPickupStationId(), geo.get(order.getPickupStationId()),
                geo.get(order.getDropoffStationId()), candidates, destination, now, eta.speedKmh(),
                route == null ? null : route.km()), null, route);
    }

    /** Lúc dự kiến thiết bị nhận được drone khác (đã gồm khoảng đệm). Trống: ngay bây giờ. */
    private static Instant freeAt(ChargingDevice d, Instant now) {
        Instant margin = now.plus(Duration.ofMinutes(DispatchPlanner.RELEASE_MARGIN_MINUTES));
        return switch (ChargingRules.state(d, now)) {
            case EMPTY -> now;
            case FULL -> margin;
            case CHARGING -> {
                Instant ready = ChargingRules.readyAt(d);
                Instant after = ready == null ? margin : ready.plus(Duration.ofMinutes(DispatchPlanner.RELEASE_MARGIN_MINUTES));
                yield after.isAfter(margin) ? after : margin;
            }
            case MAINTENANCE -> margin;
        };
    }

    /** Thiết bị sạc đang trống hay không. */
    private static boolean isFree(ChargingDevice d, Instant now) {
        return ChargingRules.state(d, now) == ChargerState.EMPTY;
    }

    /** Mức pin hiện tại của drone; đang sạc thì tính theo tiến độ sạc của thiết bị. */
    private int currentBattery(Drone d, Instant now) {
        if (d.getStatus() == DroneStatus.CHARGING) {
            var onDevice = devices.findByDroneId(d.getId()).map(c -> ChargingRules.currentPercent(c, now));
            if (onDevice.isPresent() && onDevice.get() != null) return onDevice.get();
        }
        return d.getBatteryPercent();
    }

    /** Map id trạm → tên trạm (lấy mọi trạm vì cần cả trạm xuất phát của drone). */
    private Map<UUID, String> stationNames(List<Order> list) {
        var ids = new java.util.HashSet<UUID>();
        list.forEach(o -> { ids.add(o.getPickupStationId()); ids.add(o.getDropoffStationId()); });
        // Tên trạm xuất phát của drone cũng cần: lấy mọi trạm (số lượng nhỏ).
        return stations.findAll().stream().collect(Collectors.toMap(Station::getId, Station::getName,
                (x, y) -> x, HashMap::new));
    }

    /**
     * Dựng thông tin điều phối của đơn: kế hoạch đã gán, hoặc xem trước kế hoạch dự kiến; khách không thấy mã drone và
     * thiết bị sạc.
     */
    private DispatchView viewOf(Order order, boolean staff, Instant now, Map<UUID, String> names) {
        String status = order.getStatus().name();
        var existing = assignments.findFirstByOrderIdAndStatusIn(order.getId(),
                EnumSet.of(AssignmentStatus.ASSIGNED, AssignmentStatus.IN_FLIGHT, AssignmentStatus.COMPLETED));
        if (existing.isPresent()) {
            var a = existing.get();
            String banned = a.getStatus() == AssignmentStatus.ASSIGNED ? blockedReason(order) : null;
            if (banned != null) return noFly(order, now, banned);
            String drone = staff ? drones.findById(a.getDroneId()).map(Drone::getCode).orElse(null) : null;
            String charger = staff && a.getReservedChargerId() != null
                    ? devices.findById(a.getReservedChargerId()).map(ChargingDevice::getCode).orElse(null) : null;
            boolean flying = a.getStatus() != AssignmentStatus.ASSIGNED;
            var batch = batchOf(a);
            return new DispatchView(order.getId(), status, a.getStatus().name(), true, flying ? 0L : a.getWaitMinutes(),
                    flying ? DispatchPlanner.WAIT_NONE : a.getWaitReason(),
                    flying ? (a.getStatus() == AssignmentStatus.COMPLETED ? "Drone đã đến trạm nhận." : "Drone đang bay tới trạm nhận.")
                            : message(a.getWaitReason()),
                    a.getPlannedDepartureAt(), a.getPlannedArrivalAt(), drone,
                    staff ? names.get(a.getOriginStationId()) : null, staff ? a.getRepositionKm() : null, charger,
                    SOURCE, now, batch.orders(), staff ? batch.grams() : null, staff ? props.maxPayloadGrams() : null);
        }
        if (!PLANNABLE.contains(order.getStatus())) {
            return new DispatchView(order.getId(), status, "NONE", false, null, null, null, null, null, null, null,
                    null, null, SOURCE, now, null, null, null);
        }
        // Chưa phân công: xem trước để biết dự kiến (không lưu gì).
        Computed computed = drones.count() == 0 ? null : computePlan(order, now, Set.of());
        if (computed != null && computed.blocked() != null) return noFly(order, now, computed.blocked());
        Plan plan = computed == null ? null : computed.plan();
        if (plan == null) {
            return new DispatchView(order.getId(), status, "NONE", false, null, null,
                    drones.count() == 0 ? "Hệ thống chưa có drone." : "Trạm chưa có tọa độ để tính điều phối.",
                    null, null, null, null, null, null, SOURCE, now, null, null, null);
        }
        if (!plan.assignable()) {
            String key = plan.outcome() == Outcome.NO_CHARGER ? "NO_CHARGER" : "NO_DRONE";
            return new DispatchView(order.getId(), status, key, false, null, key, message(key), null, null, null, null,
                    null, null, SOURCE, now, null, null, null);
        }
        long batchLeft = batchWaitLeftMinutes(order, now);
        if (batchLeft > 0) { // đang chờ ghép đơn cùng tuyến: chưa phân công drone
            return new DispatchView(order.getId(), status, "PLANNED", false, batchLeft, DispatchPlanner.WAIT_BATCHING,
                    message(DispatchPlanner.WAIT_BATCHING), null, null, null, null, null, null, SOURCE, now,
                    null, null, staff ? props.maxPayloadGrams() : null);
        }
        return new DispatchView(order.getId(), status, "PLANNED", false, plan.waitMinutes(), plan.waitReason(),
                message(plan.waitReason()), plan.departureAt(), plan.arrivalAt(),
                staff ? plan.drone().code() : null,
                staff ? names.get(plan.drone().stationId()) : null, staff ? plan.repositionKm() : null,
                staff ? plan.chargerCode() : null, SOURCE, now, null, null, staff ? props.maxPayloadGrams() : null);
    }

    /** Đơn không được giao drone vì vùng cấm bay hoặc trạm thiếu tọa độ. */
    private static DispatchView noFly(Order order, Instant now, String reason) {
        return new DispatchView(order.getId(), order.getStatus().name(), "NO_FLY_ZONE", false, null, "NO_FLY_ZONE",
                reason, null, null, null, null, null, null, SOURCE, now, null, null, null);
    }

    private record Batch(int orders, int grams) { }

    /** Các đơn đang đi chung drone với đơn này (kể cả chính nó). Chuyến đã hoàn tất không truy lại được: coi là một đơn. */
    private Batch batchOf(DroneAssignment a) {
        if (!a.isActive()) return new Batch(1, 0);
        var mates = assignments.findByStatusIn(ACTIVE).stream()
                .filter(m -> m.flightKey().equals(a.flightKey())).toList();
        var weights = weightsOf(mates.stream().map(DroneAssignment::getOrderId).toList());
        int grams = mates.stream().mapToInt(m -> weightOrMax(weights, m.getOrderId())).sum();
        return new Batch(mates.size(), grams);
    }

    /** Số phút còn lại của cửa sổ chờ ghép (0 nếu hết hạn hoặc không dùng cửa sổ chờ). Chỉ tính cho đơn đã nhận kiện. */
    private long batchWaitLeftMinutes(Order order, Instant now) {
        if (order.getStatus() != OrderStatus.PREPARING || props.batchWindowMinutes() == 0) return 0;
        Instant due = order.getUpdatedAt().plus(Duration.ofMinutes(props.batchWindowMinutes()));
        long seconds = Duration.between(now, due).getSeconds();
        return seconds <= 0 ? 0 : (seconds + 59) / 60;
    }

    /** Câu giải thích tiếng Việt cho từng lý do chờ hoặc không gán được drone. */
    static String message(String reason) {
        return switch (reason == null ? "" : reason) {
            case DispatchPlanner.WAIT_NONE -> "Drone sẵn sàng, có thể khởi hành ngay.";
            case DispatchPlanner.WAIT_DRONE_CHARGING -> "Drone đang sạc để đủ pin cho chặng bay.";
            case DispatchPlanner.WAIT_DRONE_REPOSITION -> "Drone từ trạm lân cận đang bay tới trạm gửi.";
            case DispatchPlanner.WAIT_DESTINATION_FULL ->
                    "Trạm nhận đang hết chỗ sạc; drone sẽ khởi hành để đến đúng lúc có chỗ.";
            case DispatchPlanner.WAIT_BATCHING ->
                    "Đang chờ ghép với các đơn cùng tuyến để drone bay đủ tải; sẽ khởi hành khi đủ tải hoặc hết thời gian chờ.";
            case "NO_CHARGER" -> "Trạm nhận chưa có thiết bị sạc nào nhận được drone.";
            case "NO_DRONE" -> "Hiện chưa có drone đủ pin hoặc khả dụng.";
            default -> "";
        };
    }
}

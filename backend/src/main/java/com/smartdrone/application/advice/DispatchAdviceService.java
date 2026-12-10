package com.smartdrone.application.advice;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.airspace.AirspaceService;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.eta.EtaProperties;
import com.smartdrone.application.eta.GeoDistance;
import com.smartdrone.application.orders.OrderReviewService;
import com.smartdrone.application.orders.scope.OrderScopeResolver;
import com.smartdrone.application.orders.scope.OrderSpecs;
import com.smartdrone.application.pricing.PriceQuote;
import com.smartdrone.application.pricing.PricingService;
import com.smartdrone.application.scheduling.ScheduleProperties;
import com.smartdrone.application.stations.StationSuggestionService;
import com.smartdrone.application.stations.StationSuggestionService.Candidate;
import com.smartdrone.domain.entity.DeliveryAttempt;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.PickupMethod;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.DeliveryAttemptRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;

/**
 * Tính các phương án cặp trạm cho đơn chờ duyệt và xếp hạng. Chỉ đọc: điều phối viên vẫn là người duyệt,
 * lúc duyệt và lên lịch hệ thống kiểm tra lại toàn bộ luật.
 */
@Service
@PreAuthorize("hasRole('DISPATCHER')")
public class DispatchAdviceService {

    /** Số trạm gần nhất xét ở mỗi đầu. */
    private static final int STATIONS_PER_END = 3;

    /** Trạm xa hơn trạm gần nhất quá ngần này thì không xét: phí chỉ tính quãng bay nên trạm xa trông rẻ hơn thực tế. */
    private static final double MAX_EXTRA_KM = 2;

    private final OrderRepository orders;
    private final OrderScopeResolver scopes;
    private final StationSuggestionService suggestions;
    private final StationRepository stations;
    private final AirspaceService airspace;
    private final DeliveryAttemptRepository attempts;
    private final PricingService pricing;
    private final ScheduleProperties schedule;
    private final EtaProperties eta;
    private final Clock clock;

    public DispatchAdviceService(OrderRepository orders, OrderScopeResolver scopes,
            StationSuggestionService suggestions, StationRepository stations, AirspaceService airspace,
            DeliveryAttemptRepository attempts, PricingService pricing, ScheduleProperties schedule,
            EtaProperties eta, Clock clock) {
        this.orders = orders;
        this.scopes = scopes;
        this.suggestions = suggestions;
        this.stations = stations;
        this.airspace = airspace;
        this.attempts = attempts;
        this.pricing = pricing;
        this.schedule = schedule;
        this.eta = eta;
        this.clock = clock;
    }

    /** Cặp trạm bị loại và lý do. */
    public record Rejected(String pickupStationName, String dropoffStationName, String reason) { }

    /** Các phương án đã xếp hạng (tốt nhất trước) kèm cặp bị loại. */
    public record DispatchOptions(UUID orderId, long orderVersion, Instant calculatedAt, double groundSpeedKmh,
                                  List<DispatchOption> options, List<Rejected> rejected) { }

    /** Phương án cho một đơn PENDING trong phạm vi của điều phối viên. */
    @Transactional(readOnly = true)
    public DispatchOptions options(UUID actorId, UUID orderId) {
        var scope = scopes.resolve(actorId, RoleName.DISPATCHER);
        Order order = orders.findOne(OrderSpecs.inScope(scope).and(OrderSpecs.hasId(orderId)))
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        if (order.getStatus() != OrderStatus.PENDING) throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);

        Instant now = clock.instant();
        List<Candidate> nearSender = nearSender(order);
        List<Candidate> nearRecipient = nearRecipient(order);
        List<Candidate> pickups = pickupCandidates(order, nearSender);
        List<Candidate> dropoffs = dropoffCandidates(order, nearRecipient);
        // Khách tự mang kiện tới trạm đã chọn thì không xét chiều ở đầu gửi.
        var fromSender = distances(order.getPickupMethod() == PickupMethod.DROP_OFF ? List.of() : nearSender);
        var toRecipient = distances(nearRecipient);
        var loads = new StationLoads(Stream.concat(pickups.stream(), dropoffs.stream())
                .map(Candidate::stationId).distinct().toList(), now);

        List<DispatchOption> options = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();
        for (Candidate p : pickups) {
            for (Candidate d : dropoffs) {
                if (p.stationId().equals(d.stationId())) continue;
                String wrongWay = wrongWay(p, d, fromSender, toRecipient);
                if (wrongWay != null) rejected.add(new Rejected(p.name(), d.name(), wrongWay));
                else evaluate(order, p, d, loads, now, options, rejected);
            }
        }
        return new DispatchOptions(orderId, order.getVersion(), now, DispatchAdvicePlanner.GROUND_SPEED_KMH,
                DispatchAdvicePlanner.rank(options), List.copyOf(rejected));
    }

    /** Tính một cặp trạm: đạt thì thêm vào options, không thì thêm vào rejected kèm lý do. */
    private void evaluate(Order order, Candidate p, Candidate d, StationLoads loads, Instant now,
                          List<DispatchOption> options, List<Rejected> rejected) {
        var check = airspace.check(p.stationId(), d.stationId());
        if (!check.allowed()) {
            rejected.add(new Rejected(p.name(), d.name(), check.reason()));
            return;
        }
        var route = check.route();
        if (route == null) {
            rejected.add(new Rejected(p.name(), d.name(), "Trạm chưa có tọa độ nên không tính được đường bay"));
            return;
        }
        // Nhân viên tới lấy tận nhà phải đi từ trạm rồi quay về, nên quãng đường gấp đôi.
        int trips = order.getPickupMethod() == PickupMethod.HOME_PICKUP ? 2 : 1;
        int toPickup = groundMinutes(p.distanceKm(), trips);
        int fromDropoff = groundMinutes(d.distanceKm(), 1);
        int flight = DispatchAdvicePlanner.minutes(route.distanceKm(), eta.speedKmh());

        // Kiện phải có mặt ở trạm gửi trước khi khung giờ bắt đầu.
        Instant ready = now.plus(Duration.ofMinutes(toPickup));
        Instant earliest = now.plus(schedule.minLead());
        var slot = DispatchAdvicePlanner.earliestSlot(ready.isAfter(earliest) ? ready : earliest,
                now.plus(schedule.maxAhead()), schedule.slotLength(),
                start -> loads.hasRoom(p.stationId(), start) && loads.hasRoom(d.stationId(), start));
        if (slot.isEmpty()) {
            rejected.add(new Rejected(p.name(), d.name(),
                    "Không còn khung giờ trống trong " + schedule.maxDaysAhead() + " ngày tới"));
            return;
        }
        Instant start = slot.get();
        Instant delivered = start.plus(Duration.ofMinutes((long) flight + eta.stationWaitMinutes() + fromDropoff));

        PriceQuote quote = reprice(order, p.stationId(), d.stationId());
        Long price = quote == null ? null : quote.totalFee();
        Long change = quote == null ? null : quote.totalFee() - order.getPrice().totalFee();
        boolean needsConsent = change != null && change > 0
                && !OrderReviewService.acceptedByCustomer(order, p.stationId(), d.stationId(), quote);

        options.add(new DispatchOption(null, p.stationId(), p.name(), d.stationId(), d.name(),
                p.distanceKm(), d.distanceKm(), route.distanceKm(), route.detour(), toPickup, flight, fromDropoff,
                start, start.plus(schedule.slotLength()), delivered, price, change, needsConsent,
                Math.max(loads.percent(p.stationId(), start), loads.percent(d.stationId(), start)),
                p.stationId().equals(currentPickup(order)) && d.stationId().equals(currentDropoff(order)), route));
    }

    /**
     * Trạm gửi: khách tự mang kiện tới trạm thì giữ đúng trạm đã báo cho khách; còn lại lấy tối đa 3 trạm gần nơi lấy nhất.
     * Trạm đã báo mà không dùng được nữa (ngừng hoạt động, nằm trong vùng cấm bay) thì xét 3 trạm gần nhất.
     */
    private static List<Candidate> pickupCandidates(Order order, List<Candidate> nearest) {
        boolean keep = !located(nearest) || order.getPickupMethod() == PickupMethod.DROP_OFF;
        return choose(nearest, keep ? currentPickup(order) : null);
    }

    /** Trạm nhận: tối đa 3 trạm gần người nhận nhất; không rõ tọa độ người nhận thì giữ trạm đang có. */
    private static List<Candidate> dropoffCandidates(Order order, List<Candidate> nearest) {
        return choose(nearest, located(nearest) ? null : currentDropoff(order));
    }

    /** Mọi trạm dùng được, gần nơi lấy hàng nhất trước; không rõ tọa độ thì các khoảng cách là null. */
    private List<Candidate> nearSender(Order order) {
        var from = order.getPickup();
        boolean valid = from != null && GeoDistance.isValid(from.getLatitude(), from.getLongitude());
        return suggestions.nearest(valid ? from.getLatitude() : null, valid ? from.getLongitude() : null);
    }

    /** Mọi trạm dùng được, gần người nhận nhất trước; không rõ tọa độ thì các khoảng cách là null. */
    private List<Candidate> nearRecipient(Order order) {
        var to = order.getRecipient();
        boolean valid = GeoDistance.isValid(to.getLatitude(), to.getLongitude());
        return suggestions.nearest(valid ? to.getLatitude() : null, valid ? to.getLongitude() : null);
    }

    /** Danh sách có khoảng cách hay không; trạm thiếu tọa độ luôn nằm cuối nên chỉ cần xem trạm đầu. */
    private static boolean located(List<Candidate> nearest) {
        return !nearest.isEmpty() && nearest.getFirst().distanceKm() != null;
    }

    /** Chỉ lấy trạm keep nếu nó còn dùng được, ngược lại lấy các trạm đầu danh sách, bỏ trạm xa hơn hẳn trạm gần nhất. */
    private static List<Candidate> choose(List<Candidate> nearest, UUID keep) {
        var kept = nearest.stream().filter(c -> c.stationId().equals(keep)).toList();
        if (!kept.isEmpty()) return kept;
        if (!located(nearest)) return nearest.stream().limit(STATIONS_PER_END).toList();
        double limit = nearest.getFirst().distanceKm() + MAX_EXTRA_KM;
        return nearest.stream().filter(c -> c.distanceKm() != null && c.distanceKm() <= limit)
                .limit(STATIONS_PER_END).toList();
    }

    private static Map<UUID, Double> distances(List<Candidate> nearest) {
        return nearest.stream().filter(c -> c.distanceKm() != null)
                .collect(Collectors.toMap(Candidate::stationId, Candidate::distanceKm));
    }

    /**
     * Lý do cặp trạm đi ngược chiều, hoặc null nếu hợp lý: trạm gửi phải gần người gửi hơn trạm nhận, và trạm nhận
     * phải gần người nhận hơn trạm gửi. Đầu nào thiếu khoảng cách thì bỏ qua.
     */
    private static String wrongWay(Candidate p, Candidate d, Map<UUID, Double> fromSender,
                                   Map<UUID, Double> toRecipient) {
        if (!closer(d, p, toRecipient)) return "Bay tới trạm này không đưa kiện lại gần người nhận hơn";
        if (!closer(p, d, fromSender)) return "Trạm nhận gần người gửi hơn trạm gửi nên kiện phải đi vòng";
        return null;
    }

    private static boolean closer(Candidate near, Candidate far, Map<UUID, Double> km) {
        Double a = km.get(near.stationId());
        Double b = km.get(far.stationId());
        return a == null || b == null || a < b;
    }

    private static UUID currentPickup(Order o) {
        return o.getPickupStationId() != null ? o.getPickupStationId() : o.getSuggestedPickupStationId();
    }

    private static UUID currentDropoff(Order o) {
        return o.getDropoffStationId() != null ? o.getDropoffStationId() : o.getSuggestedDropoffStationId();
    }

    /** Thời gian đi đường bộ; không rõ khoảng cách thì tính là 0. */
    private static int groundMinutes(Double km, int trips) {
        return km == null ? 0 : DispatchAdvicePlanner.minutes(km * trips, DispatchAdvicePlanner.GROUND_SPEED_KMH);
    }

    private PriceQuote reprice(Order order, UUID pickup, UUID dropoff) {
        if (order.getPrice() == null || order.getPickup() == null) return null; // đơn cũ chưa có giá
        return pricing.reprice(order.getPrice(), order.getPickup().getLatitude(), order.getPickup().getLongitude(),
                order.getRecipient().getLatitude(), order.getRecipient().getLongitude(), pickup, dropoff);
    }

    /** Sức chứa và các lượt giữ chỗ của trạm, đọc một lần cho mọi phương án. */
    private final class StationLoads {
        private final Map<UUID, Station> byId;
        private final Map<UUID, List<DeliveryAttempt>> booked = new HashMap<>();

        StationLoads(List<UUID> ids, Instant now) {
            byId = stations.findAllById(ids).stream()
                    .collect(Collectors.toMap(Station::getId, Function.identity()));
            Instant end = now.plus(schedule.maxAhead()).plus(schedule.slotLength());
            for (UUID id : ids) booked.put(id, attempts.findActiveOverlapping(id, now, end));
        }

        /** Trạm còn chỗ trong khung giờ; cùng quy tắc với SlotCapacityService. */
        boolean hasRoom(UUID stationId, Instant start) {
            return used(stationId, start) < byId.get(stationId).getCapacity();
        }

        /** Chỉ gọi sau khi hasRoom đã đúng, nên sức chứa luôn lớn hơn 0. */
        int percent(UUID stationId, Instant start) {
            return (int) (used(stationId, start) * 100 / byId.get(stationId).getCapacity());
        }

        private long used(UUID stationId, Instant start) {
            Instant end = start.plus(schedule.slotLength());
            return booked.get(stationId).stream()
                    .filter(a -> a.getSlotStart().isBefore(end) && a.getSlotEnd().isAfter(start)).count();
        }
    }
}

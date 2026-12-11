package com.smartdrone.application.airspace;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.airspace.WardBoundaryCatalog.Ward;
import com.smartdrone.application.airspace.dto.AffectedOrder;
import com.smartdrone.application.airspace.dto.AirspaceCheck;
import com.smartdrone.application.airspace.dto.DefaultNoFlyPreview;
import com.smartdrone.application.airspace.dto.NoFlyZoneView;
import com.smartdrone.application.airspace.dto.RoutePlan;
import com.smartdrone.application.airspace.dto.RouteView;
import com.smartdrone.application.airspace.dto.WardAtView;
import com.smartdrone.application.airspace.dto.WardBulkInput;
import com.smartdrone.application.airspace.dto.WardBulkResult;
import com.smartdrone.application.airspace.dto.WardRestrictionInput;
import com.smartdrone.application.airspace.dto.WardRestrictionView;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.eta.EtaProperties;
import com.smartdrone.application.eta.GeoDistance;
import com.smartdrone.domain.entity.AirspaceChanges;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.entity.WardFlightRestriction;
import com.smartdrone.infrastructure.persistence.StationRepository;
import com.smartdrone.infrastructure.persistence.WardFlightRestrictionRepository;

/**
 * Vùng cấm bay theo phường/xã/đặc khu. Trạm nằm trong đơn vị cấm bay không được cất/hạ cánh.
 * Giữa hai trạm hợp lệ, drone bay theo đường ngắn nhất né vùng cấm (đồ thị tầm nhìn + A*,
 * xem {@link FlightRoutePlanner}); chặn khi không có đường nào hoặc đường vòng dài quá ngưỡng.
 */
@Service
public class AirspaceService {
    private static final Logger log = LoggerFactory.getLogger(AirspaceService.class);
    /** Đọc lại sau ngần này dù không thấy thay đổi: dữ liệu có thể bị sửa bằng script SQL ngoài ứng dụng. */
    private static final long CACHE_NANOS = 60_000_000_000L;

    private final WardBoundaryCatalog catalog;
    private final WardFlightRestrictionRepository restrictions;
    private final StationRepository stations;
    private final AuditService audit;
    private final Clock clock;
    private final AirspaceImpact impact;
    private final ApplicationEventPublisher events;
    private final EtaProperties eta;
    private final double bufferMeters;
    private final double simplifyMeters;
    private final double maxDetourRatio;

    private record Cached<T>(long version, long at, T value) {
        boolean fresh() { return version == AirspaceChanges.version() && System.nanoTime() - at < CACHE_NANOS; }
    }

    private volatile Cached<List<Ward>> zonesCache;
    private volatile Cached<Set<UUID>> groundedCache;

    /** Bộ tìm đường dựng cho đúng tập phường đang cấm; tập đổi thì dựng lại. */
    private volatile String plannerKey;
    private volatile FlightRoutePlanner planner;
    /** Đường đã tìm cho bộ tìm đường hiện tại (khóa: tọa độ làm tròn ~1 m). */
    private final Map<String, Optional<FlightRoutePlanner.Route>> routes = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(256, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Optional<FlightRoutePlanner.Route>> e) {
                    return size() > 2000;
                }
            });

    @Autowired
    public AirspaceService(WardBoundaryCatalog catalog, WardFlightRestrictionRepository restrictions,
            StationRepository stations, AuditService audit, Clock clock, AirspaceImpact impact,
            ApplicationEventPublisher events, EtaProperties eta,
            @Value("${smartdrone.airspace.buffer-meters:150}") double bufferMeters,
            @Value("${smartdrone.airspace.simplify-meters:40}") double simplifyMeters,
            @Value("${smartdrone.airspace.max-detour-ratio:1.6}") double maxDetourRatio) {
        this.catalog = catalog; this.restrictions = restrictions; this.stations = stations;
        this.audit = audit; this.clock = clock; this.impact = impact; this.events = events; this.eta = eta;
        this.bufferMeters = bufferMeters; this.simplifyMeters = simplifyMeters;
        this.maxDetourRatio = maxDetourRatio;
    }

    // ----- tìm đường -----

    /** Bộ tìm đường cho tập phường đang cấm (dựng lại khi tập thay đổi). */
    private FlightRoutePlanner planner(List<Ward> zones) {
        String key = zones.stream().map(Ward::code).sorted().collect(Collectors.joining(","));
        var current = planner;
        if (current != null && key.equals(plannerKey)) return current;
        synchronized (this) {
            if (planner == null || !key.equals(plannerKey)) {
                planner = FlightRoutePlanner.build(zones, bufferMeters, simplifyMeters);
                plannerKey = key;
                routes.clear();
            }
            return planner;
        }
    }

    /** Gọi bộ tìm đường (tách riêng để test giả lập lỗi kỹ thuật). */
    Optional<FlightRoutePlanner.Route> search(FlightRoutePlanner p, double fromLat, double fromLng,
                                              double toLat, double toLng) {
        return p.route(fromLat, fromLng, toLat, toLng);
    }

    private Optional<FlightRoutePlanner.Route> cachedSearch(List<Ward> zones, double fromLat, double fromLng,
                                                            double toLat, double toLng) {
        var p = planner(zones);
        String k = String.format(java.util.Locale.ROOT, "%.5f,%.5f>%.5f,%.5f", fromLat, fromLng, toLat, toLng);
        var cached = routes.get(k);
        if (cached != null) return cached;
        var found = search(p, fromLat, fromLng, toLat, toLng);
        routes.put(k, found);
        return found;
    }

    private interface Finder {
        Optional<FlightRoutePlanner.Route> find(double fromLat, double fromLng, double toLat, double toLng);
    }

    /** Đường bay giữa hai tọa độ với một tập vùng cấm; finder tìm đường vòng khi tập đó khác rỗng. */
    private RoutePlan evaluate(List<Ward> zones, double fromLat, double fromLng, double toLat, double toLng,
                               Finder finder) {
        double straight = GeoDistance.haversineKm(fromLat, fromLng, toLat, toLng);
        var inside = zoneAt(zones, fromLat, fromLng).or(() -> zoneAt(zones, toLat, toLng));
        if (inside.isPresent()) {
            return RoutePlan.blocked("Điểm đầu hoặc điểm cuối nằm trong vùng cấm bay " + inside.get().name());
        }
        var line = List.of(new double[] {fromLng, fromLat}, new double[] {toLng, toLat});
        var direct = new RoutePlan(RoutePlan.Status.DIRECT, straight, straight, line, null);
        if (zones.isEmpty()) return direct;
        Optional<FlightRoutePlanner.Route> found;
        try {
            found = finder.find(fromLat, fromLng, toLat, toLng);
        } catch (RuntimeException e) {
            // Chỉ lỗi kỹ thuật của bộ tìm đường mới được quay về đường thẳng.
            log.warn("Bộ tìm đường bị lỗi, tạm dùng đường thẳng ({},{} -> {},{})", fromLat, fromLng, toLat, toLng, e);
            return direct;
        }
        if (found.isEmpty()) return RoutePlan.blocked("Không tìm được đường bay tránh vùng cấm");
        var r = found.get();
        if (!r.detour()) return direct;
        if (r.km() > r.straightKm() * maxDetourRatio) {
            return new RoutePlan(RoutePlan.Status.BLOCKED, r.km(), r.straightKm(), r.waypoints(),
                    String.format(java.util.Locale.forLanguageTag("vi-VN"),
                            "Đường vòng quá dài (%.1f km so với %.1f km đường thẳng)", r.km(), r.straightKm()));
        }
        return new RoutePlan(RoutePlan.Status.DETOUR, r.km(), r.straightKm(), r.waypoints(), null);
    }

    /** Đường bay giữa hai tọa độ theo vùng cấm đang áp dụng. */
    @Transactional(readOnly = true)
    public RoutePlan plan(double fromLat, double fromLng, double toLat, double toLng) {
        var zones = activeNoFly();
        return evaluate(zones, fromLat, fromLng, toLat, toLng,
                (a, b, c, d) -> cachedSearch(zones, a, b, c, d));
    }

    /** Đường bay giữa hai trạm. Trạm thiếu tọa độ hoặc nằm trong vùng cấm thì BLOCKED. */
    @Transactional(readOnly = true)
    public RoutePlan plan(UUID pickupId, UUID dropoffId) {
        var p = pickupId == null ? null : stations.findById(pickupId).orElse(null);
        var d = dropoffId == null ? null : stations.findById(dropoffId).orElse(null);
        if (p == null || d == null) return RoutePlan.blocked("Không tìm thấy trạm");
        return plan(p, d);
    }

    private RoutePlan plan(Station p, Station d) {
        var zones = activeNoFly();
        var blocked = stationBlock(zones, p, d);
        if (blocked != null) return RoutePlan.blocked(blocked);
        return evaluate(zones, p.getLatitude(), p.getLongitude(), d.getLatitude(), d.getLongitude(),
                (a, b, c, e) -> cachedSearch(zones, a, b, c, e));
    }

    /** Hàm tìm đường giữa hai trạm cho một tập vùng cấm giả định (không đụng bộ đệm đang dùng). */
    BiFunction<Station, Station, RoutePlan> finder(List<Ward> zones) {
        var built = new FlightRoutePlanner[1];
        return (p, d) -> {
            var blocked = stationBlock(zones, p, d);
            if (blocked != null) return RoutePlan.blocked(blocked);
            return evaluate(zones, p.getLatitude(), p.getLongitude(), d.getLatitude(), d.getLongitude(),
                    (a, b, c, e) -> {
                        if (built[0] == null) built[0] = FlightRoutePlanner.build(zones, bufferMeters, simplifyMeters);
                        return search(built[0], a, b, c, e);
                    });
        };
    }

    /** Lý do hai trạm không dùng được (thiếu tọa độ hoặc nằm trong vùng cấm); null nếu dùng được. */
    private static String stationBlock(List<Ward> zones, Station p, Station d) {
        for (Station s : List.of(p, d)) {
            if (!hasCoordinates(s)) return "Trạm chưa có tọa độ (" + s.getName() + ")";
        }
        for (Station s : List.of(p, d)) {
            var inside = zoneAt(zones, s.getLatitude(), s.getLongitude());
            if (inside.isPresent()) {
                return s.getName() + " nằm trong vùng cấm bay " + inside.get().name()
                        + ", không dùng được để gửi hoặc nhận bằng drone";
            }
        }
        return null;
    }

    /** API: đường bay giữa hai tọa độ (bản đồ vẽ theo đường này). */
    @Transactional(readOnly = true)
    public RouteView routeView(double fromLat, double fromLng, double toLat, double toLng) {
        return RouteView.of(plan(fromLat, fromLng, toLat, toLng), eta.speedKmh());
    }

    // ----- tra cứu dùng chung -----

    /** Các đơn vị đang cấm bay có ranh giới (đơn vị thiếu ranh giới thì bỏ qua). Nhớ trong bộ đệm. */
    @Transactional(readOnly = true)
    public List<Ward> activeNoFly() {
        var cached = zonesCache;
        if (cached != null && cached.fresh()) return cached.value();
        long version = AirspaceChanges.version(), at = System.nanoTime();
        var zones = restrictions.findByNoFlyTrue().stream()
                .map(r -> catalog.find(r.getWardCode()).orElse(null))
                .filter(Objects::nonNull).toList();
        zonesCache = new Cached<>(version, at, zones);
        return zones;
    }

    private static Optional<Ward> zoneAt(List<Ward> zones, double lat, double lng) {
        return zones.stream().filter(w -> w.contains(lat, lng)).findFirst();
    }

    /** Đơn vị cấm bay chứa điểm này (nếu có). */
    @Transactional(readOnly = true)
    public Optional<Ward> noFlyAt(double lat, double lng) {
        return zoneAt(activeNoFly(), lat, lng);
    }

    /** Đơn vị cấm bay chứa trạm (nếu có). */
    @Transactional(readOnly = true)
    public Optional<Ward> noFlyAt(Station s) {
        return hasCoordinates(s) ? noFlyAt(s.getLatitude(), s.getLongitude()) : Optional.empty();
    }

    /** Phường/xã bất kỳ chứa điểm này, kèm việc đơn vị đó có đang cấm bay không. */
    @Transactional(readOnly = true)
    public WardAtView wardAt(double lat, double lng) {
        var banned = noFlyAt(lat, lng);
        var ward = banned.or(() -> catalog.all().stream().filter(w -> w.contains(lat, lng)).findFirst());
        return new WardAtView(ward.map(Ward::code).orElse(null), ward.map(Ward::name).orElse(null), banned.isPresent());
    }

    /** Id các trạm đang nằm trong đơn vị cấm bay (để loại khỏi gợi ý trạm). Nhớ trong bộ đệm. */
    @Transactional(readOnly = true)
    public Set<UUID> groundedStationIds() {
        var cached = groundedCache;
        if (cached != null && cached.fresh()) return cached.value();
        long version = AirspaceChanges.version(), at = System.nanoTime();
        var zones = activeNoFly();
        Set<UUID> ids = zones.isEmpty() ? Set.of() : stations.findAll().stream()
                .filter(s -> hasCoordinates(s) && zoneAt(zones, s.getLatitude(), s.getLongitude()).isPresent())
                .map(Station::getId).collect(Collectors.toUnmodifiableSet());
        groundedCache = new Cached<>(version, at, ids);
        return ids;
    }

    /** Kiểm tra cặp trạm: đủ tọa độ, không nằm trong vùng cấm và có đường bay né vùng cấm chấp nhận được. */
    @Transactional(readOnly = true)
    public AirspaceCheck check(UUID pickupId, UUID dropoffId) {
        Station p = stations.findById(pickupId).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        Station d = stations.findById(dropoffId).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        var plan = plan(p, d);
        if (!plan.blocked()) return AirspaceCheck.ok(RouteView.of(plan, eta.speedKmh()));
        var zones = Stream.of(p, d).flatMap(s -> noFlyAt(s).stream()).map(AirspaceService::view).toList();
        return AirspaceCheck.blocked(plan.reason(), zones);
    }

    /** Ném NO_FLY_ZONE (422) nếu cặp trạm không bay được. */
    @Transactional(readOnly = true)
    public void requireRouteAllowed(UUID pickupId, UUID dropoffId) {
        var result = check(pickupId, dropoffId);
        if (!result.allowed()) throw new ApiException(ErrorCode.NO_FLY_ZONE, result.reason());
    }

    // ----- API -----

    /** Vùng cấm bay để vẽ lên bản đồ (mọi vai trò). */
    @Transactional(readOnly = true)
    public List<NoFlyZoneView> noFlyZones() {
        return activeNoFly().stream().map(AirspaceService::view).toList();
    }

    /** Ranh giới mọi đơn vị (trang quản lý vẽ toàn bộ, tô đỏ đơn vị cấm bay). */
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public List<NoFlyZoneView> boundaries() {
        return catalog.all().stream().map(AirspaceService::view).toList();
    }

    /** Các vòng biên của khoảng đệm an toàn quanh vùng cấm, mỗi vòng là danh sách [kinh độ, vĩ độ]. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public List<List<double[]>> bufferRings() {
        var zones = activeNoFly();
        return zones.isEmpty() ? List.of() : planner(zones).bufferRings();
    }

    /** Danh sách mọi đơn vị kèm trạng thái cấm bay, trạm bên trong và số đơn chưa xong dùng các trạm đó. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public List<WardRestrictionView> wards() {
        Map<String, WardFlightRestriction> set = restrictions.findAll().stream()
                .collect(Collectors.toMap(WardFlightRestriction::getWardCode, Function.identity()));
        var all = stations.findAll();
        var open = impact.openOrders();
        return catalog.all().stream()
                .map(w -> viewOf(w, set.get(w.code()), all, open))
                .sorted(Comparator.comparing(WardRestrictionView::noFly).reversed()
                        .thenComparing(WardRestrictionView::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /** Xem trước: nếu cấm bay thêm các đơn vị này thì đơn nào bị ảnh hưởng. Không lưu gì. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public List<AffectedOrder> impactOf(List<String> codes) {
        var current = activeNoFly();
        return impact.find(this, current, newZones(wardsOf(codes), current));
    }

    /** Bật/tắt cấm bay cho một đơn vị, ghi nhật ký hệ thống. Trả về trạng thái mới kèm các đơn bị ảnh hưởng. */
    @Transactional
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public WardRestrictionView set(UUID actorId, String code, WardRestrictionInput input) {
        var result = apply(actorId, List.of(code), input.noFly(), input.note());
        var w = result.wards().getFirst();
        return new WardRestrictionView(w.code(), w.name(), w.noFly(), w.note(), w.updatedAt(), w.stations(),
                w.orderCount(), result.affectedOrders());
    }

    /** Bật/tắt cấm bay cho nhiều đơn vị trong một giao dịch. */
    @Transactional
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public WardBulkResult setMany(UUID actorId, WardBulkInput input) {
        return apply(actorId, input.codes(), input.noFly(), input.note());
    }

    private WardBulkResult apply(UUID actorId, List<String> codes, boolean noFly, String rawNote) {
        var wards = wardsOf(codes); // kiểm mọi mã trước khi ghi
        String note = rawNote == null || rawNote.isBlank() ? null : rawNote.strip();
        var current = activeNoFly();
        // Tính trước khi lưu, so với vùng cấm đang áp dụng.
        List<AffectedOrder> affected = noFly ? impact.find(this, current, newZones(wards, current)) : List.of();
        var now = clock.instant();
        var rows = new ArrayList<WardFlightRestriction>();
        for (Ward ward : wards) {
            var row = restrictions.findById(ward.code()).orElse(null);
            if (row == null) row = new WardFlightRestriction(ward.code(), ward.name(), noFly, note, actorId, now);
            else row.set(noFly, note, actorId, now);
            rows.add(restrictions.saveAndFlush(row));
            audit.record(actorId, noFly ? "NO_FLY_ZONE_ENABLED" : "NO_FLY_ZONE_DISABLED", "WARD", ward.code(),
                    ward.name() + (note == null ? "" : " · " + note)
                            + (affected.isEmpty() ? "" : " · " + affected.size() + " đơn bị ảnh hưởng"));
        }
        if (!affected.isEmpty()) {
            events.publishEvent(new NoFlyZoneChanged(wards.stream().map(Ward::name).toList(), affected));
        }
        var all = stations.findAll();
        var open = impact.openOrders();
        var views = new ArrayList<WardRestrictionView>();
        for (int i = 0; i < wards.size(); i++) views.add(viewOf(wards.get(i), rows.get(i), all, open));
        return new WardBulkResult(views, affected);
    }

    /** Xem trước nút "Nạp danh sách mặc định": chỉ thêm đơn vị chưa từng có trong bảng. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public DefaultNoFlyPreview defaultsPreview() {
        var defaults = DefaultNoFlyList.wards(catalog);
        var missing = missing(defaults);
        return new DefaultNoFlyPreview(
                missing.stream().map(w -> new DefaultNoFlyPreview.Item(w.code(), w.name())).toList(),
                defaults.size(), defaults.size() - missing.size());
    }

    /** Cấm bay các đơn vị trong danh sách mặc định còn thiếu; không đụng tới dòng đã có trong bảng. */
    @Transactional
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public WardBulkResult loadDefaults(UUID actorId) {
        var codes = missing(DefaultNoFlyList.wards(catalog)).stream().map(Ward::code).toList();
        if (codes.isEmpty()) return new WardBulkResult(List.of(), List.of());
        return apply(actorId, codes, true, DefaultNoFlyList.NOTE);
    }

    private List<Ward> missing(List<Ward> defaults) {
        var existing = restrictions.findAll().stream().map(WardFlightRestriction::getWardCode)
                .collect(Collectors.toSet());
        return defaults.stream().filter(w -> !existing.contains(w.code())).toList();
    }

    // ----- hỗ trợ -----

    private List<Ward> wardsOf(List<String> codes) {
        return new LinkedHashSet<>(codes).stream().map(code -> catalog.find(code).orElseThrow(() ->
                new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy phường/xã có mã " + code))).toList();
    }

    private static List<Ward> newZones(List<Ward> wanted, List<Ward> current) {
        var banned = current.stream().map(Ward::code).collect(Collectors.toSet());
        return wanted.stream().filter(w -> !banned.contains(w.code())).toList();
    }

    private static WardRestrictionView viewOf(Ward w, WardFlightRestriction row, List<Station> all,
                                              List<Order> open) {
        var inside = all.stream().filter(s -> hasCoordinates(s) && w.contains(s.getLatitude(), s.getLongitude()))
                .toList();
        var ids = inside.stream().map(Station::getId).collect(Collectors.toSet());
        int orderCount = ids.isEmpty() ? 0 : (int) open.stream()
                .filter(o -> ids.contains(o.getPickupStationId()) || ids.contains(o.getDropoffStationId())).count();
        return WardRestrictionView.of(w, row, inside.stream().map(Station::getName).sorted().toList(), orderCount);
    }

    static NoFlyZoneView view(Ward w) {
        return new NoFlyZoneView(w.code(), w.name(), w.polygons());
    }

    static boolean hasCoordinates(Station s) {
        return Double.isFinite(s.getLatitude()) && Double.isFinite(s.getLongitude())
                && !(s.getLatitude() == 0 && s.getLongitude() == 0);
    }
}

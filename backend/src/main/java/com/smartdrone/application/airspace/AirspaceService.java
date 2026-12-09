package com.smartdrone.application.airspace;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.airspace.WardBoundaryCatalog.Ward;
import com.smartdrone.application.airspace.dto.AirspaceCheck;
import com.smartdrone.application.airspace.dto.NoFlyZoneView;
import com.smartdrone.application.airspace.dto.RouteView;
import com.smartdrone.application.airspace.dto.WardRestrictionInput;
import com.smartdrone.application.airspace.dto.WardRestrictionView;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.entity.WardFlightRestriction;
import com.smartdrone.infrastructure.persistence.StationRepository;
import com.smartdrone.infrastructure.persistence.WardFlightRestrictionRepository;

/**
 * Vùng cấm bay theo phường/xã/đặc khu. Trạm nằm trong đơn vị cấm bay không được cất/hạ cánh.
 * Giữa hai trạm hợp lệ, drone bay theo đường ngắn nhất né vùng cấm (đồ thị tầm nhìn + Dijkstra,
 * xem {@link FlightRoutePlanner}); chỉ chặn khi không có đường nào.
 */
@Service
public class AirspaceService {
    private final WardBoundaryCatalog catalog;
    private final WardFlightRestrictionRepository restrictions;
    private final StationRepository stations;
    private final AuditService audit;
    private final Clock clock;
    private final double bufferMeters;
    private final double simplifyMeters;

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

    @org.springframework.beans.factory.annotation.Autowired
    public AirspaceService(WardBoundaryCatalog catalog, WardFlightRestrictionRepository restrictions,
            StationRepository stations, AuditService audit, Clock clock,
            @org.springframework.beans.factory.annotation.Value("${smartdrone.airspace.buffer-meters:150}") double bufferMeters,
            @org.springframework.beans.factory.annotation.Value("${smartdrone.airspace.simplify-meters:40}") double simplifyMeters) {
        this.catalog = catalog; this.restrictions = restrictions; this.stations = stations;
        this.audit = audit; this.clock = clock;
        this.bufferMeters = bufferMeters; this.simplifyMeters = simplifyMeters;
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

    /** Đường bay ngắn nhất né vùng cấm giữa hai điểm; rỗng nếu không có (một đầu nằm trong vùng cấm hoặc bị bao kín). */
    @Transactional(readOnly = true)
    public Optional<FlightRoutePlanner.Route> route(double fromLat, double fromLng, double toLat, double toLng) {
        var p = planner(activeNoFly());
        String k = String.format(java.util.Locale.ROOT, "%.5f,%.5f>%.5f,%.5f", fromLat, fromLng, toLat, toLng);
        var cached = routes.get(k);
        if (cached != null) return cached;
        var found = p.route(fromLat, fromLng, toLat, toLng);
        routes.put(k, found);
        return found;
    }

    /** Độ dài đường vòng (km) giữa hai trạm; null nếu bay thẳng được hoặc không tính được (nơi gọi dùng đường chim bay). */
    @Transactional(readOnly = true)
    public Double routeKm(UUID pickupId, UUID dropoffId) {
        if (pickupId == null || dropoffId == null) return null;
        var p = stations.findById(pickupId).orElse(null);
        var d = stations.findById(dropoffId).orElse(null);
        if (p == null || d == null || !hasCoordinates(p) || !hasCoordinates(d)) return null;
        return route(p.getLatitude(), p.getLongitude(), d.getLatitude(), d.getLongitude())
                .filter(FlightRoutePlanner.Route::detour).map(FlightRoutePlanner.Route::km).orElse(null);
    }

    /** API: đường bay giữa hai tọa độ (bản đồ vẽ theo đường này). */
    @Transactional(readOnly = true)
    public RouteView routeView(double fromLat, double fromLng, double toLat, double toLng) {
        var found = route(fromLat, fromLng, toLat, toLng);
        return found.map(RouteView::of).orElseGet(() -> RouteView.none(
                noFlyAt(fromLat, fromLng).or(() -> noFlyAt(toLat, toLng))
                        .map(w -> "Điểm đầu hoặc điểm cuối nằm trong vùng cấm bay " + w.name())
                        .orElse("Không tìm được đường bay tránh vùng cấm")));
    }

    // ----- tra cứu dùng chung -----

    /** Các đơn vị đang cấm bay có ranh giới (đơn vị thiếu ranh giới thì bỏ qua). */
    @Transactional(readOnly = true)
    public List<Ward> activeNoFly() {
        return restrictions.findByNoFlyTrue().stream()
                .map(r -> catalog.find(r.getWardCode()).orElse(null))
                .filter(java.util.Objects::nonNull).toList();
    }

    /** Đơn vị cấm bay chứa điểm này (nếu có). */
    @Transactional(readOnly = true)
    public Optional<Ward> noFlyAt(double lat, double lng) {
        return activeNoFly().stream().filter(w -> w.contains(lat, lng)).findFirst();
    }

    /** Trạm có nằm trong đơn vị cấm bay không. Trạm chưa có tọa độ thì coi như không. */
    @Transactional(readOnly = true)
    public boolean isStationGrounded(Station s) {
        return hasCoordinates(s) && noFlyAt(s.getLatitude(), s.getLongitude()).isPresent();
    }

    /** Id các trạm đang nằm trong đơn vị cấm bay (để loại khỏi gợi ý trạm). */
    @Transactional(readOnly = true)
    public Set<UUID> groundedStationIds() {
        var zones = activeNoFly();
        if (zones.isEmpty()) return Set.of();
        return stations.findAll().stream()
                .filter(s -> hasCoordinates(s) && zones.stream().anyMatch(w -> w.contains(s.getLatitude(), s.getLongitude())))
                .map(Station::getId).collect(Collectors.toSet());
    }

    /** Kiểm tra cặp trạm: mỗi trạm không nằm trong vùng cấm, đường thẳng giữa hai trạm không đi qua vùng cấm. */
    @Transactional(readOnly = true)
    public AirspaceCheck check(UUID pickupId, UUID dropoffId) {
        Station p = stations.findById(pickupId).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        Station d = stations.findById(dropoffId).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        return check(p, d);
    }

    private AirspaceCheck check(Station p, Station d) {
        var zones = activeNoFly();
        if (!hasCoordinates(p) || !hasCoordinates(d)) return AirspaceCheck.ok();
        for (Station s : List.of(p, d)) {
            var inside = zones.stream().filter(w -> w.contains(s.getLatitude(), s.getLongitude())).findFirst();
            if (inside.isPresent()) {
                return AirspaceCheck.blocked(s.getName() + " nằm trong vùng cấm bay " + inside.get().name()
                        + ", không dùng được để gửi hoặc nhận bằng drone", List.of(view(inside.get())));
            }
        }
        var found = route(p.getLatitude(), p.getLongitude(), d.getLatitude(), d.getLongitude());
        if (found.isPresent()) return AirspaceCheck.ok(RouteView.of(found.get()));
        return AirspaceCheck.blocked("Không tìm được đường bay từ " + p.getName() + " tới " + d.getName()
                + " mà tránh được vùng cấm bay", List.of());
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

    /** Danh sách mọi đơn vị kèm trạng thái cấm bay và số trạm bên trong. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public List<WardRestrictionView> wards() {
        Map<String, WardFlightRestriction> set = restrictions.findAll().stream()
                .collect(Collectors.toMap(WardFlightRestriction::getWardCode, Function.identity()));
        var all = stations.findAll();
        return catalog.all().stream()
                .map(w -> WardRestrictionView.of(w, set.get(w.code()), stationsInside(w, all)))
                .sorted(Comparator.comparing(WardRestrictionView::noFly).reversed()
                        .thenComparing(WardRestrictionView::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /** Bật/tắt cấm bay cho một đơn vị, ghi nhật ký hệ thống. Trả về trạng thái mới kèm các trạm bị ảnh hưởng. */
    @Transactional
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public WardRestrictionView set(UUID actorId, String code, WardRestrictionInput input) {
        Ward ward = catalog.find(code).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND,
                "Không tìm thấy phường/xã có mã " + code));
        String note = input.note() == null || input.note().isBlank() ? null : input.note().strip();
        var now = clock.instant();
        var row = restrictions.findById(code).orElse(null);
        if (row == null) row = new WardFlightRestriction(code, ward.name(), input.noFly(), note, actorId, now);
        else row.set(input.noFly(), note, actorId, now);
        restrictions.saveAndFlush(row);
        audit.record(actorId, input.noFly() ? "NO_FLY_ZONE_ENABLED" : "NO_FLY_ZONE_DISABLED", "WARD", code,
                ward.name() + (note == null ? "" : " · " + note));
        return WardRestrictionView.of(ward, row, stationsInside(ward, stations.findAll()));
    }

    // ----- hỗ trợ -----

    private static List<String> stationsInside(Ward w, List<Station> all) {
        return all.stream().filter(s -> hasCoordinates(s) && w.contains(s.getLatitude(), s.getLongitude()))
                .map(Station::getName).sorted().toList();
    }

    static NoFlyZoneView view(Ward w) {
        return new NoFlyZoneView(w.code(), w.name(), w.polygons());
    }

    private static boolean hasCoordinates(Station s) {
        return Double.isFinite(s.getLatitude()) && Double.isFinite(s.getLongitude())
                && !(s.getLatitude() == 0 && s.getLongitude() == 0);
    }
}

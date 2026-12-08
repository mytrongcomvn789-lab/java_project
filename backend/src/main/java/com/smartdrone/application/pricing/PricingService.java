package com.smartdrone.application.pricing;

import java.util.UUID;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.packages.dto.PackageInput;
import com.smartdrone.domain.entity.PricingPolicy;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.StationStatus;
import com.smartdrone.infrastructure.persistence.PricingPolicyRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;

@Service
public class PricingService {
    private final PricingPolicyRepository policies;
    private final StationRepository stations;
    private final AuditService audit;
    public PricingService(PricingPolicyRepository policies, StationRepository stations, AuditService audit) {
        this.policies = policies; this.stations = stations; this.audit = audit;
    }

    /** Bảng giá đang áp dụng; chưa có trong DB thì dùng bảng giá demo mặc định. */
    @Transactional(readOnly = true)
    public PricingPolicy currentPolicy() { return policies.findById(1).orElseGet(PricingPolicy::demoDefault); }

    /** Cập nhật bảng giá sau khi kiểm tra khoảng giá trị hợp lệ, ghi audit. */
    @Transactional
    public PricingPolicy updatePolicy(long base, long medium, long bulky, long perKm) {
        if (base < 0 || medium < 0 || bulky < medium || perKm < 0 || base > 1_000_000
                || bulky > 1_000_000 || perKm > 100_000) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Bảng giá không hợp lệ");
        }
        var policy = policies.findById(1).orElseGet(PricingPolicy::demoDefault);
        policy.update(base, medium, bulky, perKm);
        policy = policies.save(policy);
        audit.recordForCurrentUser("PRICING_POLICY_UPDATED", "PRICING_POLICY", "1",
                "revision=" + policy.getRevision() + ", base=" + base + ", medium=" + medium
                        + ", bulky=" + bulky + ", perKm=" + perKm);
        return policy;
    }

    /** Báo giá đơn: phí cơ bản + phí theo loại kiện + phí theo km giữa hai trạm. */
    @Transactional(readOnly = true)
    public PriceQuote quote(double fromLat, double fromLon, double toLat, double toLon,
                            UUID pickupId, UUID dropoffId, PackageInput pkg) {
        PricingPolicy p = currentPolicy();
        String tier = tier(pkg);
        long category = tier.equals("SMALL") ? 0 : tier.equals("MEDIUM") ? p.getMediumFee() : p.getBulkyFee();
        RouteDistance route = routeDistance(pickupId, dropoffId);
        double km = route.km();
        long distanceFee = distanceFee(km, p.getPerKmFee());
        return new PriceQuote(tier, Math.round(km * 100.0) / 100.0, p.getBaseFee(), category,
                distanceFee, p.getBaseFee() + category + distanceFee, p.getPerKmFee(), p.getRevision(),
                route.approximate(), route.pickupName(), route.dropoffName());
    }

    /** Đổi trạm giữ nguyên đơn giá mà khách đã được báo, không dùng bảng giá mới. */
    @Transactional(readOnly = true)
    public PriceQuote reprice(PriceQuote original, double fromLat, double fromLon,
                              double toLat, double toLon, UUID pickupId, UUID dropoffId) {
        RouteDistance route = routeDistance(pickupId, dropoffId);
        long distanceFee = distanceFee(route.km(), original.perKmFee());
        return new PriceQuote(original.tier(), Math.round(route.km() * 100.0) / 100.0,
                original.baseFee(), original.categoryFee(), distanceFee,
                original.baseFee() + original.categoryFee() + distanceFee,
                original.perKmFee(), original.policyRevision(), route.approximate(),
                route.pickupName(), route.dropoffName());
    }

    /** First 5 km use the configured rate; the next 10 km use 75%, then 50%. */
    static long distanceFee(double km, long firstBandRate) {
        if (!Double.isFinite(km) || km < 0 || firstBandRate < 0)
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Khoảng cách hoặc đơn giá không hợp lệ");
        double raw = Math.min(km, 5) * firstBandRate
                + Math.min(Math.max(km - 5, 0), 10) * firstBandRate * 0.75
                + Math.max(km - 15, 0) * firstBandRate * 0.5;
        return (long) Math.ceil(raw / 1000.0) * 1000;
    }

    private record RouteDistance(double km, boolean approximate, String pickupName, String dropoffName) { }

    public record StationDistance(String firstStationName, String secondStationName,
                                  Double distanceKm, Long distanceFee) { }

    /** Every unordered pair of active stations; a pair without coordinates cannot be priced. */
    @Transactional(readOnly = true)
    public List<StationDistance> stationDistances() {
        List<Station> active = stations.findByStatus(StationStatus.ACTIVE).stream()
                .sorted(Comparator.comparing(Station::getName).thenComparing(Station::getId)).toList();
        long rate = currentPolicy().getPerKmFee();
        List<StationDistance> pairs = new ArrayList<>();
        for (int i = 0; i < active.size(); i++) {
            for (int j = i + 1; j < active.size(); j++) {
                Station a = active.get(i), b = active.get(j);
                if (!hasCoordinates(a) || !hasCoordinates(b)) {
                    pairs.add(new StationDistance(a.getName(), b.getName(), null, null));
                    continue;
                }
                double km = haversine(a.getLatitude(), a.getLongitude(), b.getLatitude(), b.getLongitude());
                pairs.add(new StationDistance(a.getName(), b.getName(),
                        Math.round(km * 100.0) / 100.0, distanceFee(km, rate)));
            }
        }
        return pairs;
    }

    /** Khoảng cách giữa trạm gửi và trạm nhận; thiếu tọa độ thì ước lượng và đánh dấu giá gần đúng. */
    private RouteDistance routeDistance(UUID pickupId, UUID dropoffId) {
        if (pickupId == null || dropoffId == null)
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Cần chọn đủ hai trạm để tính cước");
        if (pickupId == null || dropoffId == null)
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Cần chọn đủ hai trạm để tính cước");
        if (pickupId.equals(dropoffId))
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Trạm gửi và trạm nhận phải khác nhau");
        Station pickup = stations.findById(pickupId).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        Station dropoff = stations.findById(dropoffId).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        if (pickup.getStatus() != StationStatus.ACTIVE || dropoff.getStatus() != StationStatus.ACTIVE)
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Hai trạm phải đang hoạt động");
        if (!hasCoordinates(pickup) || !hasCoordinates(dropoff))
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Trạm chưa có tọa độ để tính cước");
        double km = haversine(pickup.getLatitude(), pickup.getLongitude(),
                dropoff.getLatitude(), dropoff.getLongitude());
        return new RouteDistance(km, false, pickup.getName(), dropoff.getName());
    }

    /**
     * Phân loại kiện (SMALL, MEDIUM, BULKY) theo khối lượng tính cước (lớn hơn giữa cân thật và thể tích quy đổi) và
     * cạnh dài nhất.
     */
    public static String tier(PackageInput pkg) {
        double volume = pkg.lengthCm() * pkg.widthCm() * pkg.heightCm();
        double chargeableKg = Math.max(pkg.weightGrams() / 1000.0, volume / 5000.0);
        double side = Math.max(pkg.lengthCm(), Math.max(pkg.widthCm(), pkg.heightCm()));
        if (chargeableKg <= 1 && side <= 30) return "SMALL";
        if (chargeableKg <= 3 && side <= 50) return "MEDIUM";
        return "BULKY";
    }

    /** Trạm có tọa độ dùng được không (số hữu hạn và khác điểm 0,0). */
    private static boolean hasCoordinates(Station s) {
        return Double.isFinite(s.getLatitude()) && Double.isFinite(s.getLongitude())
                && !(s.getLatitude() == 0 && s.getLongitude() == 0);
    }
    /** Khoảng cách đường chim bay (km) giữa hai tọa độ theo công thức haversine. */
    private static double haversine(double a, double b, double c, double d) {
        double x = Math.toRadians(c - a), y = Math.toRadians(d - b);
        double h = Math.pow(Math.sin(x / 2), 2) + Math.cos(Math.toRadians(a))
                * Math.cos(Math.toRadians(c)) * Math.pow(Math.sin(y / 2), 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h));
    }
}

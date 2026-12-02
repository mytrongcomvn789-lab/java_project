package com.smartdrone.application.pricing;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.packages.dto.PackageInput;
import com.smartdrone.domain.entity.PricingPolicy;
import com.smartdrone.domain.entity.Station;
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

    @Transactional(readOnly = true)
    public PricingPolicy currentPolicy() { return policies.findById(1).orElseGet(PricingPolicy::demoDefault); }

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

    @Transactional(readOnly = true)
    public PriceQuote quote(double fromLat, double fromLon, double toLat, double toLon,
                            UUID pickupId, UUID dropoffId, PackageInput pkg) {
        PricingPolicy p = currentPolicy();
        String tier = tier(pkg);
        long category = tier.equals("SMALL") ? 0 : tier.equals("MEDIUM") ? p.getMediumFee() : p.getBulkyFee();
        RouteDistance route = routeDistance(fromLat, fromLon, toLat, toLon, pickupId, dropoffId);
        double km = route.km();
        long distanceFee = (long) Math.ceil(km * p.getPerKmFee() / 1000.0) * 1000;
        return new PriceQuote(tier, Math.round(km * 100.0) / 100.0, p.getBaseFee(), category,
                distanceFee, p.getBaseFee() + category + distanceFee, p.getPerKmFee(), p.getRevision(), route.approximate());
    }

    /** Đổi trạm giữ nguyên đơn giá mà khách đã được báo, không dùng bảng giá mới. */
    @Transactional(readOnly = true)
    public PriceQuote reprice(PriceQuote original, double fromLat, double fromLon,
                              double toLat, double toLon, UUID pickupId, UUID dropoffId) {
        RouteDistance route = routeDistance(fromLat, fromLon, toLat, toLon, pickupId, dropoffId);
        long distanceFee = (long) Math.ceil(route.km() * original.perKmFee() / 1000.0) * 1000;
        return new PriceQuote(original.tier(), Math.round(route.km() * 100.0) / 100.0,
                original.baseFee(), original.categoryFee(), distanceFee,
                original.baseFee() + original.categoryFee() + distanceFee,
                original.perKmFee(), original.policyRevision(), route.approximate());
    }

    private record RouteDistance(double km, boolean approximate) { }
    private RouteDistance routeDistance(double fromLat, double fromLon, double toLat, double toLon,
                                        UUID pickupId, UUID dropoffId) {
        Station pickup = stations.findById(pickupId).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        Station dropoff = stations.findById(dropoffId).orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
        boolean approximate = !hasCoordinates(pickup) || !hasCoordinates(dropoff);
        double km = approximate ? haversine(fromLat, fromLon, toLat, toLon)
                : haversine(fromLat, fromLon, pickup.getLatitude(), pickup.getLongitude())
                + haversine(pickup.getLatitude(), pickup.getLongitude(), dropoff.getLatitude(), dropoff.getLongitude())
                + haversine(dropoff.getLatitude(), dropoff.getLongitude(), toLat, toLon);
        return new RouteDistance(km, approximate);
    }

    public static String tier(PackageInput pkg) {
        double volume = pkg.lengthCm() * pkg.widthCm() * pkg.heightCm();
        double side = Math.max(pkg.lengthCm(), Math.max(pkg.widthCm(), pkg.heightCm()));
        if (pkg.weightGrams() <= 1000 && side <= 25 && volume <= 8000) return "SMALL";
        if (pkg.weightGrams() <= 3000 && side <= 40 && volume <= 30000) return "MEDIUM";
        return "BULKY";
    }

    private static boolean hasCoordinates(Station s) {
        return Double.isFinite(s.getLatitude()) && Double.isFinite(s.getLongitude())
                && !(s.getLatitude() == 0 && s.getLongitude() == 0);
    }
    private static double haversine(double a, double b, double c, double d) {
        double x = Math.toRadians(c - a), y = Math.toRadians(d - b);
        double h = Math.pow(Math.sin(x / 2), 2) + Math.cos(Math.toRadians(a))
                * Math.cos(Math.toRadians(c)) * Math.pow(Math.sin(y / 2), 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h));
    }
}

package com.smartdrone.application.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import org.junit.jupiter.api.Test;
import com.smartdrone.application.packages.dto.PackageInput;

class PricingServiceTest {
    private PackageInput pkg(int grams, double length, double width, double height) {
        return new PackageInput("Kiện thử", grams, length, width, height, List.of());
    }

    @Test void assignsTierByWeightSideAndVolumeBoundaries() {
        assertEquals("SMALL", PricingService.tier(pkg(1000, 25, 20, 10)));
        assertEquals("MEDIUM", PricingService.tier(pkg(1001, 25, 20, 10)));
        assertEquals("MEDIUM", PricingService.tier(pkg(1000, 30, 20, 10)));
        assertEquals("MEDIUM", PricingService.tier(pkg(1000, 20, 20, 20))); // 1.6 kg by volume
        assertEquals("MEDIUM", PricingService.tier(pkg(3000, 25, 20, 10)));
        assertEquals("BULKY", PricingService.tier(pkg(3001, 25, 20, 10)));
        assertEquals("BULKY", PricingService.tier(pkg(1000, 50, 50, 50)));
    }

    @Test void distanceRateFallsByBandButTotalNeverFalls() {
        assertEquals(20_000, PricingService.distanceFee(5, 4000));
        assertEquals(23_000, PricingService.distanceFee(6, 4000));
        assertEquals(50_000, PricingService.distanceFee(15, 4000));
        assertEquals(52_000, PricingService.distanceFee(16, 4000));
        assertEquals(41_000, PricingService.distanceFee(12, 4000));
        assertEquals(0, PricingService.distanceFee(0, 4000));
    }
}

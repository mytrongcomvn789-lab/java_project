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
        assertEquals("SMALL", PricingService.tier(pkg(1000, 20, 20, 20)));
        assertEquals("MEDIUM", PricingService.tier(pkg(1001, 20, 20, 20)));
        assertEquals("MEDIUM", PricingService.tier(pkg(3000, 30, 30, 30)));
        assertEquals("BULKY", PricingService.tier(pkg(3001, 30, 30, 30)));
        assertEquals("BULKY", PricingService.tier(pkg(1000, 41, 20, 20)));
        assertEquals("BULKY", PricingService.tier(pkg(1000, 40, 40, 20)));
    }
}

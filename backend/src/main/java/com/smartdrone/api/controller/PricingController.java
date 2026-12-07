package com.smartdrone.api.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;
import com.smartdrone.application.pricing.PricingService;
import com.smartdrone.domain.entity.PricingPolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;

@RestController
@RequestMapping("/v1/pricing")
public class PricingController {
    private final PricingService pricing;
    public PricingController(PricingService pricing) { this.pricing = pricing; }
    public record PolicyView(long revision, long baseFee, long mediumFee, long bulkyFee, long perKmFee) {
        static PolicyView from(PricingPolicy p) {
            return new PolicyView(p.getRevision(), p.getBaseFee(), p.getMediumFee(),
                    p.getBulkyFee(), p.getPerKmFee());
        }
    }
    public record UpdatePolicy(@Min(0) long baseFee, @Min(0) long mediumFee,
                               @Min(0) long bulkyFee, @Min(0) long perKmFee) { }
    @GetMapping("/policy")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<PolicyView> current() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(PolicyView.from(pricing.currentPolicy()));
    }
    @GetMapping("/station-distances")
    @PreAuthorize("hasAnyRole('DISPATCHER','LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public ResponseEntity<List<PricingService.StationDistance>> stationDistances() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(pricing.stationDistances());
    }

    @PutMapping("/policy")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ResponseEntity<PolicyView> update(@Valid @RequestBody UpdatePolicy request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(PolicyView.from(pricing.updatePolicy(request.baseFee(), request.mediumFee(),
                        request.bulkyFee(), request.perKmFee())));
    }
}

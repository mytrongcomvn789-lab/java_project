package com.smartdrone.application.advice;

import java.time.Instant;
import java.util.UUID;

import com.smartdrone.application.airspace.dto.RouteView;

/**
 * Một phương án cặp trạm cho điều phối viên. label là A, B, C... theo thứ hạng (A tốt nhất).
 * price/priceChange là null với đơn cũ chưa có giá. loadPercent là tải của trạm bận hơn trong khung giờ,
 * chưa tính đơn này.
 */
public record DispatchOption(
        String label,
        UUID pickupStationId, String pickupStationName,
        UUID dropoffStationId, String dropoffStationName,
        Double pickupDistanceKm, Double dropoffDistanceKm,
        double flightKm, boolean detour,
        int groundToPickupMinutes, int flightMinutes, int groundFromDropoffMinutes,
        Instant slotStart, Instant slotEnd, Instant estimatedDeliveryAt,
        Long price, Long priceChange, boolean needsCustomerConsent,
        int loadPercent, boolean current, RouteView route) {

    /** Bản sao mang nhãn thứ hạng. */
    DispatchOption withLabel(String newLabel) {
        return new DispatchOption(newLabel, pickupStationId, pickupStationName, dropoffStationId, dropoffStationName,
                pickupDistanceKm, dropoffDistanceKm, flightKm, detour, groundToPickupMinutes, flightMinutes,
                groundFromDropoffMinutes, slotStart, slotEnd, estimatedDeliveryAt, price, priceChange,
                needsCustomerConsent, loadPercent, current, route);
    }

    /** Tổng thời gian đi đường bộ ở hai đầu. */
    int groundMinutes() {
        return groundToPickupMinutes + groundFromDropoffMinutes;
    }
}

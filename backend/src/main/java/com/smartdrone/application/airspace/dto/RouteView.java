package com.smartdrone.application.airspace.dto;

import java.util.List;

import com.smartdrone.application.airspace.FlightRoutePlanner;

/**
 * Đường bay giữa hai điểm: waypoints = [kinh độ, vĩ độ] từ đi tới đến. detour = phải bay vòng tránh vùng cấm.
 * allowed = false khi không có đường (reason nói lý do), lúc đó waypoints rỗng.
 */
public record RouteView(boolean allowed, String reason, List<double[]> waypoints, double distanceKm,
                        double straightKm, boolean detour) {
    public static RouteView of(FlightRoutePlanner.Route r) {
        return new RouteView(true, null, r.waypoints(), round(r.km()), round(r.straightKm()), r.detour());
    }

    public static RouteView none(String reason) {
        return new RouteView(false, reason, List.of(), 0, 0, false);
    }

    private static double round(double km) { return Math.round(km * 100.0) / 100.0; }
}

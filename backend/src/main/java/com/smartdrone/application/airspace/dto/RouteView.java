package com.smartdrone.application.airspace.dto;

import java.util.List;

/**
 * Đường bay giữa hai điểm: waypoints = [kinh độ, vĩ độ] từ đi tới đến. detour = phải bay vòng tránh vùng cấm.
 * allowed = false khi không được bay (reason nói lý do). status: DIRECT, DETOUR hoặc BLOCKED;
 * minutes: số phút bay dự kiến theo vận tốc cấu hình (0 khi không được bay).
 */
public record RouteView(boolean allowed, String reason, List<double[]> waypoints, double distanceKm,
                        double straightKm, boolean detour, String status, long minutes) {
    public static RouteView of(RoutePlan plan, double speedKmh) {
        boolean allowed = !plan.blocked();
        return new RouteView(allowed, plan.reason(), plan.waypoints(), round(plan.km()), round(plan.straightKm()),
                plan.status() == RoutePlan.Status.DETOUR, plan.status().name(),
                allowed ? (long) Math.ceil(plan.km() / speedKmh * 60.0) : 0);
    }

    private static double round(double km) { return Math.round(km * 100.0) / 100.0; }
}

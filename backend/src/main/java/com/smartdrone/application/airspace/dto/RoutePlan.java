package com.smartdrone.application.airspace.dto;

import java.util.List;

/**
 * Kết quả tìm đường giữa hai điểm. DIRECT: bay thẳng; DETOUR: bay vòng tránh vùng cấm; BLOCKED: không được bay
 * (reason nói lý do). km là độ dài đường bay (đường thẳng nếu DIRECT); waypoints = [kinh độ, vĩ độ].
 * Khi BLOCKED vì đường vòng quá dài, km và waypoints vẫn là đường vòng đã tìm được, để hiển thị.
 */
public record RoutePlan(Status status, double km, double straightKm, List<double[]> waypoints, String reason) {
    public enum Status { DIRECT, DETOUR, BLOCKED }

    public boolean blocked() { return status == Status.BLOCKED; }

    public static RoutePlan blocked(String reason) {
        return new RoutePlan(Status.BLOCKED, 0, 0, List.of(), reason);
    }
}

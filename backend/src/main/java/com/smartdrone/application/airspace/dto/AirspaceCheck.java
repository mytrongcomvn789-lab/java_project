package com.smartdrone.application.airspace.dto;

import java.util.List;

/** Kết quả kiểm tra một cặp trạm: được bay không, lý do (tiếng Việt), vùng cấm liên quan và đường bay nếu có. */
public record AirspaceCheck(boolean allowed, String reason, List<NoFlyZoneView> zones, RouteView route) {
    public static AirspaceCheck ok() { return new AirspaceCheck(true, null, List.of(), null); }
    public static AirspaceCheck ok(RouteView route) { return new AirspaceCheck(true, null, List.of(), route); }
    public static AirspaceCheck blocked(String reason, List<NoFlyZoneView> zones) {
        return new AirspaceCheck(false, reason, zones, null);
    }
}

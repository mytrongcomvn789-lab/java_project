package com.smartdrone.application.airspace;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.smartdrone.application.airspace.WardBoundaryCatalog.Ward;

/** Đồ thị tầm nhìn + Dijkstra: né đúng vùng cấm, đường không cắt vùng cấm, dùng được với ranh giới thật. */
class FlightRoutePlannerTest {
    static List<Ward> noFly;
    static FlightRoutePlanner real;

    @BeforeAll
    static void loadRealZones() throws Exception {
        Set<String> names;
        try (var r = new BufferedReader(new InputStreamReader(
                FlightRoutePlannerTest.class.getResourceAsStream("/seed/hcm-no-fly-wards.txt"), StandardCharsets.UTF_8))) {
            names = r.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .map(FlightRoutePlannerTest::key).collect(Collectors.toSet());
        }
        noFly = new WardBoundaryCatalog().all().stream().filter(w -> names.contains(key(w.name()))).toList();
        real = FlightRoutePlanner.build(noFly, 150, 40);
    }

    static String key(String n) {
        return java.text.Normalizer.normalize(n.strip(), java.text.Normalizer.Form.NFC).toLowerCase()
                .replaceFirst("^(phường|xã|đặc khu) ", "");
    }

    /** Một vùng cấm hình vuông ~2,2 km cạnh, quanh (10.8, 106.7). */
    static Ward square() {
        double[][][] poly = {{{106.69, 10.79}, {106.71, 10.79}, {106.71, 10.81}, {106.69, 10.81}, {106.69, 10.79}}};
        return new Ward("SQ", "Vùng vuông", List.<double[][][]>of(poly), List.<double[]>of(PlanarGeometry.bbox(poly)));
    }

    @Test
    void khongCoVungCamThiBayThang() {
        var p = FlightRoutePlanner.build(List.of(), 150, 40);
        var r = p.route(10.80, 106.60, 10.80, 106.80).orElseThrow();
        assertFalse(r.detour());
        assertEquals(2, r.waypoints().size());
    }

    @Test
    void neVungVuongVaDaiHonDuongThang() {
        var zone = square();
        var p = FlightRoutePlanner.build(List.of(zone), 150, 40);
        var r = p.route(10.80, 106.66, 10.80, 106.74).orElseThrow();
        assertTrue(r.detour());
        assertTrue(r.km() > r.straightKm());
        assertTrue(r.km() < r.straightKm() * 1.5, "vòng qua góc, không đi quá xa: " + r.km());
        assertNoSegmentEnters(r, List.of(zone));
        // đường đối xứng nên đi qua đúng 2 góc của khối đã nới rộng
        assertEquals(4, r.waypoints().size());
    }

    @Test
    void diemDauHoacCuoiTrongVungCamThiKhongCoDuong() {
        var p = FlightRoutePlanner.build(List.of(square()), 150, 40);
        assertTrue(p.route(10.80, 106.70, 10.80, 106.80).isEmpty());
        assertTrue(p.insideZone(10.80, 106.70));
    }

    @Test
    void khoangDemBaoNgoaiVungCam() {
        var zone = square();
        var rings = FlightRoutePlanner.build(List.of(zone), 150, 40).bufferRings();
        assertEquals(1, rings.size());
        assertTrue(rings.getFirst().size() >= 5);
        assertTrue(rings.getFirst().stream().noneMatch(p -> zone.contains(p[1], p[0])), "biên đệm nằm ngoài vùng cấm");
        assertTrue(FlightRoutePlanner.build(List.of(), 150, 40).bufferRings().isEmpty());
    }

    @Test
    void ranhGioiThatCuaPhuongCamBay() {
        assertEquals(63, noFly.size(), "đủ 63 phường/xã/đặc khu cấm bay có ranh giới");
        assertTrue(real.cornerCount() > 0);
        // Hai cặp trạm phường thật: cả hai trạm ngoài vùng cấm, đường thẳng đi qua vùng cấm.
        double[][] pairs = {
                {10.94911, 106.738777, 10.7981, 106.808385},   // An Phú -> Long Trường
                {10.769879, 106.774691, 10.811931, 106.859645}, // Cát Lái -> Long Phước
        };
        for (double[] q : pairs) {
            long t0 = System.nanoTime();
            var r = real.route(q[0], q[1], q[2], q[3]).orElseThrow();
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertTrue(r.detour());
            assertTrue(r.km() >= r.straightKm());
            assertNoSegmentEnters(r, noFly);
            assertTrue(ms < 5000, "tìm đường quá chậm: " + ms + " ms");
        }
        // Trạm Sài Gòn nằm trong vùng cấm: không có đường.
        assertTrue(real.route(10.779197, 106.699928, 10.756139, 106.693623).isEmpty());
    }

    private static void assertNoSegmentEnters(FlightRoutePlanner.Route r, List<Ward> zones) {
        var w = r.waypoints();
        for (int i = 1; i < w.size(); i++) {
            double[] a = w.get(i - 1), b = w.get(i);
            for (Ward z : zones) {
                assertFalse(z.crossedBy(a[1], a[0], b[1], b[0]),
                        "đoạn " + i + " đi vào " + z.name());
            }
        }
    }
}

package com.smartdrone.application.airspace;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class PlanarGeometryTest {
    // Hình vuông 0..10 có lỗ 4..6 ở giữa.
    private static final double[][][] SQUARE_WITH_HOLE = {
            {{0, 0}, {10, 0}, {10, 10}, {0, 10}, {0, 0}},
            {{4, 4}, {6, 4}, {6, 6}, {4, 6}, {4, 4}},
    };

    @Test
    void diemTrongNgoaiVaTrongLo() {
        assertTrue(PlanarGeometry.contains(SQUARE_WITH_HOLE, 2, 2));
        assertFalse(PlanarGeometry.contains(SQUARE_WITH_HOLE, 5, 5), "nằm trong lỗ thì không thuộc vùng");
        assertFalse(PlanarGeometry.contains(SQUARE_WITH_HOLE, 12, 5));
        assertTrue(PlanarGeometry.contains(SQUARE_WITH_HOLE, 10, 5), "trên biên tính là trong");
    }

    @Test
    void doanThangCatQuaVungDuDaiHaiDauNamNgoai() {
        assertTrue(PlanarGeometry.segmentHits(SQUARE_WITH_HOLE, -5, 2, 15, 2));
        assertTrue(PlanarGeometry.segmentHits(SQUARE_WITH_HOLE, -1, -1, 11, 11), "đi chéo qua cả lỗ vẫn chạm vùng");
        assertFalse(PlanarGeometry.segmentHits(SQUARE_WITH_HOLE, -5, 12, 15, 12));
        assertFalse(PlanarGeometry.segmentHits(SQUARE_WITH_HOLE, 4.5, 4.5, 5.5, 5.5), "nằm gọn trong lỗ");
        assertTrue(PlanarGeometry.segmentHits(SQUARE_WITH_HOLE, -5, 0, 15, 0), "chạy dọc biên là chạm vùng");
    }

    @Test
    void khungBao() {
        assertArrayEquals(new double[] {0, 0, 10, 10}, PlanarGeometry.bbox(SQUARE_WITH_HOLE));
        double[] b = PlanarGeometry.bbox(SQUARE_WITH_HOLE);
        assertTrue(PlanarGeometry.bboxTouches(b, -5, 5, 15, 5));
        assertFalse(PlanarGeometry.bboxTouches(b, 11, 11, 20, 20));
    }
}

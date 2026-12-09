package com.smartdrone.application.airspace;

/**
 * Hình học phẳng cho vùng cấm bay, tính thẳng trên [kinh độ, vĩ độ]. Ở phạm vi một thành phố, đổi sang mét chỉ là
 * co giãn một trục, không làm đổi kết quả "điểm trong đa giác" hay "hai đoạn cắt nhau", nên không cần chiếu tọa độ.
 *
 * Đa giác = danh sách vòng; vòng đầu là biên ngoài, các vòng sau là lỗ. Dùng quy tắc chẵn-lẻ nên lỗ tự được trừ ra.
 */
public final class PlanarGeometry {
    private PlanarGeometry() { }

    /** Điểm (lng, lat) có nằm trong đa giác không (trên biên tính là trong). */
    public static boolean contains(double[][][] polygon, double lng, double lat) {
        boolean inside = false;
        for (double[][] ring : polygon) {
            for (int i = 0, j = ring.length - 1; i < ring.length; j = i++) {
                double xi = ring[i][0], yi = ring[i][1], xj = ring[j][0], yj = ring[j][1];
                if (onSegment(xi, yi, xj, yj, lng, lat)) return true;
                if ((yi > lat) != (yj > lat) && lng < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside;
            }
        }
        return inside;
    }

    /** Đoạn thẳng A→B có đi vào đa giác không: một đầu nằm trong, hoặc cắt một cạnh bất kỳ. */
    public static boolean segmentHits(double[][][] polygon, double aLng, double aLat, double bLng, double bLat) {
        if (contains(polygon, aLng, aLat) || contains(polygon, bLng, bLat)) return true;
        for (double[][] ring : polygon) {
            for (int i = 0, j = ring.length - 1; i < ring.length; j = i++) {
                if (segmentsIntersect(aLng, aLat, bLng, bLat, ring[j][0], ring[j][1], ring[i][0], ring[i][1])) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Khung bao [minLng, minLat, maxLng, maxLat] của đa giác, để loại nhanh trước khi xét chi tiết. */
    public static double[] bbox(double[][][] polygon) {
        double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (double[][] ring : polygon) {
            for (double[] p : ring) {
                b[0] = Math.min(b[0], p[0]); b[1] = Math.min(b[1], p[1]);
                b[2] = Math.max(b[2], p[0]); b[3] = Math.max(b[3], p[1]);
            }
        }
        return b;
    }

    /** Khung bao của đoạn A→B có chạm khung bao b không. */
    public static boolean bboxTouches(double[] b, double aLng, double aLat, double bLng, double bLat) {
        return Math.max(aLng, bLng) >= b[0] && Math.min(aLng, bLng) <= b[2]
                && Math.max(aLat, bLat) >= b[1] && Math.min(aLat, bLat) <= b[3];
    }

    /** Hai đoạn P1P2 và P3P4 có điểm chung không (kể cả chạm đầu mút, trùng phương). */
    static boolean segmentsIntersect(double x1, double y1, double x2, double y2,
                                     double x3, double y3, double x4, double y4) {
        double d1 = cross(x3, y3, x4, y4, x1, y1), d2 = cross(x3, y3, x4, y4, x2, y2);
        double d3 = cross(x1, y1, x2, y2, x3, y3), d4 = cross(x1, y1, x2, y2, x4, y4);
        if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) return true;
        return (d1 == 0 && onSegment(x3, y3, x4, y4, x1, y1)) || (d2 == 0 && onSegment(x3, y3, x4, y4, x2, y2))
                || (d3 == 0 && onSegment(x1, y1, x2, y2, x3, y3)) || (d4 == 0 && onSegment(x1, y1, x2, y2, x4, y4));
    }

    private static double cross(double ax, double ay, double bx, double by, double px, double py) {
        return (bx - ax) * (py - ay) - (by - ay) * (px - ax);
    }

    private static boolean onSegment(double ax, double ay, double bx, double by, double px, double py) {
        return cross(ax, ay, bx, by, px, py) == 0
                && Math.min(ax, bx) <= px && px <= Math.max(ax, bx)
                && Math.min(ay, by) <= py && py <= Math.max(ay, by);
    }
}

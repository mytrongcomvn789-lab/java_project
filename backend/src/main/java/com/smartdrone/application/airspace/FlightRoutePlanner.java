package com.smartdrone.application.airspace;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;

/**
 * Tìm đường bay ngắn nhất né vùng cấm bằng ĐỒ THỊ TẦM NHÌN + DIJKSTRA.
 *
 * <ol>
 *   <li>Đổi tọa độ sang mét (chiếu phẳng quanh TP.HCM), gộp mọi phường cấm bay thành một khối,
 *       nới rộng thêm {@code bufferMeters} làm khoảng đệm an toàn rồi giản lược bớt điểm.</li>
 *   <li>Đỉnh của đồ thị: điểm đi, điểm đến và các GÓC LỒI của khối cấm (đường ngắn nhất né chướng ngại
 *       vật đa giác chỉ có thể rẽ tại các góc lồi).</li>
 *   <li>Cạnh: hai đỉnh "nhìn thấy nhau", tức đoạn thẳng nối chúng không đi vào trong khối cấm.
 *       Trọng số = độ dài đoạn (mét).</li>
 *   <li>Dijkstra có thêm heuristic khoảng cách thẳng tới đích (tức A*): heuristic không bao giờ vượt quá
 *       quãng đường thật nên kết quả vẫn là đường ngắn nhất, chỉ phải xét ít đỉnh hơn.</li>
 * </ol>
 * Cạnh giữa các góc được tính lần đầu cần tới rồi nhớ lại cho các lần tìm sau. Lớp này không đổi sau khi dựng,
 * ngoài bộ nhớ đệm cạnh (an toàn đa luồng).
 */
public final class FlightRoutePlanner {
    /** Một đường bay: các điểm [kinh độ, vĩ độ] từ đi tới đến, độ dài (km) và có phải bay vòng không. */
    public record Route(List<double[]> waypoints, double km, double straightKm, boolean detour) { }

    private static final double LAT0 = 10.8, LNG0 = 106.7;               // gốc chiếu phẳng (giữa TP.HCM)
    private static final double KY = 110_574.0;                          // mét / độ vĩ
    private static final double KX = 111_320.0 * Math.cos(Math.toRadians(LAT0)); // mét / độ kinh tại LAT0
    private static final double INSET = 0.5;                             // mét: đoạn chạy sát biên không tính là đi vào
    private static final GeometryFactory GF = new GeometryFactory();

    private final PreparedGeometry blocked;   // khối cấm đã nới rộng (thu vào 0,5 m) — đoạn bay không được cắt
    private final PreparedGeometry raw;       // khối cấm gốc (thu vào 0,5 m) — dùng cho đoạn đầu/cuối khi trạm nằm trong khoảng đệm
    private final PreparedGeometry buffered;  // khối cấm đã nới rộng — để biết một điểm có nằm trong khoảng đệm không
    private final Coordinate[] corners;       // góc lồi của khối cấm (mét)
    private final Geometry obstacle;          // khối cấm đã nới rộng (mét)
    private final Map<Integer, int[]> edges = new ConcurrentHashMap<>();

    private FlightRoutePlanner(Geometry rawUnion, Geometry obstacle, Coordinate[] corners) {
        var pf = PreparedGeometryFactory.prepare(rawUnion.isEmpty() ? rawUnion : rawUnion.buffer(-INSET));
        this.raw = pf;
        this.blocked = PreparedGeometryFactory.prepare(obstacle.isEmpty() ? obstacle : obstacle.buffer(-INSET));
        this.buffered = PreparedGeometryFactory.prepare(obstacle);
        this.corners = corners;
        this.obstacle = obstacle;
    }

    /** Dựng từ các phường đang cấm bay. bufferMeters: khoảng đệm; simplifyMeters: sai số giản lược (nhỏ hơn đệm). */
    public static FlightRoutePlanner build(List<WardBoundaryCatalog.Ward> zones, double bufferMeters, double simplifyMeters) {
        var parts = new ArrayList<Geometry>();
        for (var ward : zones) {
            for (double[][][] poly : ward.polygons()) {
                Polygon p = polygon(poly);
                if (p != null) parts.add(p.isValid() ? p : p.buffer(0));
            }
        }
        if (parts.isEmpty()) {
            Geometry empty = GF.createPolygon();
            return new FlightRoutePlanner(empty, empty, new Coordinate[0]);
        }
        Geometry union = UnaryUnionOp.union(parts);
        Geometry obstacle = TopologyPreservingSimplifier.simplify(union.buffer(bufferMeters, 4), simplifyMeters);
        return new FlightRoutePlanner(union, obstacle, convexCorners(obstacle));
    }

    /** Biên của khối cấm đã nới rộng (khoảng đệm), mỗi vòng là danh sách [kinh độ, vĩ độ]; để vẽ lên bản đồ. */
    public List<List<double[]>> bufferRings() {
        var out = new ArrayList<List<double[]>>();
        for (int i = 0; i < obstacle.getNumGeometries(); i++) {
            if (!(obstacle.getGeometryN(i) instanceof Polygon p) || p.isEmpty()) continue;
            out.add(ringLngLat(p.getExteriorRing().getCoordinates()));
            for (int h = 0; h < p.getNumInteriorRing(); h++) out.add(ringLngLat(p.getInteriorRingN(h).getCoordinates()));
        }
        return out;
    }

    private static List<double[]> ringLngLat(Coordinate[] ring) {
        return Arrays.stream(ring).map(FlightRoutePlanner::toLngLat).toList();
    }

    /** Số góc lồi (đỉnh đồ thị, chưa gồm điểm đi/đến). */
    public int cornerCount() { return corners.length; }

    /** Điểm (vĩ độ, kinh độ) có nằm trong vùng cấm gốc (chưa tính khoảng đệm) không. */
    public boolean insideZone(double lat, double lng) {
        return raw.contains(GF.createPoint(toMeters(lng, lat)));
    }

    /** Đường bay ngắn nhất từ A tới B né vùng cấm; rỗng nếu không có đường (ví dụ một đầu nằm trong vùng cấm). */
    public Optional<Route> route(double fromLat, double fromLng, double toLat, double toLng) {
        Coordinate s = toMeters(fromLng, fromLat), g = toMeters(toLng, toLat);
        double straight = s.distance(g) / 1000.0;
        if (insideZone(fromLat, fromLng) || insideZone(toLat, toLng)) return Optional.empty();
        boolean sInBuffer = buffered.contains(GF.createPoint(s)), gInBuffer = buffered.contains(GF.createPoint(g));
        if (clearFromEnds(s, sInBuffer, g, gInBuffer)) {
            return Optional.of(new Route(List.of(toLngLat(s), toLngLat(g)), straight, straight, false));
        }

        // Đỉnh 0..n-1: góc lồi; n: điểm đi; n+1: điểm đến.
        int n = corners.length, start = n, goal = n + 1;
        double[] dist = new double[n + 2];
        int[] prev = new int[n + 2];
        Arrays.fill(dist, Double.POSITIVE_INFINITY);
        Arrays.fill(prev, -1);
        boolean[] done = new boolean[n + 2];
        var queue = new PriorityQueue<double[]>((a, b) -> Double.compare(a[0], b[0])); // [dist + heuristic, đỉnh]
        dist[start] = 0;
        queue.add(new double[] {s.distance(g), start});

        while (!queue.isEmpty()) {
            int u = (int) queue.poll()[1];
            if (done[u]) continue;
            done[u] = true;
            if (u == goal) break;
            Coordinate cu = u == start ? s : corners[u];
            // Láng giềng: các góc nhìn thấy được, cộng đích nếu nhìn thấy đích.
            int[] next = u == start ? visibleCorners(s, sInBuffer) : cornerEdges(u);
            for (int v : next) relax(u, v, cu.distance(corners[v]), corners[v].distance(g), dist, prev, done, queue);
            boolean seesGoal = u == start ? clearFromEnds(s, sInBuffer, g, gInBuffer) : clearFromEnds(cu, false, g, gInBuffer);
            if (seesGoal) relax(u, goal, cu.distance(g), 0, dist, prev, done, queue);
        }
        if (prev[goal] < 0) return Optional.empty();

        var path = new ArrayList<double[]>();
        for (int v = goal; v != -1; v = prev[v]) path.add(toLngLat(v == goal ? g : v == start ? s : corners[v]));
        Collections.reverse(path);
        return Optional.of(new Route(List.copyOf(path), dist[goal] / 1000.0, straight, true));
    }

    private static void relax(int u, int v, double w, double h, double[] dist, int[] prev, boolean[] done,
                              PriorityQueue<double[]> queue) {
        if (done[v] || dist[u] + w >= dist[v]) return;
        dist[v] = dist[u] + w;
        prev[v] = u;
        queue.add(new double[] {dist[v] + h, v});
    }

    /** Cạnh từ góc i tới các góc khác: tính lần đầu rồi nhớ. */
    private int[] cornerEdges(int i) {
        return edges.computeIfAbsent(i, k -> {
            var out = new ArrayList<Integer>();
            for (int j = 0; j < corners.length; j++) {
                if (j != k && clear(corners[k], corners[j])) out.add(j);
            }
            return out.stream().mapToInt(Integer::intValue).toArray();
        });
    }

    private int[] visibleCorners(Coordinate p, boolean inBuffer) {
        var out = new ArrayList<Integer>();
        for (int j = 0; j < corners.length; j++) {
            if (inBuffer ? clearRaw(p, corners[j]) : clear(p, corners[j])) out.add(j);
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Đoạn nối có điểm đầu/cuối là trạm: trạm nằm trong khoảng đệm thì chỉ cần không đi vào vùng cấm gốc. */
    private boolean clearFromEnds(Coordinate a, boolean aInBuffer, Coordinate b, boolean bInBuffer) {
        return aInBuffer || bInBuffer ? clearRaw(a, b) : clear(a, b);
    }

    private boolean clear(Coordinate a, Coordinate b) {
        return !blocked.intersects(GF.createLineString(new Coordinate[] {a, b}));
    }

    private boolean clearRaw(Coordinate a, Coordinate b) {
        return !raw.intersects(GF.createLineString(new Coordinate[] {a, b}));
    }

    /** Góc lồi: dây cung nối hai đỉnh kề đi qua bên trong khối cấm (góc nhô ra phía không gian bay được). */
    private static Coordinate[] convexCorners(Geometry obstacle) {
        var inside = PreparedGeometryFactory.prepare(obstacle);
        var out = new ArrayList<Coordinate>();
        for (int i = 0; i < obstacle.getNumGeometries(); i++) {
            Polygon p = (Polygon) obstacle.getGeometryN(i);
            addCorners(p.getExteriorRing().getCoordinates(), inside, out);
            for (int h = 0; h < p.getNumInteriorRing(); h++) addCorners(p.getInteriorRingN(h).getCoordinates(), inside, out);
        }
        return out.toArray(Coordinate[]::new);
    }

    private static void addCorners(Coordinate[] ring, PreparedGeometry inside, List<Coordinate> out) {
        int m = ring.length - 1; // vòng khép kín: điểm cuối trùng điểm đầu
        for (int i = 0; i < m; i++) {
            Coordinate a = ring[(i - 1 + m) % m], b = ring[i], c = ring[(i + 1) % m];
            var mid = GF.createPoint(new Coordinate((a.x + c.x) / 2, (a.y + c.y) / 2));
            if (inside.contains(mid)) out.add(new Coordinate(b));
        }
    }

    private static Polygon polygon(double[][][] rings) {
        if (rings.length == 0 || rings[0].length < 4) return null;
        LinearRing shell = ring(rings[0]);
        var holes = new LinearRing[rings.length - 1];
        for (int i = 1; i < rings.length; i++) holes[i - 1] = ring(rings[i]);
        return GF.createPolygon(shell, holes);
    }

    private static LinearRing ring(double[][] pts) {
        var cs = new Coordinate[pts.length + (closed(pts) ? 0 : 1)];
        for (int i = 0; i < pts.length; i++) cs[i] = toMeters(pts[i][0], pts[i][1]);
        if (!closed(pts)) cs[cs.length - 1] = new Coordinate(cs[0]);
        return GF.createLinearRing(cs);
    }

    private static boolean closed(double[][] pts) {
        return pts[0][0] == pts[pts.length - 1][0] && pts[0][1] == pts[pts.length - 1][1];
    }

    static Coordinate toMeters(double lng, double lat) { return new Coordinate((lng - LNG0) * KX, (lat - LAT0) * KY); }

    static double[] toLngLat(Coordinate c) {
        return new double[] {Math.round((c.x / KX + LNG0) * 1e6) / 1e6, Math.round((c.y / KY + LAT0) * 1e6) / 1e6};
    }
}

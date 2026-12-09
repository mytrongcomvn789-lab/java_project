package com.smartdrone.application.airspace;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Ranh giới 168 phường/xã/đặc khu TP.HCM, nạp một lần từ seed/hcm-ward-boundaries.json
 * (OpenStreetMap, ODbL; đã giản lược điểm). Thiếu file thì danh mục rỗng: không chặn gì.
 */
@Component
public class WardBoundaryCatalog {
    private static final Logger log = LoggerFactory.getLogger(WardBoundaryCatalog.class);
    static final String RESOURCE = "seed/hcm-ward-boundaries.json";

    /** Một đơn vị hành chính: mã, tên đầy đủ ("Phường Sài Gòn"), các đa giác và khung bao từng đa giác. */
    public record Ward(String code, String name, List<double[][][]> polygons, List<double[]> boxes) {
        /** Điểm có nằm trong đơn vị này không. */
        public boolean contains(double lat, double lng) {
            for (int i = 0; i < polygons.size(); i++) {
                double[] b = boxes.get(i);
                if (lng < b[0] || lng > b[2] || lat < b[1] || lat > b[3]) continue;
                if (PlanarGeometry.contains(polygons.get(i), lng, lat)) return true;
            }
            return false;
        }

        /** Đoạn bay thẳng giữa hai điểm có đi vào đơn vị này không. */
        public boolean crossedBy(double lat1, double lng1, double lat2, double lng2) {
            for (int i = 0; i < polygons.size(); i++) {
                if (!PlanarGeometry.bboxTouches(boxes.get(i), lng1, lat1, lng2, lat2)) continue;
                if (PlanarGeometry.segmentHits(polygons.get(i), lng1, lat1, lng2, lat2)) return true;
            }
            return false;
        }
    }

    private final Map<String, Ward> byCode;

    public WardBoundaryCatalog() {
        this.byCode = Collections.unmodifiableMap(load(new ObjectMapper()));
    }

    /** Mọi đơn vị có ranh giới, theo thứ tự trong file. */
    public List<Ward> all() { return List.copyOf(byCode.values()); }

    public Optional<Ward> find(String code) { return Optional.ofNullable(byCode.get(code)); }

    private static Map<String, Ward> load(ObjectMapper json) {
        var out = new LinkedHashMap<String, Ward>();
        var resource = new ClassPathResource(RESOURCE);
        if (!resource.exists()) {
            log.warn("Chưa có {}: vùng cấm bay theo phường sẽ không được áp dụng", RESOURCE);
            return out;
        }
        try (InputStream in = resource.getInputStream()) {
            JsonNode root = json.readTree(in);
            for (JsonNode w : root.has("wards") ? root.get("wards") : root) {
                var polygons = new ArrayList<double[][][]>();
                for (JsonNode poly : w.get("polygons")) {
                    var rings = new double[poly.size()][][];
                    for (int r = 0; r < poly.size(); r++) {
                        JsonNode ring = poly.get(r);
                        rings[r] = new double[ring.size()][];
                        for (int k = 0; k < ring.size(); k++) {
                            rings[r][k] = new double[] {ring.get(k).get(0).asDouble(), ring.get(k).get(1).asDouble()};
                        }
                    }
                    polygons.add(rings);
                }
                String code = w.get("code").asString();
                out.put(code, new Ward(code, w.get("name").asString(), List.copyOf(polygons),
                        polygons.stream().map(PlanarGeometry::bbox).toList()));
            }
        } catch (IOException | RuntimeException e) {
            log.error("Không đọc được {}: vùng cấm bay theo phường sẽ không được áp dụng", RESOURCE, e);
            out.clear();
        }
        log.info("Đã nạp ranh giới {} phường/xã/đặc khu", out.size());
        return out;
    }
}

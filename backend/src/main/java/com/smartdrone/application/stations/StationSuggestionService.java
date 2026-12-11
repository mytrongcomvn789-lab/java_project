package com.smartdrone.application.stations;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.StationStatus;
import com.smartdrone.infrastructure.persistence.StationRepository;

/**
 * Gợi ý trạm theo khoảng cách đường chim bay. Chỉ xét trạm ACTIVE. Trạm chưa có tọa độ
 * (0,0) vẫn được liệt kê nhưng xếp cuối, vì không biết nó gần hay xa.
 */
@Service
public class StationSuggestionService {

    public record Candidate(UUID stationId, String name, String address, Double distanceKm) { }

    /** Cặp trạm gợi ý: gửi gần nơi lấy hàng, nhận gần nơi giao hàng, hai trạm luôn khác nhau. */
    public record Route(UUID pickupStationId, UUID dropoffStationId) { }

    private final StationRepository stations;

    public StationSuggestionService(StationRepository stations) {
        this.stations = stations;
    }

    /** Vùng cấm bay: trạm nằm trong phường cấm bay không được gợi ý. Không có bean thì không lọc. */
    private com.smartdrone.application.airspace.AirspaceService airspace;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAirspace(com.smartdrone.application.airspace.AirspaceService airspace) { this.airspace = airspace; }

    /** Danh sách trạm ACTIVE và không nằm trong phường cấm bay, gần nhất trước. lat/lon null thì sắp theo tên. */
    @Transactional(readOnly = true)
    public List<Candidate> nearest(Double lat, Double lon) {
        return nearest(lat, lon, grounded());
    }

    private java.util.Set<UUID> grounded() {
        return airspace == null ? java.util.Set.of() : airspace.groundedStationIds();
    }

    private List<Candidate> nearest(Double lat, Double lon, java.util.Set<UUID> grounded) {
        return stations.findByStatus(StationStatus.ACTIVE).stream()
                .filter(s -> !grounded.contains(s.getId()))
                .map(s -> new Candidate(s.getId(), s.getName(), s.getAddress(), distance(lat, lon, s)))
                .sorted(Comparator
                        .comparing((Candidate c) -> c.distanceKm() == null) // không có tọa độ: xuống cuối
                        .thenComparing(c -> c.distanceKm() == null ? 0 : c.distanceKm())
                        .thenComparing(Candidate::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Candidate::stationId))
                .toList();
    }

    /** Chọn trạm gửi và trạm nhận gợi ý. Cần ít nhất 2 trạm ACTIVE, nếu không từ chối đơn. */
    @Transactional(readOnly = true)
    /**
     * Cặp trạm khi khách tự mang kiện tới trạm đã chọn: trạm đó phải đang hoạt động;
     * trạm nhận là trạm gần người nhận nhất, khác trạm gửi.
     */
    public Route routeFromChosenStation(UUID pickupStationId, double dropLat, double dropLon) {
        if (!stations.existsByIdAndStatus(pickupStationId, StationStatus.ACTIVE)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "Trạm bạn chọn không tồn tại hoặc đang tạm ngừng, vui lòng chọn trạm khác");
        }
        var grounded = grounded();
        if (grounded.contains(pickupStationId)) {
            throw new ApiException(ErrorCode.NO_FLY_ZONE,
                    "Trạm bạn chọn nằm trong vùng cấm bay, vui lòng chọn trạm khác");
        }
        UUID dropoff = nearest(dropLat, dropLon, grounded).stream()
                .map(Candidate::stationId).filter(id -> !id.equals(pickupStationId)).findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_ERROR,
                        "Hiện chưa đủ trạm đang hoạt động để nhận đơn, vui lòng thử lại sau"));
        return new Route(pickupStationId, dropoff);
    }

    public Route suggestRoute(double pickupLat, double pickupLon, double dropLat, double dropLon) {
        List<Candidate> forPickup = nearest(pickupLat, pickupLon);
        if (forPickup.size() < 2) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "Hiện chưa đủ trạm đang hoạt động để nhận đơn, vui lòng thử lại sau");
        }
        UUID pickup = forPickup.get(0).stationId();
        UUID dropoff = nearest(dropLat, dropLon).stream()
                .map(Candidate::stationId).filter(id -> !id.equals(pickup)).findFirst().orElseThrow();
        return new Route(pickup, dropoff);
    }

    /** Khoảng cách (km) từ một tọa độ tới trạm theo công thức haversine; thiếu tọa độ thì null. */
    private static Double distance(Double lat, Double lon, Station s) {
        if (lat == null || lon == null || !hasCoordinates(s)) return null;
        double r = 6371.0; // bán kính Trái Đất (km), công thức haversine
        double dLat = Math.toRadians(s.getLatitude() - lat);
        double dLon = Math.toRadians(s.getLongitude() - lon);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(s.getLatitude()))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /** Trạm có tọa độ hợp lệ không (trong giới hạn và khác điểm 0,0). */
    private static boolean hasCoordinates(Station s) {
        return Double.isFinite(s.getLatitude()) && Double.isFinite(s.getLongitude())
                && Math.abs(s.getLatitude()) <= 90 && Math.abs(s.getLongitude()) <= 180
                && !(s.getLatitude() == 0 && s.getLongitude() == 0);
    }
}

package com.smartdrone.infrastructure.persistence.seed;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.domain.entity.ChargingDevice;
import com.smartdrone.domain.entity.Drone;
import com.smartdrone.domain.entity.StaffStationAssignment;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.DroneStatus;
import com.smartdrone.infrastructure.persistence.ChargingDeviceRepository;
import com.smartdrone.infrastructure.persistence.DroneRepository;
import com.smartdrone.infrastructure.persistence.StaffStationAssignmentRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;
import com.smartdrone.infrastructure.persistence.UserRepository;

/**
 * Gói dữ liệu trạm theo phường: mỗi phường/xã/đặc khu của TP.HCM (168 đơn vị, từ 1/7/2025) có một trạm,
 * kèm thiết bị sạc và drone. Dữ liệu đọc từ seed/hcm-ward-stations.csv.
 *
 * Chỉ chạy khi app.seed.wards=true (thêm profile "wards"). Chạy sau seeder demo (Order 4) để seeder demo
 * vẫn tạo được thiết bị sạc cho 4 trạm demo. Chạy nhiều lần không bị trùng: trạm đã có (theo tên) thì bỏ qua.
 * SQL Server dùng chung có thể nạp bằng backend/scripts/3.2-hcm-ward-stations.sql (cùng dữ liệu).
 */
@Component
@Order(5)
@ConditionalOnProperty(name = "app.seed.wards", havingValue = "true")
public class WardStationSeeder implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(WardStationSeeder.class);
    static final String RESOURCE = "seed/hcm-ward-stations.csv";
    static final int CHARGERS_PER_STATION = 4;
    /** Nhân viên demo được gán vào mọi trạm phường để thấy đơn đi qua các trạm này (nếu tài khoản tồn tại). */
    private static final List<String> DEMO_STAFF = List.of(DemoDataSeeder.DISPATCHER_EMAIL,
            DemoDataSeeder.OPERATOR_EMAIL, DemoDataSeeder.MANAGER_EMAIL);
    /** Tên trạm demo đời đầu ("Trạm Demo A"...) theo phường; DB cũ còn trạm này thì gộp (đổi tên, dời) vào trạm phường. */
    private static final Map<String, String> DEMO_LEGACY_NAMES = Map.of(
            "Phường Bến Thành", "Trạm Demo A",
            "Phường Thủ Đức", "Trạm Demo B",
            "Phường Chợ Lớn", "Trạm Demo C",
            "Phường Bình Thạnh", "Trạm Demo D");

    /** Một dòng của file CSV. */
    record WardStation(String code, String ward, double latitude, double longitude, int capacity, int drones) {
        /** Tên phường/xã không kèm tiền tố, ví dụ "Phường Bến Thành" → "Bến Thành" (168 tên không trùng nhau). */
        String shortName() { return ward.replaceFirst("^(Phường|Xã|Đặc khu) ", ""); }

        /** Tên trạm: "Trạm" + tên phường, ví dụ "Trạm Bến Thành", "Trạm Củ Chi", "Trạm Côn Đảo". */
        String stationName() { return "Trạm " + shortName(); }

        String address() { return ward + ", Thành phố Hồ Chí Minh"; }

        /** Tên cũ của trạm này cần gộp về tên mới: dạng "Trạm Phường Bến Thành" và tên trạm demo đời đầu. */
        List<String> legacyNames() {
            var names = new ArrayList<String>();
            names.add("Trạm " + ward);
            String demo = DEMO_LEGACY_NAMES.get(ward);
            if (demo != null) names.add(demo);
            return names;
        }
    }

    private final StationRepository stations;
    private final ChargingDeviceRepository devices;
    private final DroneRepository drones;
    private final UserRepository users;
    private final StaffStationAssignmentRepository assignments;
    private final Clock clock;

    public WardStationSeeder(StationRepository stations, ChargingDeviceRepository devices, DroneRepository drones,
            UserRepository users, StaffStationAssignmentRepository assignments, Clock clock) {
        this.stations = stations;
        this.devices = devices;
        this.drones = drones;
        this.users = users;
        this.assignments = assignments;
        this.clock = clock;
    }

    /**
     * Tạo trạm còn thiếu (hoặc gộp trạm demo cũ), thêm thiết bị sạc và drone cho trạm chưa có thiết bị,
     * rồi gán nhân viên demo vào mọi trạm phường.
     */
    @Override
    @Transactional
    public void run(String... args) {
        List<WardStation> rows = load();
        Instant now = Instant.now(clock);
        var byName = stations.findAll().stream().collect(Collectors.toMap(Station::getName, s -> s, (a, b) -> a));
        Set<String> droneCodes = drones.findAll().stream().map(Drone::getCode).collect(Collectors.toCollection(HashSet::new));

        int created = 0, merged = 0, equipped = 0;
        List<Station> wardStations = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            WardStation row = rows.get(i);
            Station station = byName.get(row.stationName());
            if (station == null) {
                Station legacy = row.legacyNames().stream()
                        .map(byName::get).filter(java.util.Objects::nonNull).findFirst().orElse(null);
                if (legacy != null) {
                    log.info("Dữ liệu trạm phường: gộp trạm cũ {} vào {}", legacy.getName(), row.stationName());
                    legacy.update(row.stationName(), row.capacity(), row.address());
                    legacy.relocate(row.latitude(), row.longitude());
                    station = stations.save(legacy);
                    merged++;
                } else {
                    station = stations.save(new Station(row.stationName(), row.latitude(), row.longitude(),
                            row.capacity(), row.address()));
                    created++;
                }
            }
            if (devices.findByStationIdOrderByCode(station.getId()).isEmpty()) {
                createEquipment(station, row, i, now, droneCodes);
                equipped++;
            }
            wardStations.add(station);
        }
        int assigned = assignDemoStaff(wardStations, now);
        log.info("Dữ liệu trạm phường: {} trạm trong gói, tạo mới {}, gộp trạm cũ {}, thêm thiết bị cho {} trạm, "
                + "thêm {} phân công nhân viên demo.", rows.size(), created, merged, equipped, assigned);
    }

    /**
     * Thiết bị sạc và drone cho trạm mới: drone đầu tiên đang cắm sạc, drone thứ hai (nếu có) đỗ sẵn với pin cao.
     * Mức pin lấy theo số thứ tự trạm để mỗi lần nạp đều ra cùng một kết quả.
     */
    private void createEquipment(Station station, WardStation row, int index, Instant now, Set<String> droneCodes) {
        var created = new ArrayList<ChargingDevice>();
        for (int n = 1; n <= CHARGERS_PER_STATION; n++) {
            var device = new ChargingDevice(station.getId(), "%s-%02d".formatted(row.code(), n));
            device.heartbeat(now);
            created.add(device);
        }
        for (int n = 1; n <= row.drones(); n++) {
            String code = "DR-%s-%d".formatted(row.code(), n);
            if (!droneCodes.add(code)) continue; // mã đã có (DB nạp một phần trước đó): không tạo trùng
            if (n == 1) {
                int start = 20 + (index * 37) % 60;
                var drone = drones.save(new Drone(code, start, DroneStatus.CHARGING, station.getId()));
                created.get(0).plug(drone.getId(), start, now.minusSeconds((5 + (index * 13) % 50) * 60L), 100);
            } else {
                drones.save(new Drone(code, 80 + (index * 7) % 21, DroneStatus.IDLE, station.getId()));
            }
        }
        devices.saveAll(created);
    }

    /** Gán điều phối viên, nhân viên trạm, quản lý hậu cần demo vào mọi trạm phường; không có tài khoản demo thì bỏ qua. */
    private int assignDemoStaff(List<Station> wardStations, Instant now) {
        int added = 0;
        for (String email : DEMO_STAFF) {
            var staff = users.findByEmail(email).orElse(null);
            if (staff == null) continue;
            for (Station station : wardStations) {
                if (!assignments.existsByStaff_IdAndStation_Id(staff.getId(), station.getId())) {
                    assignments.save(new StaffStationAssignment(staff, station, now));
                    added++;
                }
            }
        }
        return added;
    }

    /** Đọc file CSV trong classpath; bỏ dòng chú thích (#) và dòng tiêu đề. */
    static List<WardStation> load() {
        try (var reader = new BufferedReader(new InputStreamReader(
                new ClassPathResource(RESOURCE).getInputStream(), StandardCharsets.UTF_8))) {
            List<WardStation> rows = new ArrayList<>();
            String line;
            boolean header = true;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                if (header) { header = false; continue; }
                String[] f = line.split(",", -1);
                rows.add(new WardStation(f[0], f[1], Double.parseDouble(f[2]), Double.parseDouble(f[3]),
                        Integer.parseInt(f[4]), Integer.parseInt(f[5])));
            }
            return rows;
        } catch (IOException e) {
            throw new IllegalStateException("Không đọc được " + RESOURCE, e);
        }
    }
}

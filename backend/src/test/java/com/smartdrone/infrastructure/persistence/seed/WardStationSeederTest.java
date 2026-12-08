package com.smartdrone.infrastructure.persistence.seed;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.DroneStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.ChargingDeviceRepository;
import com.smartdrone.infrastructure.persistence.DroneRepository;
import com.smartdrone.infrastructure.persistence.StaffStationAssignmentRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;
import com.smartdrone.infrastructure.persistence.UserRepository;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:h2:mem:ward-seed-test;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.jwt.key=ward-seed-test-signing-key-over-32-characters-long",
        "app.seed.demo=true",
        "app.seed.wards=true"
})
@ActiveProfiles("h2")
class WardStationSeederTest {
    @Autowired WardStationSeeder seeder;
    @Autowired StationRepository stations;
    @Autowired ChargingDeviceRepository devices;
    @Autowired DroneRepository drones;
    @Autowired UserRepository users;
    @Autowired StaffStationAssignmentRepository assignments;

    @Test
    void csvCoversEveryHcmWardOnceWithCoordinatesInsideTheCity() {
        var rows = WardStationSeeder.load();
        assertThat(rows).hasSize(168);
        assertThat(rows.stream().filter(r -> r.ward().startsWith("Phường "))).hasSize(113);
        assertThat(rows.stream().filter(r -> r.ward().startsWith("Xã "))).hasSize(54);
        assertThat(rows.stream().filter(r -> r.ward().startsWith("Đặc khu "))).hasSize(1);
        assertThat(rows.stream().map(WardStationSeeder.WardStation::code).distinct()).hasSize(168);
        assertThat(rows.stream().map(WardStationSeeder.WardStation::ward).distinct()).hasSize(168);
        // Tên trạm = "Trạm" + tên phường không kèm tiền tố, và không trùng nhau.
        assertThat(rows.stream().map(WardStationSeeder.WardStation::stationName).distinct()).hasSize(168);
        assertThat(rows).anySatisfy(r -> assertThat(r.stationName()).isEqualTo("Trạm Bến Thành"));
        assertThat(rows).anySatisfy(r -> assertThat(r.stationName()).isEqualTo("Trạm Côn Đảo"));
        assertThat(rows).noneSatisfy(r -> assertThat(r.stationName()).containsAnyOf("Phường", "Xã ", "Đặc khu"));
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.latitude()).isBetween(8.5, 11.6);   // tới Côn Đảo ở phía nam
            assertThat(r.longitude()).isBetween(106.3, 107.6);
            assertThat(r.capacity()).isBetween(4, 6);
            assertThat(r.drones()).isBetween(1, 2);
        });
    }

    @Test
    void seedsStationsChargersDronesAndDemoStaffWithoutDuplicatesOnRerun() {
        seeder.run(); // chạy lần hai (lần đầu lúc khởi động): không được tạo trùng

        var rows = WardStationSeeder.load();
        Set<String> names = rows.stream().map(WardStationSeeder.WardStation::stationName).collect(Collectors.toSet());
        List<Station> ward = stations.findAll().stream().filter(s -> names.contains(s.getName())).toList();
        assertThat(ward).hasSize(168);

        Set<UUID> ids = ward.stream().map(Station::getId).collect(Collectors.toSet());
        // 4 trạm demo nhận thiết bị theo bố cục demo (8 thiết bị, 4 drone); 164 trạm còn lại theo gói phường.
        Set<String> demoNames = Set.of("Trạm Bến Thành", "Trạm Thủ Đức", "Trạm Chợ Lớn", "Trạm Bình Thạnh");
        Set<UUID> others = ward.stream().filter(s -> !demoNames.contains(s.getName())).map(Station::getId)
                .collect(Collectors.toSet());
        assertThat(others).hasSize(164);
        assertThat(devices.findByStationIdInOrderByCode(others)).hasSize(164 * WardStationSeeder.CHARGERS_PER_STATION);
        assertThat(devices.findByStationIdInOrderByCode(ids)).hasSize(164 * WardStationSeeder.CHARGERS_PER_STATION + 4 * 8);
        var wardDrones = drones.findAll().stream().filter(d -> ids.contains(d.getStationId())).toList();
        assertThat(wardDrones.stream().filter(d -> others.contains(d.getStationId()))).hasSize(109 * 2 + 55);
        assertThat(wardDrones).hasSize(109 * 2 + 55 + 4 * 4);
        // Drone đang sạc phải đang cắm đúng một thiết bị của trạm mình.
        assertThat(wardDrones.stream().filter(d -> d.getStatus() == DroneStatus.CHARGING)).allSatisfy(d ->
                assertThat(devices.findByDroneId(d.getId())).hasValueSatisfying(c ->
                        assertThat(c.getStationId()).isEqualTo(d.getStationId())));
        assertThat(new HashSet<>(wardDrones.stream().map(d -> d.getCode()).toList())).hasSize(wardDrones.size());

        // Mỗi phường chỉ một trạm: trạm demo chính là trạm phường, không còn trạm nào ngoài gói.
        assertThat(stations.count()).isEqualTo(168);
        // Seeder demo (chạy trước) vẫn tạo thiết bị sạc theo bố cục demo cho trạm phường Bến Thành.
        var demo = ward.stream().filter(s -> s.getName().equals("Trạm Bến Thành")).findFirst().orElseThrow();
        assertThat(devices.findByStationIdOrderByCode(demo.getId())).first()
                .satisfies(c -> assertThat(c.getCode()).isEqualTo("A-01"));

        // Điều phối viên demo được gán vào mọi trạm phường.
        var dispatcher = users.findByEmail(DemoDataSeeder.DISPATCHER_EMAIL).orElseThrow();
        assertThat(assignments.findStationIds(dispatcher.getId(), RoleName.DISPATCHER)).containsAll(ids);
    }

    @Test
    void mergesLegacyDemoStationIntoWardStationKeepingItsId() {
        var row = WardStationSeeder.load().stream().filter(r -> r.ward().equals("Phường Thủ Đức")).findFirst().orElseThrow();
        Station station = stations.findAll().stream().filter(s -> s.getName().equals(row.stationName())).findFirst().orElseThrow();
        // Giả lập DB cũ: trạm này còn tên kiểu cũ ("Trạm Phường ...") và tọa độ của trạm demo đời trước.
        station.update("Trạm Phường Thủ Đức", 3, "2 Võ Văn Ngân, Thủ Đức, TP.HCM");
        station.relocate(10.8505, 106.7717);
        stations.saveAndFlush(station);

        seeder.run();

        var after = stations.findById(station.getId()).orElseThrow();
        assertThat(after.getName()).isEqualTo(row.stationName());
        assertThat(after.getLatitude()).isEqualTo(row.latitude());
        assertThat(after.getLongitude()).isEqualTo(row.longitude());
        assertThat(after.getCapacity()).isEqualTo(row.capacity());
        assertThat(stations.count()).isEqualTo(168);
    }
}

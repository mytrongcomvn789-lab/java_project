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
import com.smartdrone.infrastructure.persistence.WardFlightRestrictionRepository;
import com.smartdrone.domain.entity.WardFlightRestriction;
import org.springframework.jdbc.core.JdbcTemplate;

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
    @Autowired WardFlightRestrictionRepository restrictions;
    @Autowired JdbcTemplate jdbc;

    /** 15 trạm rìa: 10 ở phường (2 drone/trạm), 5 ở xã (1 drone/trạm). */
    private static final int EDGES = 15, EDGE_DRONES = 10 * 2 + 5;

    @Test
    void csvCoversEveryHcmWardOnceWithCoordinatesInsideTheCity() {
        var rows = WardStationSeeder.load();
        assertThat(rows).hasSize(168);
        assertThat(rows.stream().filter(r -> r.ward().startsWith("Phường "))).hasSize(113);
        assertThat(rows.stream().filter(r -> r.ward().startsWith("Xã "))).hasSize(54);
        assertThat(rows.stream().filter(r -> r.ward().startsWith("Đặc khu "))).hasSize(1);
        assertThat(rows.stream().map(WardStationSeeder.WardStation::code).distinct()).hasSize(168);
        assertThat(rows.stream().map(WardStationSeeder.WardStation::ward).distinct()).hasSize(168);
        // Tên trạm = "Trạm" + tên phường không kèm tiền tố (đánh số khi phường có trạm rìa), không trùng nhau.
        assertThat(rows.stream().map(WardStationSeeder.WardStation::stationName).distinct()).hasSize(168);
        assertThat(rows).anySatisfy(r -> assertThat(r.stationName()).isEqualTo("Trạm Bến Thành 1"));
        assertThat(rows).anySatisfy(r -> assertThat(r.stationName()).isEqualTo("Trạm Củ Chi"));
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
    void edgeStationsSitInKnownWardsAndAreNumberedAfterTheMainStation() {
        var sites = WardStationSeeder.edgeSites();
        assertThat(sites).hasSize(EDGES);
        Set<String> wards = WardStationSeeder.load().stream().map(WardStationSeeder.WardStation::ward).collect(Collectors.toSet());
        assertThat(sites).allSatisfy(e -> assertThat(wards).contains(e.ward()));
        var dongThanh = WardStationSeeder.load().stream().filter(r -> r.ward().equals("Xã Đông Thạnh")).findFirst().orElseThrow();
        assertThat(dongThanh.edgeCount()).isEqualTo(3);
        assertThat(List.of(dongThanh.stationName(1), dongThanh.stationName(4)))
                .containsExactly("Trạm Đông Thạnh 1", "Trạm Đông Thạnh 4");
    }

    @Test
    void seedsStationsChargersDronesAndDemoStaffWithoutDuplicatesOnRerun() {
        seeder.run(); // chạy lần hai (lần đầu lúc khởi động): không được tạo trùng

        List<Station> ward = stations.findAll();
        assertThat(ward).hasSize(168 + EDGES); // chưa bật cấm bay trong test này: đủ 168 trạm chính + 15 trạm rìa

        Set<UUID> ids = ward.stream().map(Station::getId).collect(Collectors.toSet());
        // 4 trạm demo nhận thiết bị theo bố cục demo (8 thiết bị, 4 drone); các trạm còn lại theo gói phường.
        Set<String> demoNames = Set.of("Trạm Bến Thành 1", "Trạm Bàn Cờ", "Trạm Chợ Lớn", "Trạm Khánh Hội");
        Set<UUID> others = ward.stream().filter(s -> !demoNames.contains(s.getName())).map(Station::getId)
                .collect(Collectors.toSet());
        assertThat(others).hasSize(164 + EDGES);
        assertThat(devices.findByStationIdInOrderByCode(others)).hasSize((164 + EDGES) * WardStationSeeder.CHARGERS_PER_STATION);
        assertThat(devices.findByStationIdInOrderByCode(ids)).hasSize((164 + EDGES) * WardStationSeeder.CHARGERS_PER_STATION + 4 * 8);
        var wardDrones = drones.findAll().stream().filter(d -> ids.contains(d.getStationId())).toList();
        assertThat(wardDrones.stream().filter(d -> others.contains(d.getStationId()))).hasSize(109 * 2 + 55 + EDGE_DRONES);
        assertThat(wardDrones).hasSize(109 * 2 + 55 + EDGE_DRONES + 4 * 4);
        // Drone đang sạc phải đang cắm đúng một thiết bị của trạm mình.
        assertThat(wardDrones.stream().filter(d -> d.getStatus() == DroneStatus.CHARGING)).allSatisfy(d ->
                assertThat(devices.findByDroneId(d.getId())).hasValueSatisfying(c ->
                        assertThat(c.getStationId()).isEqualTo(d.getStationId())));
        assertThat(new HashSet<>(wardDrones.stream().map(d -> d.getCode()).toList())).hasSize(wardDrones.size());

        // Trạm demo chính là trạm phường, không còn trạm nào ngoài gói.
        assertThat(stations.count()).isEqualTo(168 + EDGES);
        // Seeder demo (chạy trước) vẫn tạo thiết bị sạc theo bố cục demo cho trạm phường Bến Thành.
        var demo = ward.stream().filter(s -> s.getName().equals("Trạm Bến Thành 1")).findFirst().orElseThrow();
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
        assertThat(stations.count()).isEqualTo(168 + EDGES);
    }

    @Test
    void renumbersTheMainStationWhenItsWardGetsEdgeStations() {
        // DB cũ: trạm chính Vườn Lài còn tên chưa đánh số.
        Station main = stations.findAll().stream().filter(s -> s.getName().equals("Trạm Vườn Lài 1")).findFirst().orElseThrow();
        main.update("Trạm Vườn Lài", main.getCapacity(), main.getAddress());
        stations.saveAndFlush(main);

        seeder.run();

        assertThat(stations.findById(main.getId()).orElseThrow().getName()).isEqualTo("Trạm Vườn Lài 1");
        assertThat(stations.findAll()).anySatisfy(s -> assertThat(s.getName()).isEqualTo("Trạm Vườn Lài 2"));
        assertThat(stations.count()).isEqualTo(168 + EDGES);
    }

    @Test
    void doesNotRecreateStationsOfNoFlyWards() {
        Station s = stations.findAll().stream().filter(x -> x.getName().equals("Trạm Hưng Long")).findFirst().orElseThrow();
        jdbc.update("UPDATE charging_devices SET drone_id = NULL WHERE drone_id IN (SELECT id FROM drones WHERE station_id = ?)", s.getId());
        jdbc.update("DELETE FROM charging_devices WHERE station_id = ?", s.getId());
        jdbc.update("DELETE FROM drones WHERE station_id = ?", s.getId());
        jdbc.update("DELETE FROM staff_station_assignments WHERE station_id = ?", s.getId());
        stations.deleteById(s.getId());
        restrictions.saveAndFlush(new WardFlightRestriction("HCMTEST", "Xã Hưng Long", true, null, null, java.time.Instant.now()));
        try {
            seeder.run();
            assertThat(stations.findAll()).noneSatisfy(x -> assertThat(x.getName()).isEqualTo("Trạm Hưng Long"));
        } finally {
            restrictions.deleteById("HCMTEST");
            seeder.run(); // gỡ cấm: seeder tạo lại trạm cho các test khác
        }
        assertThat(stations.findAll()).anySatisfy(x -> assertThat(x.getName()).isEqualTo("Trạm Hưng Long"));
    }
}

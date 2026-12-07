package com.smartdrone.api.dispatch;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import com.smartdrone.application.auth.AccessTokenIssuer;
import com.smartdrone.application.dispatch.DroneDispatchService;
import com.smartdrone.domain.entity.ChargingDevice;
import com.smartdrone.domain.entity.Drone;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.OrderPackage;
import com.smartdrone.domain.entity.RecipientSnapshot;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.DroneStatus;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.infrastructure.persistence.ChargingDeviceRepository;
import com.smartdrone.infrastructure.persistence.DroneAssignmentRepository;
import com.smartdrone.infrastructure.persistence.DroneRepository;
import com.smartdrone.infrastructure.persistence.OrderPackageRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;

/** Cửa sổ chờ ghép đơn: đơn chưa đủ tải và chưa hết thời gian chờ thì chưa được gán drone. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:dispatch-window-test;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.jwt.key=dispatch-window-test-signing-key-over-32-characters",
        "app.dispatch.batch-window-minutes=10",
        "logging.level.com.smartdrone.api.filter.RequestLoggingFilter=WARN"
})
@ActiveProfiles("h2")
class DroneBatchWindowIntegrationTest {
    @Autowired StationRepository stations;
    @Autowired OrderRepository orders;
    @Autowired OrderPackageRepository packageRows;
    @Autowired DroneRepository drones;
    @Autowired ChargingDeviceRepository devices;
    @Autowired DroneAssignmentRepository assignments;
    @Autowired DroneDispatchService dispatch;
    @Autowired Clock clock;
    @Autowired com.smartdrone.infrastructure.persistence.UserRepository users;
    @Autowired com.smartdrone.infrastructure.persistence.RoleRepository roles;

    Station pickup;
    Station dropoff;
    UUID customerId;

    @BeforeEach
    void setUp() {
        assignments.deleteAll();
        packageRows.deleteAll();
        devices.deleteAll();
        drones.deleteAll();
        orders.deleteAll();
        pickup = stations.saveAndFlush(new Station("Trạm gửi W", 10.7769, 106.7009, 4, "A"));
        dropoff = stations.saveAndFlush(new Station("Trạm nhận W", 10.8012, 106.7141, 4, "B"));
        drones.save(new Drone("DR-W", 90, DroneStatus.IDLE, pickup.getId()));
        var target = new ChargingDevice(dropoff.getId(), "W-01");
        target.heartbeat(Instant.now(clock));
        devices.saveAndFlush(target);
        customerId = users.saveAndFlush(new com.smartdrone.domain.entity.User(UUID.randomUUID() + "@window.test",
                "unused-test-hash", "Window tester",
                roles.findByName(com.smartdrone.domain.enums.RoleName.CUSTOMER).orElseThrow())).getId();
    }

    private Order preparingOrder(int grams) {
        var order = new Order(customerId, pickup.getId(), dropoff.getId(),
                new RecipientSnapshot("Người nhận", "0900000000", "1 Lê Lợi", 10.77, 106.70), Instant.now());
        order.changeStatus(OrderStatus.PREPARING);
        order = orders.saveAndFlush(order);
        var pkg = new OrderPackage(order.getId(), Instant.now());
        pkg.update("Hàng thử", grams, 10, 10, 10, List.of(), Instant.now());
        packageRows.saveAndFlush(pkg);
        return order;
    }

    @Test
    void ordersWaitInsideTheWindowWhenTheFlightIsNotFull() {
        preparingOrder(3000);
        dispatch.onReceived(preparingOrder(1000));
        dispatch.sweep();
        assertEquals(0, assignments.count(), "3kg + 1kg chưa đủ tải và chưa hết 10 phút: chờ ghép thêm");
    }

    @Test
    void flightLeavesAsSoonAsItIsFull() {
        preparingOrder(3000);
        dispatch.onReceived(preparingOrder(2000));
        assertEquals(2, assignments.count(), "đủ 5kg thì không chờ nữa");
        assertEquals(1, assignments.findAll().stream().map(a -> a.getDroneId()).distinct().count());
    }

    @Test
    void manualAssignIsUrgentAndCarriesTheWaitingOrders() {
        var urgent = preparingOrder(1000);
        preparingOrder(1000);
        dispatch.sweep();
        assertEquals(0, assignments.count());

        var operator = users.saveAndFlush(new com.smartdrone.domain.entity.User(UUID.randomUUID() + "@op.test",
                "unused-test-hash", "Operator",
                roles.findByName(com.smartdrone.domain.enums.RoleName.STATION_OPERATOR).orElseThrow()));
        staffAssignments.saveAndFlush(new com.smartdrone.domain.entity.StaffStationAssignment(operator, pickup,
                Instant.now(clock)));
        dispatch.assignManually(operator.getId(), urgent.getId());
        assertEquals(2, assignments.count(), "đơn gấp đi ngay và mang theo đơn cùng tuyến đang chờ");
    }

    @Autowired com.smartdrone.infrastructure.persistence.StaffStationAssignmentRepository staffAssignments;
}

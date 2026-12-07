package com.smartdrone.api.dispatch;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import com.smartdrone.application.auth.AccessTokenIssuer;
import com.smartdrone.application.dispatch.DroneDispatchService;
import com.smartdrone.domain.entity.ChargingDevice;
import com.smartdrone.domain.entity.Drone;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.OrderPackage;
import com.smartdrone.domain.entity.RecipientSnapshot;
import com.smartdrone.domain.entity.StaffStationAssignment;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.entity.User;
import com.smartdrone.domain.enums.DroneStatus;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.ChargingDeviceRepository;
import com.smartdrone.infrastructure.persistence.DroneAssignmentRepository;
import com.smartdrone.infrastructure.persistence.DroneRepository;
import com.smartdrone.infrastructure.persistence.OrderPackageRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.RoleRepository;
import com.smartdrone.infrastructure.persistence.StaffStationAssignmentRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;
import com.smartdrone.infrastructure.persistence.UserRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:dispatch-test;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.jwt.key=dispatch-integration-test-signing-key-over-32-characters",
        "app.dispatch.batch-window-minutes=0", // không chờ ghép: các test dưới đây kiểm tra điều phối từng đơn
        "logging.level.com.smartdrone.api.filter.RequestLoggingFilter=WARN"
})
@ActiveProfiles("h2")
class DroneDispatchIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired StationRepository stations;
    @Autowired StaffStationAssignmentRepository staff;
    @Autowired OrderRepository orders;
    @Autowired OrderPackageRepository packageRows;
    @Autowired DroneRepository drones;
    @Autowired ChargingDeviceRepository devices;
    @Autowired DroneAssignmentRepository assignments;
    @Autowired DroneDispatchService dispatch;
    @Autowired AccessTokenIssuer tokens;
    @Autowired Clock clock;

    Station pickup;
    Station dropoff;
    User operator;
    User customer;
    String operatorToken;
    String customerToken;
    Drone local;
    ChargingDevice target;

    @BeforeEach
    void setUp() {
        assignments.deleteAll();
        packageRows.deleteAll();
        devices.deleteAll();
        drones.deleteAll();
        orders.deleteAll();
        staff.deleteAll();
        pickup = stations.saveAndFlush(new Station("Trạm gửi", 10.7769, 106.7009, 4, "A"));
        dropoff = stations.saveAndFlush(new Station("Trạm nhận", 10.8012, 106.7141, 4, "B"));
        operator = newUser(RoleName.STATION_OPERATOR);
        customer = newUser(RoleName.CUSTOMER);
        operatorToken = tokens.issue(operator);
        customerToken = tokens.issue(customer);
        staff.saveAndFlush(new StaffStationAssignment(operator, pickup, Instant.now(clock)));
        staff.saveAndFlush(new StaffStationAssignment(operator, dropoff, Instant.now(clock)));

        local = drones.save(new Drone("DR-LOCAL", 90, DroneStatus.IDLE, pickup.getId()));
        target = new ChargingDevice(dropoff.getId(), "B-01");
        target.heartbeat(Instant.now(clock));
        devices.saveAndFlush(target);
    }

    private User newUser(RoleName role) {
        return users.saveAndFlush(new User(UUID.randomUUID() + "@dispatch.test", "unused-test-hash",
                "Dispatch tester", roles.findByName(role).orElseThrow()));
    }

    private Order preparingOrder() {
        var order = new Order(customer.getId(), pickup.getId(), dropoff.getId(),
                new RecipientSnapshot("Người nhận", "0900000000", "1 Lê Lợi", 10.77, 106.70), Instant.now());
        order.changeStatus(OrderStatus.PREPARING);
        return orders.saveAndFlush(order);
    }

    private Order preparingOrder(int grams) {
        var order = preparingOrder();
        var pkg = new OrderPackage(order.getId(), Instant.now());
        pkg.update("Hàng thử", grams, 10, 10, 10, java.util.List.of(), Instant.now());
        packageRows.saveAndFlush(pkg);
        return order;
    }

    private HttpResponse<String> call(String method, String path, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .method(method, HttpRequest.BodyPublishers.noBody());
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode json(HttpResponse<String> r) throws Exception {
        return JSON.readTree(r.body());
    }

    @Test
    void previewShowsPlanToStaffAndHidesOperationalDetailFromCustomer() throws Exception {
        var order = preparingOrder();
        var staffView = json(call("GET", "/orders/" + order.getId() + "/dispatch", operatorToken));
        assertEquals("PLANNED", staffView.get("stage").asString());
        assertEquals("DR-LOCAL", staffView.get("droneCode").asString());
        assertEquals("B-01", staffView.get("reservedChargerCode").asString());
        assertEquals("FORMULA", staffView.get("source").asString());

        var customerView = json(call("GET", "/orders/" + order.getId() + "/dispatch", customerToken));
        assertEquals("PLANNED", customerView.get("stage").asString());
        assertTrue(customerView.get("droneCode").isNull());
        assertTrue(customerView.get("reservedChargerCode").isNull());
        assertFalse(customerView.get("message").asString().isBlank());
        assertEquals(0, assignments.count(), "xem trước không được lưu gì");
    }

    @Test
    void assignDispatchAndArriveMoveTheDroneThroughItsLifecycle() throws Exception {
        var order = preparingOrder();
        var assigned = call("POST", "/orders/" + order.getId() + "/dispatch-plan", operatorToken);
        assertEquals(200, assigned.statusCode(), assigned.body());
        assertEquals("ASSIGNED", json(assigned).get("stage").asString());

        // Đơn thứ hai không được dùng lại drone và thiết bị đã đặt: hết drone.
        var second = preparingOrder();
        var secondView = json(call("GET", "/orders/" + second.getId() + "/dispatch", operatorToken));
        assertEquals("NO_DRONE", secondView.get("stage").asString());

        dispatch.onDispatched(orders.findById(order.getId()).orElseThrow());
        var flying = drones.findById(local.getId()).orElseThrow();
        assertEquals(DroneStatus.IN_FLIGHT, flying.getStatus());
        assertNull(flying.getStationId());
        assertEquals("IN_FLIGHT", json(call("GET", "/orders/" + order.getId() + "/dispatch", operatorToken))
                .get("stage").asString());

        dispatch.onArrived(orders.findById(order.getId()).orElseThrow());
        var landed = drones.findById(local.getId()).orElseThrow();
        assertEquals(dropoff.getId(), landed.getStationId());
        assertEquals(DroneStatus.CHARGING, landed.getStatus(), "hạ cánh xuống thiết bị đã đặt trước và cắm sạc");
        var device = devices.findById(target.getId()).orElseThrow();
        assertEquals(local.getId(), device.getDroneId());
        assertTrue(landed.getBatteryPercent() < 90, "chặng bay đã tiêu hao pin");
    }

    @Test
    void assignRequiresOperatorOfPickupStationAndPreparingOrder() throws Exception {
        var order = preparingOrder();
        assertEquals(403, call("POST", "/orders/" + order.getId() + "/dispatch-plan", customerToken).statusCode());
        var outsider = tokens.issue(newUser(RoleName.STATION_OPERATOR));
        assertEquals(404, call("POST", "/orders/" + order.getId() + "/dispatch-plan", outsider).statusCode());

        order.changeStatus(OrderStatus.SCHEDULED);
        orders.saveAndFlush(order);
        assertEquals(400, call("POST", "/orders/" + order.getId() + "/dispatch-plan", operatorToken).statusCode());
    }

    @Test
    void boardListsFleetAndOrdersInScope() throws Exception {
        var order = preparingOrder();
        var board = json(call("GET", "/dispatch/board", operatorToken));
        assertEquals(1, board.get("fleet").size());
        assertEquals("DR-LOCAL", board.get("fleet").get(0).get("code").asString());
        assertEquals(1, board.get("orders").size());
        assertEquals(order.getId().toString(), board.get("orders").get(0).get("orderId").asString());
        assertEquals(403, call("GET", "/dispatch/board", customerToken).statusCode());
    }

    @Test
    void sweepAssignsWaitingOrdersAndCancelsPlansOfOrdersNoLongerWaiting() throws Exception {
        var order = preparingOrder();
        dispatch.sweep();
        assertEquals(1, assignments.count());
        assertEquals("ASSIGNED", assignments.findAll().get(0).getStatus().name());

        order.changeStatus(OrderStatus.FAILED);
        orders.saveAndFlush(order);
        dispatch.sweep();
        assertEquals("CANCELLED", assignments.findAll().get(0).getStatus().name());
    }

    @Test
    void sweepPutsThreeAndTwoKgOrdersOnTheSameDroneAndTheyFlyAndLandTogether() throws Exception {
        var three = preparingOrder(3000);
        var two = preparingOrder(2000);
        dispatch.sweep();

        var all = assignments.findAll();
        assertEquals(2, all.size());
        assertEquals(all.get(0).getDroneId(), all.get(1).getDroneId(), "hai đơn cùng tuyến đi chung một drone");
        var view = json(call("GET", "/orders/" + three.getId() + "/dispatch", operatorToken));
        assertEquals(2, view.get("batchOrderCount").asInt());
        assertEquals(5000, view.get("batchPayloadGrams").asInt());
        assertEquals(5000, view.get("maxPayloadGrams").asInt());
        var customerView = json(call("GET", "/orders/" + two.getId() + "/dispatch", customerToken));
        assertEquals(2, customerView.get("batchOrderCount").asInt());
        assertTrue(customerView.get("batchPayloadGrams").isNull(), "khách không thấy tải của chuyến");

        dispatch.onDispatched(orders.findById(three.getId()).orElseThrow());
        dispatch.onDispatched(orders.findById(two.getId()).orElseThrow());
        assertEquals(DroneStatus.IN_FLIGHT, drones.findById(local.getId()).orElseThrow().getStatus());
        assertTrue(assignments.findAll().stream().allMatch(a -> a.getStatus().name().equals("IN_FLIGHT")));

        dispatch.onArrived(orders.findById(three.getId()).orElseThrow());
        int batteryAfterFirst = drones.findById(local.getId()).orElseThrow().getBatteryPercent();
        dispatch.onArrived(orders.findById(two.getId()).orElseThrow());
        var landed = drones.findById(local.getId()).orElseThrow();
        assertEquals(DroneStatus.CHARGING, landed.getStatus());
        assertEquals(batteryAfterFirst, landed.getBatteryPercent(), "hạ cánh một lần: đơn thứ hai không trừ pin lần nữa");
        assertTrue(assignments.findAll().stream().allMatch(a -> a.getStatus().name().equals("COMPLETED")));
    }

    @Test
    void ordersOverTheMaxPayloadDoNotShareADrone() throws Exception {
        preparingOrder(3000);
        preparingOrder(3000);
        dispatch.sweep();
        assertEquals(1, assignments.count(), "3kg + 3kg vượt 5kg: chỉ một đơn có drone, đơn kia chờ drone khác");
    }

    @Test
    void lateOrderJoinsAnAlreadyPlannedFlightThatStillHasRoom() throws Exception {
        var first = preparingOrder(2000);
        dispatch.sweep();
        assertEquals(1, assignments.count());

        var late = preparingOrder(1500);
        dispatch.sweep();
        var all = assignments.findAll();
        assertEquals(2, all.size());
        assertEquals(all.get(0).getDroneId(), all.get(1).getDroneId());
        assertEquals(first.getId(), all.stream().filter(a -> a.getOrderId().equals(first.getId())).findFirst().orElseThrow().getOrderId());
        assertNotNull(late.getId());
    }

    @Test
    void orderLeftBehindWhenItsDroneAlreadyFlewIsReplannedOnAnotherDrone() throws Exception {
        var spare = drones.save(new Drone("DR-SPARE", 95, DroneStatus.IDLE, pickup.getId()));
        var secondCharger = new ChargingDevice(dropoff.getId(), "B-02"); // chỗ sạc thứ nhất đã bị chuyến bay đầu giữ
        secondCharger.heartbeat(Instant.now(clock));
        devices.saveAndFlush(secondCharger);
        var a = preparingOrder(2000);
        var b = preparingOrder(2000);
        dispatch.sweep();
        assertEquals(2, assignments.count());

        dispatch.onDispatched(orders.findById(a.getId()).orElseThrow()); // chỉ một đơn lên drone, đơn kia bị bỏ lại
        dispatch.sweep();
        var left = assignments.findFirstByOrderIdAndStatusIn(b.getId(),
                java.util.EnumSet.of(com.smartdrone.domain.enums.AssignmentStatus.ASSIGNED));
        assertTrue(left.isPresent(), "đơn bị bỏ lại được xếp lại");
        assertNotEquals(assignments.findFirstByOrderIdAndStatusIn(a.getId(),
                java.util.EnumSet.of(com.smartdrone.domain.enums.AssignmentStatus.IN_FLIGHT)).orElseThrow().getDroneId(),
                left.get().getDroneId());
        assertNotNull(spare.getId());
    }
}

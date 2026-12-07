package com.smartdrone.api.dispatch;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.smartdrone.application.auth.AccessTokenIssuer;
import com.smartdrone.application.dispatch.DroneDispatchService;
import com.smartdrone.application.workflow.OrderTransitionService;
import com.smartdrone.application.workflow.TransitionCommand;
import com.smartdrone.domain.entity.ChargingDevice;
import com.smartdrone.domain.entity.DeliveryAttempt;
import com.smartdrone.domain.entity.Drone;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.OrderPackage;
import com.smartdrone.domain.entity.RecipientSnapshot;
import com.smartdrone.domain.entity.StaffStationAssignment;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.entity.User;
import com.smartdrone.domain.enums.DroneStatus;
import com.smartdrone.domain.enums.OrderAction;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.ChargingDeviceRepository;
import com.smartdrone.infrastructure.persistence.DeliveryAttemptRepository;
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

/** Phương án 1: nhân viên trạm xác nhận khởi hành và đến nơi cho cả chuyến (nhiều đơn chung một drone) bằng một thao tác. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:flight-test;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.jwt.key=flight-integration-test-signing-key-over-32-characters",
        "app.dispatch.batch-window-minutes=0",
        "logging.level.com.smartdrone.api.filter.RequestLoggingFilter=WARN"
})
@ActiveProfiles("h2")
class FlightIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired StationRepository stations;
    @Autowired StaffStationAssignmentRepository staff;
    @Autowired OrderRepository orders;
    @Autowired OrderPackageRepository packageRows;
    @Autowired DeliveryAttemptRepository attempts;
    @Autowired DroneRepository drones;
    @Autowired ChargingDeviceRepository devices;
    @Autowired DroneAssignmentRepository assignments;
    @Autowired DroneDispatchService dispatch;
    @Autowired OrderTransitionService transitions;
    @Autowired PlatformTransactionManager txManager;
    @Autowired AccessTokenIssuer tokens;
    @Autowired com.smartdrone.infrastructure.persistence.OrderStatusHistoryRepository history;

    Station pickup;
    Station dropoff;
    User customer;
    User dispatcher;
    String pickupOp;
    String dropoffOp;
    String outsider;
    String dispatcherToken;
    String managerToken;
    Drone drone;

    @BeforeEach
    void setUp() {
        assignments.deleteAll();
        packageRows.deleteAll();
        attempts.deleteAll();
        devices.deleteAll();
        drones.deleteAll();
        orders.deleteAll();
        pickup = stations.saveAndFlush(new Station("Trạm gửi F", 10.7769, 106.7009, 4, "A"));
        dropoff = stations.saveAndFlush(new Station("Trạm nhận F", 10.8012, 106.7141, 4, "B"));
        customer = user(RoleName.CUSTOMER);
        dispatcher = user(RoleName.DISPATCHER);
        var pickupUser = user(RoleName.STATION_OPERATOR);
        var dropoffUser = user(RoleName.STATION_OPERATOR);
        pickupOp = tokens.issue(pickupUser);
        dropoffOp = tokens.issue(dropoffUser);
        outsider = tokens.issue(user(RoleName.STATION_OPERATOR));
        dispatcherToken = tokens.issue(dispatcher);
        managerToken = tokens.issue(user(RoleName.LOGISTICS_MANAGER));
        staff.saveAndFlush(new StaffStationAssignment(pickupUser, pickup, Instant.now()));
        staff.saveAndFlush(new StaffStationAssignment(dropoffUser, dropoff, Instant.now()));
        staff.saveAndFlush(new StaffStationAssignment(dispatcher, pickup, Instant.now()));

        drone = drones.save(new Drone("DR-F", 90, DroneStatus.IDLE, pickup.getId()));
        var charger = new ChargingDevice(dropoff.getId(), "F-01");
        charger.heartbeat(Instant.now());
        devices.saveAndFlush(charger);
    }

    private User user(RoleName role) {
        return users.saveAndFlush(new User(UUID.randomUUID() + "@flight.test", "unused", "Flight QA",
                roles.findByName(role).orElseThrow()));
    }

    /** Dựng đơn tới PREPARING bằng chính state machine, kèm một gói hàng có khối lượng cho trước. */
    private UUID preparingOrder(int grams) {
        UUID id = orders.saveAndFlush(new Order(customer.getId(), pickup.getId(), dropoff.getId(),
                new RecipientSnapshot("Người nhận", "0900000000", "1 Lê Lợi", 10.77, 106.70), Instant.now())).getId();
        var pkg = new OrderPackage(id, Instant.now());
        pkg.update("Hàng thử", grams, 10, 10, 10, List.of(), Instant.now());
        packageRows.saveAndFlush(pkg);
        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            var o = orders.findById(id).orElseThrow();
            transitions.recordCreation(o, customer.getId(), RoleName.CUSTOMER);
            transitions.transition(o, new TransitionCommand(OrderAction.APPROVE, dispatcher.getId(),
                    RoleName.DISPATCHER, 0, null, null, null));
            UUID attempt = attempts.saveAndFlush(new DeliveryAttempt(id, 1, pickup.getId(), dropoff.getId(),
                    Instant.now().plusSeconds(3600), Instant.now().plusSeconds(7200), dispatcher.getId(),
                    Instant.now())).getId();
            transitions.transition(o, new TransitionCommand(OrderAction.SCHEDULE, dispatcher.getId(),
                    RoleName.DISPATCHER, 1, null, attempt, null));
            transitions.transition(o, new TransitionCommand(OrderAction.RECEIVE, dispatcher.getId(),
                    RoleName.STATION_OPERATOR, 2, null, attempt, null));
        });
        return id;
    }

    private HttpResponse<String> call(String method, String path, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .method(method, HttpRequest.BodyPublishers.noBody());
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode json(HttpResponse<String> r) {
        return JSON.readTree(r.body());
    }

    private OrderStatus statusOf(UUID id) {
        return orders.findById(id).orElseThrow().getStatus();
    }

    @Test
    void oneDepartAndOneArriveMoveEveryOrderOfTheFlightTogether() throws Exception {
        UUID three = preparingOrder(3000);
        UUID two = preparingOrder(2000);
        dispatch.sweep();

        var list = json(call("GET", "/dispatch/flights", pickupOp));
        assertEquals(1, list.size(), "hai đơn cùng tuyến nằm trong một chuyến");
        var flight = list.get(0);
        String flightId = flight.get("flightId").asString();
        assertEquals("ASSIGNED", flight.get("status").asString());
        assertEquals("DR-F", flight.get("droneCode").asString());
        assertEquals(2, flight.get("orders").size());
        assertEquals(5000, flight.get("totalGrams").asInt());
        assertEquals(5000, flight.get("maxPayloadGrams").asInt());
        assertTrue(flight.get("canDepart").asBoolean());
        assertFalse(flight.get("canArrive").asBoolean());

        var depart = call("POST", "/dispatch/flights/" + flightId + "/depart", pickupOp);
        assertEquals(200, depart.statusCode(), depart.body());
        assertEquals("IN_FLIGHT", json(depart).get("status").asString());
        assertEquals(OrderStatus.IN_TRANSIT, statusOf(three));
        assertEquals(OrderStatus.IN_TRANSIT, statusOf(two));
        assertEquals(DroneStatus.IN_FLIGHT, drones.findById(drone.getId()).orElseThrow().getStatus());
        assertEquals(400, call("POST", "/dispatch/flights/" + flightId + "/depart", pickupOp).statusCode(),
                "khởi hành lần hai khi không còn đơn nào chờ");

        assertEquals(404, call("POST", "/dispatch/flights/" + flightId + "/arrive", pickupOp).statusCode(),
                "xác nhận đến phải do nhân viên trạm nhận");
        var arrive = call("POST", "/dispatch/flights/" + flightId + "/arrive", dropoffOp);
        assertEquals(200, arrive.statusCode(), arrive.body());
        assertEquals("COMPLETED", json(arrive).get("status").asString());
        assertEquals(OrderStatus.AWAITING_PICKUP, statusOf(three));
        assertEquals(OrderStatus.AWAITING_PICKUP, statusOf(two));
        assertEquals(DroneStatus.CHARGING, drones.findById(drone.getId()).orElseThrow().getStatus());
        assertEquals(0, json(call("GET", "/dispatch/flights", pickupOp)).size(), "chuyến đã hoàn tất không còn trong danh sách");
    }

    @Test
    void onlyOperatorsOfTheRightStationCanActOnAFlight() throws Exception {
        preparingOrder(3000);
        dispatch.sweep();
        String flightId = json(call("GET", "/dispatch/flights", pickupOp)).get(0).get("flightId").asString();

        assertEquals(0, json(call("GET", "/dispatch/flights", outsider)).size());
        assertEquals(404, call("POST", "/dispatch/flights/" + flightId + "/depart", outsider).statusCode());
        assertEquals(404, call("POST", "/dispatch/flights/" + flightId + "/depart", dropoffOp).statusCode(),
                "trạm nhận không được khởi hành thay trạm gửi");
        assertEquals(403, call("POST", "/dispatch/flights/" + flightId + "/depart", managerToken).statusCode(),
                "quản lý logistics chỉ xem, không khởi hành thay");
        assertEquals(403, call("POST", "/dispatch/flights/" + flightId + "/depart", tokens.issue(customer)).statusCode());
        var elsewhere = tokens.issue(user(RoleName.DISPATCHER));
        assertEquals(404, call("POST", "/dispatch/flights/" + flightId + "/depart", elsewhere).statusCode(),
                "điều phối viên không được phân công trạm này");
        assertEquals(OrderStatus.PREPARING, orders.findAll().get(0).getStatus());
    }

    @Test
    void dispatcherCanDepartAndArriveForTheirOwnStationsAndTheRoleIsRecorded() throws Exception {
        UUID order = preparingOrder(2000);
        dispatch.sweep();
        staff.saveAndFlush(new StaffStationAssignment(dispatcher, dropoff, Instant.now()));
        var flight = json(call("GET", "/dispatch/flights", dispatcherToken)).get(0);
        assertTrue(flight.get("canDepart").asBoolean(), "điều phối viên trong trạm gửi được khởi hành thay");
        String flightId = flight.get("flightId").asString();

        assertEquals(200, call("POST", "/dispatch/flights/" + flightId + "/depart", dispatcherToken).statusCode());
        assertEquals(OrderStatus.IN_TRANSIT, statusOf(order));
        assertTrue(json(call("GET", "/dispatch/flights", dispatcherToken)).get(0).get("canArrive").asBoolean());
        assertEquals(200, call("POST", "/dispatch/flights/" + flightId + "/arrive", dispatcherToken).statusCode());
        assertEquals(OrderStatus.AWAITING_PICKUP, statusOf(order));

        var entries = history.findByOrderIdOrderByOrderVersionAsc(order);
        assertTrue(entries.stream().filter(h -> h.getAction() == OrderAction.DISPATCH || h.getAction() == OrderAction.ARRIVE)
                .allMatch(h -> h.getActorId().equals(dispatcher.getId())), "ghi lại đúng người đã bấm");
    }

    @Test
    void dispatcherStillCannotUseTheSingleOrderEndpoints() throws Exception {
        UUID order = preparingOrder(2000);
        dispatch.sweep();
        assertEquals(403, call("POST", "/orders/" + order + "/dispatch", dispatcherToken).statusCode());
        assertEquals(403, call("POST", "/orders/" + order + "/arrive", dispatcherToken).statusCode());
    }

    @Test
    void departIsRefusedWhileTheDroneIsNotReadyYet() throws Exception {
        preparingOrder(2000);
        dispatch.sweep();
        var a = assignments.findAll().get(0);
        a.applyPlan(a.getDroneId(), a.getOriginStationId(), a.getReservedChargerId(), a.getRepositionKm(),
                a.getFlightKm(), a.getConsumptionPercent(), a.getBatteryAtDeparture(),
                Instant.now().plus(Duration.ofMinutes(30)), a.getPlannedArrivalAt(), 30, "DRONE_CHARGING", Instant.now());
        assignments.saveAndFlush(a);

        var flight = json(call("GET", "/dispatch/flights", pickupOp)).get(0);
        assertFalse(flight.get("canDepart").asBoolean());
        assertTrue(flight.get("blockReason").asString().contains("chưa sẵn sàng"));
        assertEquals(400, call("POST", "/dispatch/flights/" + flight.get("flightId").asString() + "/depart", pickupOp)
                .statusCode());
        assertEquals(OrderStatus.PREPARING, orders.findAll().get(0).getStatus());
    }
}

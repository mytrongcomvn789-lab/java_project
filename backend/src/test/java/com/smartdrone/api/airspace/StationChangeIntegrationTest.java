package com.smartdrone.api.airspace;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import com.smartdrone.application.auth.AccessTokenIssuer;
import com.smartdrone.domain.entity.DeliveryAttempt;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.OrderPackage;
import com.smartdrone.domain.entity.RecipientSnapshot;
import com.smartdrone.domain.entity.StaffStationAssignment;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.entity.User;
import com.smartdrone.domain.enums.AttemptStatus;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.DeliveryAttemptRepository;
import com.smartdrone.infrastructure.persistence.OrderPackageRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.RoleRepository;
import com.smartdrone.infrastructure.persistence.StaffStationAssignmentRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;
import com.smartdrone.infrastructure.persistence.UserRepository;
import com.smartdrone.infrastructure.persistence.WardFlightRestrictionRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Đổi trạm cho đơn bị ảnh hưởng bởi vùng cấm bay, và chặn tiếp nhận kiện ở trạm bị cấm. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=jdbc:h2:mem:station-change;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
    "app.jwt.key=station-change-test-signing-key-longer-than-32-characters",
    "logging.level.com.smartdrone.api.filter.RequestLoggingFilter=WARN"
})
@ActiveProfiles("h2")
class StationChangeIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SAI_GON = "HCM069";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired StationRepository stations;
    @Autowired WardFlightRestrictionRepository restrictions;
    @Autowired AccessTokenIssuer tokens;
    @Autowired StaffStationAssignmentRepository staff;
    @Autowired OrderRepository orders;
    @Autowired OrderPackageRepository packages;
    @Autowired DeliveryAttemptRepository attempts;

    Station tanDinh, xomChieu, vinhHoi, saiGon; // saiGon nằm trong phường sẽ bị cấm
    User customer, dispatcher, operator;
    String manager;

    @BeforeEach void setup() {
        restrictions.deleteAll();
        tanDinh = station("Trạm Tân Định ĐT", 10.790563, 106.69446, 5);
        xomChieu = station("Trạm Xóm Chiếu ĐT", 10.760195, 106.712091, 1);
        vinhHoi = station("Trạm Vĩnh Hội ĐT", 10.756139, 106.693623, 5);
        saiGon = station("Trạm Sài Gòn ĐT", 10.779197, 106.699928, 5);
        customer = user(RoleName.CUSTOMER);
        dispatcher = user(RoleName.DISPATCHER);
        operator = user(RoleName.STATION_OPERATOR);
        for (var s : List.of(tanDinh, xomChieu, vinhHoi, saiGon)) {
            staff.saveAndFlush(new StaffStationAssignment(dispatcher, s, Instant.now()));
            staff.saveAndFlush(new StaffStationAssignment(operator, s, Instant.now()));
        }
        manager = tokens.issue(user(RoleName.LOGISTICS_MANAGER));
    }

    @AfterEach void cleanup() { restrictions.deleteAll(); }

    @Test void approvedOrderMovesOffABannedStationAndTheCustomerIsTold() throws Exception {
        var order = order(tanDinh, saiGon, OrderStatus.APPROVED);
        banSaiGon();

        var banned = change(order.getId(), order.getVersion(), tanDinh, saiGon);
        assertEquals(400, banned.statusCode(), "chưa đổi trạm nào: " + banned.body());
        var stillBanned = change(order.getId(), order.getVersion(), vinhHoi, saiGon);
        assertEquals(422, stillBanned.statusCode(), stillBanned.body());
        assertEquals(400, change(order.getId(), order.getVersion(), tanDinh, tanDinh).statusCode());
        assertEquals(412, change(order.getId(), order.getVersion() + 5, tanDinh, vinhHoi).statusCode());
        assertEquals(403, call("POST", "/orders/" + order.getId() + "/stations", tokens.issue(operator),
                pair(tanDinh, vinhHoi), order.getVersion()).statusCode());

        var done = change(order.getId(), order.getVersion(), tanDinh, vinhHoi);
        assertEquals(200, done.statusCode(), done.body());
        assertEquals("APPROVED", json(done).get("status").asString());
        assertEquals(vinhHoi.getId().toString(), json(done).get("dropoffStationId").asString());
        assertEquals("\"" + json(done).get("version").asLong() + "\"", done.headers().firstValue("ETag").orElseThrow());

        var inbox = json(call("GET", "/notifications", tokens.issue(customer), null, null));
        assertEquals(1, inbox.get("total").asInt(), inbox.toString());
        assertTrue(inbox.get("items").get(0).get("body").asString().contains("Trạm Vĩnh Hội"), inbox.toString());
    }

    @Test void scheduledOrderKeepsItsSlotAndCanStillBeReceived() throws Exception {
        var order = order(saiGon, xomChieu, OrderStatus.APPROVED);
        long version = schedule(order);
        var before = activeAttempt(order.getId());
        banSaiGon();

        // Xóm Chiếu chỉ có 1 chỗ và chính đơn này đang giữ: đổi trạm gửi vẫn được.
        var done = change(order.getId(), version, tanDinh, xomChieu);
        assertEquals(200, done.statusCode(), done.body());
        var after = activeAttempt(order.getId());
        assertEquals(before.getId(), after.getId());
        assertEquals(before.getSlotStart(), after.getSlotStart());
        assertEquals(tanDinh.getId(), after.getPickupStationId());

        var received = receive(order.getId(), json(done).get("version").asLong(), after);
        assertEquals(200, received.statusCode(), received.body());
        assertEquals("PREPARING", json(received).get("status").asString());
        long preparing = json(received).get("version").asLong();
        assertEquals(409, change(order.getId(), preparing, vinhHoi, xomChieu).statusCode(), "đang chuẩn bị thì không đổi");

        // Giao thất bại: kiện đang nằm ở trạm gửi nên chỉ đổi được trạm nhận.
        var failed = call("POST", "/orders/" + order.getId() + "/fail", tokens.issue(dispatcher),
                "{\"reasonCode\":\"STATION_UNAVAILABLE\"}", preparing);
        assertEquals(200, failed.statusCode(), failed.body());
        long failedVersion = json(failed).get("version").asLong();
        var movedPickup = change(order.getId(), failedVersion, vinhHoi, xomChieu);
        assertEquals(400, movedPickup.statusCode(), movedPickup.body());
        assertTrue(movedPickup.body().contains("trạm nhận"), movedPickup.body());
        var movedDropoff = change(order.getId(), failedVersion, tanDinh, vinhHoi);
        assertEquals(200, movedDropoff.statusCode(), movedDropoff.body());
        assertEquals("FAILED", json(movedDropoff).get("status").asString());
    }

    @Test void aFullStationRefusesTheMoveAndNothingChanges() throws Exception {
        var holder = order(tanDinh, xomChieu, OrderStatus.APPROVED); // chiếm chỗ duy nhất của Xóm Chiếu
        schedule(holder);
        var order = order(tanDinh, vinhHoi, OrderStatus.APPROVED);
        long version = schedule(order);

        var full = change(order.getId(), version, tanDinh, xomChieu);
        assertEquals(409, full.statusCode(), full.body());
        assertEquals("SLOT_FULL", json(full).get("code").asString());
        assertEquals(vinhHoi.getId(), orders.findById(order.getId()).orElseThrow().getDropoffStationId());
        assertEquals(vinhHoi.getId(), activeAttempt(order.getId()).getDropoffStationId());
    }

    @Test void aParcelIsNotReceivedForABannedStation() throws Exception {
        var order = order(saiGon, vinhHoi, OrderStatus.APPROVED);
        long version = schedule(order);
        banSaiGon();

        var refused = receive(order.getId(), version, activeAttempt(order.getId()));
        assertEquals(422, refused.statusCode(), refused.body());
        assertEquals("NO_FLY_ZONE", json(refused).get("code").asString());
        assertTrue(refused.body().contains("đổi trạm"), refused.body());
        assertEquals(OrderStatus.SCHEDULED, orders.findById(order.getId()).orElseThrow().getStatus());
    }

    // ----- helper -----

    private Station station(String name, double lat, double lng, int capacity) {
        return stations.saveAndFlush(new Station(name + " " + UUID.randomUUID(), lat, lng, capacity));
    }

    private User user(RoleName role) {
        return users.saveAndFlush(new User(UUID.randomUUID() + "@change.test", "unused", "Change QA",
                roles.findByName(role).orElseThrow()));
    }

    private Order order(Station from, Station to, OrderStatus status) {
        var order = new Order(customer.getId(), from.getId(), to.getId(),
                new RecipientSnapshot("Người nhận", "0900000000", "1 Lê Lợi", 10.77, 106.70), Instant.now());
        order.changeStatus(status);
        order = orders.saveAndFlush(order);
        var pkg = new OrderPackage(order.getId(), Instant.now());
        pkg.update("Kiện QA", 500, 20, 15, 10, List.of(), Instant.now());
        packages.saveAndFlush(pkg);
        return order;
    }

    /** Lên lịch qua API vào khung giờ ngày mai; trả về version mới. */
    private long schedule(Order order) throws Exception {
        long slot = (Instant.now().getEpochSecond() / 1800 + 48) * 1800;
        var response = call("POST", "/orders/" + order.getId() + "/schedules", tokens.issue(dispatcher),
                "{\"slotStart\":\"" + Instant.ofEpochSecond(slot) + "\"}", order.getVersion());
        assertEquals(200, response.statusCode(), response.body());
        return json(response).get("version").asLong();
    }

    private DeliveryAttempt activeAttempt(UUID orderId) {
        return attempts.findByOrderIdAndStatus(orderId, AttemptStatus.ACTIVE).orElseThrow();
    }

    private HttpResponse<String> receive(UUID orderId, long version, DeliveryAttempt attempt) throws Exception {
        var packageId = packages.findByOrderId(orderId).orElseThrow().getId();
        return call("POST", "/orders/" + orderId + "/receipts", tokens.issue(operator),
                "{\"attemptId\":\"" + attempt.getId() + "\",\"packageId\":\"" + packageId + "\"}", version);
    }

    private void banSaiGon() throws Exception {
        assertEquals(200, call("PUT", "/airspace/wards/" + SAI_GON, manager, "{\"noFly\":true}", null).statusCode());
    }

    private static String pair(Station pickup, Station dropoff) {
        return "{\"pickupStationId\":\"" + pickup.getId() + "\",\"dropoffStationId\":\"" + dropoff.getId() + "\"}";
    }

    private HttpResponse<String> change(UUID orderId, long version, Station pickup, Station dropoff) throws Exception {
        return call("POST", "/orders/" + orderId + "/stations", tokens.issue(dispatcher), pair(pickup, dropoff), version);
    }

    private static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> call(String method, String path, String token, String body, Long version)
            throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (version != null) req.header("If-Match", "\"" + version + "\"");
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }
}

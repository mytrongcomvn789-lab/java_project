package com.smartdrone.api.advice;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.smartdrone.application.airspace.AirspaceService;
import com.smartdrone.application.airspace.dto.AirspaceCheck;
import com.smartdrone.application.auth.AccessTokenIssuer;
import com.smartdrone.application.pricing.PriceQuote;
import com.smartdrone.domain.entity.*;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.PickupMethod;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.*;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=jdbc:h2:mem:dispatch-advice;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "smartdrone.ai.provider=MOCK",
    "app.jwt.key=dispatch-advice-signing-key-longer-than-32-characters",
    "logging.level.com.smartdrone.api.filter.RequestLoggingFilter=WARN"
})
@ActiveProfiles("h2")
class DispatchAdviceIntegrationTest {
    // Xa TP.HCM để trạm mẫu và vùng cấm bay có sẵn không ảnh hưởng.
    private static final double LAT = 14.0, LON = 108.0, TO_LAT = 14.1;
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();
    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired StationRepository stations;
    @Autowired StaffStationAssignmentRepository assignments;
    @Autowired OrderRepository orders;
    @Autowired DeliveryAttemptRepository attempts;
    @Autowired AccessTokenIssuer tokens;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean AirspaceService airspace;

    private final List<Station> created = new ArrayList<>();
    private User customer, dispatcher;
    private List<Station> pickups, dropoffs;

    @BeforeEach
    void setup() {
        customer = user(RoleName.CUSTOMER);
        dispatcher = user(RoleName.DISPATCHER);
        pickups = List.of(station("Gửi 1", LAT + 0.001), station("Gửi 2", LAT + 0.005),
                station("Gửi 3", LAT + 0.010), station("Gửi 4", LAT + 0.015));
        dropoffs = List.of(station("Nhận 1", TO_LAT - 0.001), station("Nhận 2", TO_LAT - 0.005),
                station("Nhận 3", TO_LAT - 0.010), station("Nhận 4", TO_LAT - 0.015));
        assignments.saveAndFlush(new StaffStationAssignment(dispatcher, pickups.get(0), Instant.now()));
    }

    /** Trạm của lần chạy trước phải ngừng hoạt động, nếu không sẽ lọt vào 3 trạm gần nhất. */
    @AfterEach
    void retireStations() {
        for (Station s : created) jdbc.update("update stations set status = 'INACTIVE' where id = ?", s.getId());
    }

    private User user(RoleName role) {
        return users.saveAndFlush(new User(UUID.randomUUID() + "@advice.test", "unused", "QA",
                roles.findByName(role).orElseThrow()));
    }

    private Station station(String name, double lat) {
        var s = stations.saveAndFlush(new Station(name, lat, LON, 2));
        created.add(s);
        return s;
    }

    private UUID order(PickupMethod method, Long price) {
        return order(method, price, TO_LAT);
    }

    private UUID order(PickupMethod method, Long price, double toLat) {
        var o = Order.pending(customer.getId(), pickups.get(0).getId(), dropoffs.get(0).getId(),
                new PickupSnapshot("Người gửi", "0901111222", "Nơi lấy", LAT, LON),
                new RecipientSnapshot("Người nhận", "0901234567", "Nơi nhận", toLat, LON), Instant.now());
        o.choosePickupMethod(method, Instant.now());
        if (price != null) {
            o.setPrice(new PriceQuote("STANDARD", 1, 10_000, 0, price - 10_000, price, 5_000, 1, false),
                    Instant.now());
        }
        return orders.saveAndFlush(o).getId();
    }

    private HttpResponse<String> get(UUID orderId, User as) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                        + "/api/v1/orders/" + orderId + "/dispatch-options"))
                .timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer " + tokens.issue(as)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode options(UUID orderId) throws Exception {
        var r = get(orderId, dispatcher);
        assertEquals(200, r.statusCode(), r.body());
        return JSON.readTree(r.body());
    }

    private static List<String> values(JsonNode list, String field) {
        List<String> out = new ArrayList<>();
        list.forEach(n -> out.add(n.get(field).asString()));
        return out;
    }

    /** Đặt kín trạm từ bây giờ trong ngần này thời gian. */
    private void fill(Station s, Duration length) {
        for (int i = 0; i < s.getCapacity(); i++) {
            UUID other = order(PickupMethod.HOME_PICKUP, null);
            attempts.saveAndFlush(new DeliveryAttempt(other, 1, s.getId(), pickups.get(3).getId(), Instant.now(),
                    Instant.now().plus(length), dispatcher.getId(), Instant.now()));
        }
    }

    @Test
    void comparesThreeNearestStationsAtEachEnd() throws Exception {
        UUID id = order(PickupMethod.HOME_PICKUP, null);
        var body = options(id);
        var list = body.get("options");
        assertEquals(9, list.size(), body.toString());
        assertEquals(List.of("A", "B", "C", "D", "E", "F", "G", "H", "I"), values(list, "label"));
        assertFalse(values(list, "pickupStationName").contains("Gửi 4"));
        assertFalse(values(list, "dropoffStationName").contains("Nhận 4"));
        Instant earliest = Instant.parse(body.get("calculatedAt").asString()).plus(Duration.ofMinutes(30));
        for (JsonNode o : list) {
            Instant slot = Instant.parse(o.get("slotStart").asString());
            assertEquals(0, slot.getEpochSecond() % 1800);
            assertFalse(slot.isBefore(earliest));
            assertTrue(o.get("price").isNull());
        }
        assertEquals(OrderStatus.PENDING, orders.findById(id).orElseThrow().getStatus());
        assertEquals(0, orders.findById(id).orElseThrow().getVersion(), "chỉ đọc, không được đổi đơn");
    }

    @Test
    void stationsMuchFartherThanTheNearestAreNotConsidered() throws Exception {
        for (Station s : created.subList(1, created.size())) {
            if (s != dropoffs.get(0)) jdbc.update("update stations set status = 'INACTIVE' where id = ?", s.getId());
        }
        station("Gửi xa", LAT + 0.025);       // xa hơn trạm gần nhất khoảng 2,7 km
        station("Gửi vừa", LAT + 0.015);      // khoảng 1,6 km
        station("Nhận xa", TO_LAT - 0.025);
        var list = options(order(PickupMethod.HOME_PICKUP, null)).get("options");
        assertEquals(2, list.size(), list.toString());
        assertEquals(List.of("Nhận 1", "Nhận 1"), values(list, "dropoffStationName"));
        assertFalse(values(list, "pickupStationName").contains("Gửi xa"));
    }

    @Test
    void pairThatCarriesTheParcelBackIsRejected() throws Exception {
        // Người nhận cách 2,2 km: trạm gần hai đầu trùng nhau, cặp Gửi 3 -> Gửi 2 là bay ngược.
        var body = options(order(PickupMethod.HOME_PICKUP, null, LAT + 0.02));
        for (JsonNode o : body.get("options")) {
            assertFalse(o.get("pickupStationName").asString().equals("Gửi 3")
                    && o.get("dropoffStationName").asString().equals("Gửi 2"));
        }
        assertEquals(1, body.get("rejected").size(), body.toString());
        assertEquals("Gửi 3", body.get("rejected").get(0).get("pickupStationName").asString());
        assertEquals("Gửi 2", body.get("rejected").get(0).get("dropoffStationName").asString());
    }

    @Test
    void noOptionWhenEveryFlightLeadsAwayFromTheRecipient() throws Exception {
        for (PickupMethod method : List.of(PickupMethod.HOME_PICKUP, PickupMethod.DROP_OFF)) {
            var body = options(order(method, null, LAT - 0.02));
            assertEquals(0, body.get("options").size(), body.toString());
            assertFalse(body.get("rejected").isEmpty());
        }
    }

    @Test
    void customerBringingTheParcelKeepsTheAnnouncedPickupStation() throws Exception {
        var list = options(order(PickupMethod.DROP_OFF, null)).get("options");
        assertEquals(List.of("Gửi 1", "Gửi 1", "Gửi 1"), values(list, "pickupStationName"));
    }

    @Test
    void homePickupCountsTheRoundTrip() throws Exception {
        int checked = 0;
        for (JsonNode o : options(order(PickupMethod.HOME_PICKUP, null)).get("options")) {
            if (!o.get("pickupStationName").asString().equals("Gửi 3")) continue;
            assertEquals(7, o.get("groundToPickupMinutes").asInt()); // 1,11 km mỗi chiều, 20 km/h
            checked++;
        }
        assertEquals(3, checked);
    }

    @Test
    void fullStationIsNotRecommended() throws Exception {
        fill(dropoffs.get(0), Duration.ofDays(9));
        var body = options(order(PickupMethod.DROP_OFF, null));
        assertFalse(values(body.get("options"), "dropoffStationName").contains("Nhận 1"));
        assertEquals(List.of("Nhận 1"), values(body.get("rejected"), "dropoffStationName"));
        assertTrue(body.get("rejected").get(0).get("reason").asString().contains("khung giờ"));
    }

    @Test
    void busyStationIsOfferedALaterSlot() throws Exception {
        fill(dropoffs.get(0), Duration.ofHours(3));
        var list = options(order(PickupMethod.DROP_OFF, null)).get("options");
        assertEquals("Nhận 1", list.get(2).get("dropoffStationName").asString()); // gần nhất nhưng giao muộn nhất
        assertTrue(Instant.parse(list.get(2).get("slotStart").asString())
                .isAfter(Instant.now().plus(Duration.ofMinutes(170))));
    }

    @Test
    void pairWithoutAnAllowedFlightRouteIsRejected() throws Exception {
        doReturn(AirspaceCheck.blocked("Nhận 1 nằm trong vùng cấm bay", List.of()))
                .when(airspace).check(pickups.get(0).getId(), dropoffs.get(0).getId());
        var body = options(order(PickupMethod.DROP_OFF, null));
        assertFalse(values(body.get("options"), "dropoffStationName").contains("Nhận 1"));
        assertEquals("Nhận 1 nằm trong vùng cấm bay", body.get("rejected").get(0).get("reason").asString());
    }

    @Test
    void priceIncreaseIsFlaggedUntilTheCustomerAgrees() throws Exception {
        UUID dearer = order(PickupMethod.DROP_OFF, 11_000L);
        JsonNode first = options(dearer).get("options").get(0);
        assertTrue(first.get("priceChange").asLong() > 0);
        assertTrue(first.get("needsCustomerConsent").asBoolean());

        var o = orders.findById(dearer).orElseThrow();
        long total = first.get("price").asLong();
        o.proposePrice(UUID.fromString(first.get("pickupStationId").asString()),
                UUID.fromString(first.get("dropoffStationId").asString()),
                new PriceQuote("STANDARD", 1, 10_000, 0, total - 10_000, total, 5_000, 1, false), Instant.now());
        orders.saveAndFlush(o);
        assertTrue(options(dearer).get("options").get(0).get("needsCustomerConsent").asBoolean());
        o = orders.findById(dearer).orElseThrow();
        o.acceptProposedPrice(Instant.now());
        orders.saveAndFlush(o);
        for (JsonNode n : options(dearer).get("options")) {
            boolean agreed = n.get("dropoffStationId").asString().equals(first.get("dropoffStationId").asString());
            // Đồng ý rồi thì giá của đơn đã là giá mới, cặp đã đồng ý không cần hỏi lại.
            if (agreed) assertFalse(n.get("needsCustomerConsent").asBoolean());
        }

        for (JsonNode n : options(order(PickupMethod.DROP_OFF, 900_000L)).get("options")) {
            assertTrue(n.get("priceChange").asLong() < 0);
            assertFalse(n.get("needsCustomerConsent").asBoolean());
        }
    }

    @Test
    void aiAdviceReturnsTheSameOptionsAndLeavesTheOrderUntouched() throws Exception {
        UUID id = order(PickupMethod.DROP_OFF, null);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/ai/orders/" + id + "/dispatch-advice")).POST(HttpRequest.BodyPublishers.noBody())
                .header("Authorization", "Bearer " + tokens.issue(dispatcher)).build();
        var r = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, r.statusCode(), r.body());
        var result = JSON.readTree(r.body()).get("result");
        assertEquals("A", result.get("recommended").asString());
        assertEquals(3, result.get("dispatch").get("options").size());
        Instant.parse(result.get("dispatch").get("options").get(0).get("estimatedDeliveryAt").asString());
        assertEquals(0, orders.findById(id).orElseThrow().getVersion());
    }

    @Test
    void marksTheStationPairTheOrderAlreadyHas() throws Exception {
        for (JsonNode o : options(order(PickupMethod.DROP_OFF, null)).get("options")) {
            assertEquals(o.get("dropoffStationName").asString().equals("Nhận 1"), o.get("current").asBoolean());
        }
    }

    @Test
    void onlyTheDispatcherInScopeCanSeeOptionsOfAPendingOrder() throws Exception {
        UUID id = order(PickupMethod.DROP_OFF, null);
        assertEquals(403, get(id, customer).statusCode());
        assertEquals(403, get(id, user(RoleName.LOGISTICS_MANAGER)).statusCode());
        assertEquals(404, get(id, user(RoleName.DISPATCHER)).statusCode());

        var o = orders.findById(id).orElseThrow();
        o.assignStations(pickups.get(0).getId(), dropoffs.get(0).getId(), Instant.now()); // để vẫn trong phạm vi
        o.changeStatus(OrderStatus.APPROVED);
        orders.saveAndFlush(o);
        assertEquals(409, get(id, dispatcher).statusCode());
    }
}

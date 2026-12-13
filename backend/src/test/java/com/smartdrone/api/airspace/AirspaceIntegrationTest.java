package com.smartdrone.api.airspace;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import com.smartdrone.application.airspace.AirspaceService;
import com.smartdrone.application.airspace.WardBoundaryCatalog;
import com.smartdrone.application.airspace.dto.RoutePlan;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.domain.entity.ChargingDevice;
import com.smartdrone.domain.entity.Drone;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.RecipientSnapshot;
import com.smartdrone.domain.entity.StaffStationAssignment;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.DroneStatus;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.infrastructure.persistence.ChargingDeviceRepository;
import com.smartdrone.infrastructure.persistence.DroneAssignmentRepository;
import com.smartdrone.infrastructure.persistence.DroneRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.StaffStationAssignmentRepository;
import com.smartdrone.domain.entity.User;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.RoleRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;
import com.smartdrone.infrastructure.persistence.UserRepository;
import com.smartdrone.infrastructure.persistence.WardFlightRestrictionRepository;
import com.smartdrone.application.auth.AccessTokenIssuer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Vùng cấm bay: bật/tắt theo phường, chặn trạm nằm trong và bay vòng tránh phường cấm bay. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=jdbc:h2:mem:airspace;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
    "app.jwt.key=airspace-test-signing-key-longer-than-32-characters",
    "logging.level.com.smartdrone.api.filter.RequestLoggingFilter=WARN"
})
@ActiveProfiles("h2")
class AirspaceIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SAI_GON = "HCM069";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired StationRepository stations;
    @Autowired WardFlightRestrictionRepository restrictions;
    @Autowired WardBoundaryCatalog catalog;
    @Autowired AirspaceService airspace;
    @Autowired AccessTokenIssuer tokens;

    @Autowired StaffStationAssignmentRepository staff;
    @Autowired OrderRepository orders;
    @Autowired DroneRepository drones;
    @Autowired ChargingDeviceRepository devices;
    @Autowired DroneAssignmentRepository assignments;

    // Tọa độ trạm phường thật (seed/hcm-ward-stations.csv).
    Station tanDinh, xomChieu, benThanh, vinhHoi, saiGon;

    @BeforeEach void setup() {
        restrictions.deleteAll();
        assignments.deleteAll();
        devices.deleteAll();
        drones.deleteAll();
        orders.deleteAll();
        staff.deleteAll();
        tanDinh = station("Trạm Tân Định QA", 10.790563, 106.69446);
        xomChieu = station("Trạm Xóm Chiếu QA", 10.760195, 106.712091);
        benThanh = station("Trạm Bến Thành QA", 10.770381, 106.695107);
        vinhHoi = station("Trạm Vĩnh Hội QA", 10.756139, 106.693623);
        saiGon = station("Trạm Sài Gòn QA", 10.779197, 106.699928);
    }

    @AfterEach void cleanup() { restrictions.deleteAll(); }

    private Station station(String name, double lat, double lng) {
        return stations.saveAndFlush(new Station(name + " " + UUID.randomUUID(), lat, lng, 5));
    }

    private String token(RoleName role) {
        var user = users.saveAndFlush(new User(UUID.randomUUID() + "@airspace.test", "unused", "Airspace QA",
                roles.findByName(role).orElseThrow()));
        return tokens.issue(user);
    }

    private HttpResponse<String> call(String method, String path, String token, String body) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api" + path))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void aStationCannotBeCreatedOrMovedIntoANoFlyZone() throws Exception {
        String manager = token(RoleName.LOGISTICS_MANAGER);
        call("PUT", "/v1/airspace/wards/" + SAI_GON, manager, "{\"noFly\":true}");
        String inside = "{\"name\":\"Trạm A\",\"address\":\"1 Lê Lợi\",\"capacity\":4,\"latitude\":10.779197,\"longitude\":106.699928}";
        var refused = call("POST", "/v1/stations", manager, inside);
        assertEquals(422, refused.statusCode(), refused.body());
        assertEquals("NO_FLY_ZONE", JSON.readTree(refused.body()).get("code").asString());
        assertTrue(refused.body().contains("Phường Sài Gòn"), refused.body());

        var moved = call("PUT", "/v1/stations/" + tanDinh.getId(), manager, inside);
        assertEquals(422, moved.statusCode(), moved.body());

        // Trạm đã nằm sẵn trong vùng cấm vẫn sửa được tên, và được đánh dấu.
        var renamed = call("PUT", "/v1/stations/" + saiGon.getId(), manager,
                inside.replace("Trạm A", "Trạm Sài Gòn mới " + UUID.randomUUID()));
        assertEquals(200, renamed.statusCode(), renamed.body());
        assertTrue(JSON.readTree(renamed.body()).get("inNoFlyZone").asBoolean());
        assertEquals("Phường Sài Gòn", JSON.readTree(renamed.body()).get("noFlyWard").asString());
    }

    @Test void banningAWardReportsOpenOrdersAndStopsDroneDispatch() throws Exception {
        var operatorUser = user(RoleName.STATION_OPERATOR);
        staff.saveAndFlush(new StaffStationAssignment(operatorUser, tanDinh, Instant.now()));
        staff.saveAndFlush(new StaffStationAssignment(operatorUser, saiGon, Instant.now()));
        String operator = tokens.issue(operatorUser);
        var customer = user(RoleName.CUSTOMER);
        drones.save(new Drone("DR-AIR-" + UUID.randomUUID().toString().substring(0, 8), 100, DroneStatus.IDLE, tanDinh.getId()));
        var charger = new ChargingDevice(xomChieu.getId(), "A-01");
        charger.heartbeat(Instant.now());
        devices.saveAndFlush(charger);
        var around = order(customer, tanDinh, xomChieu); // vẫn bay vòng được, nhưng đã điều phối đường thẳng
        var grounded = order(customer, saiGon, vinhHoi); // trạm gửi nằm trong phường sắp cấm

        assertEquals(200, call("POST", "/v1/orders/" + around.getId() + "/dispatch-plan", operator, null).statusCode());
        var before = JSON.readTree(call("GET", "/v1/orders/" + around.getId() + "/tracking", operator, null).body());
        assertEquals(2, before.get("route").get("waypoints").size(), "đường bay đã lưu lúc điều phối");

        String manager = token(RoleName.LOGISTICS_MANAGER);
        var preview = JSON.readTree(call("GET", "/v1/airspace/wards/" + SAI_GON + "/impact", manager, null).body());
        assertEquals(2, preview.size(), preview.toString());
        assertEquals(0, restrictions.count(), "xem trước không lưu gì");

        var set = call("PUT", "/v1/airspace/wards/" + SAI_GON, manager, "{\"noFly\":true}");
        assertEquals(200, set.statusCode(), set.body());
        String affected = JSON.readTree(set.body()).get("affectedOrders").toString();
        assertTrue(affected.contains(around.getId().toString()), affected);
        assertTrue(affected.contains(grounded.getId().toString()), affected);
        assertEquals(OrderStatus.PREPARING, orders.findById(grounded.getId()).orElseThrow().getStatus(), "không tự hủy đơn");

        var inbox = JSON.readTree(call("GET", "/v1/notifications", operator, null).body());
        assertEquals(1, inbox.get("total").asInt(), inbox.toString());
        assertEquals("NO_FLY_ZONE", inbox.get("items").get(0).get("type").asString());

        var stale = JSON.readTree(call("GET", "/v1/orders/" + around.getId() + "/tracking", operator, null).body());
        assertTrue(stale.get("route").isNull(), "đường cũ đi qua vùng cấm thì không vẽ nữa");

        var refused = call("POST", "/v1/orders/" + grounded.getId() + "/dispatch-plan", operator, null);
        assertEquals(422, refused.statusCode(), refused.body());
        assertTrue(refused.body().contains("Phường Sài Gòn"), refused.body());
        var view = JSON.readTree(call("GET", "/v1/orders/" + grounded.getId() + "/dispatch", operator, null).body());
        assertEquals("NO_FLY_ZONE", view.get("stage").asString());
        assertTrue(assignments.findAll().stream().noneMatch(a -> a.getOrderId().equals(grounded.getId())), "không giao drone");

        assertEquals(200, call("POST", "/v1/orders/" + around.getId() + "/dispatch-plan", operator, null).statusCode());
        var after = JSON.readTree(call("GET", "/v1/orders/" + around.getId() + "/tracking", operator, null).body());
        assertTrue(after.get("route").get("waypoints").size() > 2, "điều phối lại thì lưu đường vòng");
    }

    @Test void loadingTheDefaultListOnlyAddsMissingWardsAndKeepsManagerChoices() throws Exception {
        String manager = token(RoleName.LOGISTICS_MANAGER);
        String admin = token(RoleName.SYSTEM_ADMIN);
        call("PUT", "/v1/airspace/wards/" + SAI_GON, manager, "{\"noFly\":false,\"note\":\"Quản lý mở lại\"}");

        var preview = JSON.readTree(call("GET", "/v1/airspace/wards/defaults", admin, null).body());
        int total = preview.get("total").asInt();
        assertEquals(62, total);
        assertEquals(preview.get("kept").asInt() + preview.get("toAdd").size(), total);
        assertEquals(403, call("POST", "/v1/airspace/wards/defaults", manager, null).statusCode());

        var loaded = call("POST", "/v1/airspace/wards/defaults", admin, null);
        assertEquals(200, loaded.statusCode(), loaded.body());
        assertEquals(preview.get("toAdd").size(), JSON.readTree(loaded.body()).get("wards").size());
        var saiGonRow = restrictions.findById(SAI_GON).orElseThrow();
        assertFalse(saiGonRow.isNoFly(), "phường quản lý đã chỉnh được giữ nguyên");
        assertEquals("Quản lý mở lại", saiGonRow.getNote());

        var again = JSON.readTree(call("GET", "/v1/airspace/wards/defaults", admin, null).body());
        assertEquals(0, again.get("toAdd").size(), "nạp lại không thêm gì");
    }

    private Order order(User customer, Station from, Station to) {
        var order = new Order(customer.getId(), from.getId(), to.getId(),
                new RecipientSnapshot("Người nhận", "0900000000", "1 Lê Lợi", 10.77, 106.70), Instant.now());
        order.changeStatus(OrderStatus.PREPARING);
        return orders.saveAndFlush(order);
    }

    private User user(RoleName role) {
        return users.saveAndFlush(new User(UUID.randomUUID() + "@airspace.test", "unused", "Airspace QA",
                roles.findByName(role).orElseThrow()));
    }

    @Test void boundariesAreLoadedForTheWards() {
        assertEquals(137, catalog.all().size(), "168 đơn vị trừ 30 khu Bà Rịa – Vũng Tàu cũ và Xã Hưng Long chưa có ranh giới");
        assertTrue(catalog.find("HCM168").isEmpty(), "Côn Đảo không còn trong phạm vi");
        var saiGonWard = catalog.find(SAI_GON).orElseThrow();
        assertTrue(saiGonWard.contains(10.779197, 106.699928));
        assertFalse(saiGonWard.contains(10.790563, 106.69446));
    }

    @Test void managerTurnsAWardIntoANoFlyZoneAndEveryoneSeesIt() throws Exception {
        String manager = token(RoleName.LOGISTICS_MANAGER);
        var set = call("PUT", "/v1/airspace/wards/" + SAI_GON, manager, "{\"noFly\":true,\"note\":\"Văn bản QA\"}");
        assertEquals(200, set.statusCode(), set.body());
        JsonNode view = JSON.readTree(set.body());
        assertTrue(view.get("noFly").asBoolean());
        assertTrue(view.get("stations").toString().contains("Trạm Sài Gòn QA"), "báo các trạm nằm trong phường");

        var zones = call("GET", "/v1/airspace/no-fly-zones", token(RoleName.CUSTOMER), null);
        // Không cho trình duyệt giữ bản cũ: tắt cấm là bản đồ khách phải thấy ngay.
        assertEquals("no-cache, private", zones.headers().firstValue("Cache-Control").orElse(""));
        assertEquals(200, zones.statusCode(), zones.body());
        JsonNode list = JSON.readTree(zones.body());
        assertEquals(1, list.size());
        assertEquals(SAI_GON, list.get(0).get("code").asString());
        assertTrue(list.get(0).get("polygons").size() > 0);

        assertEquals(403, call("PUT", "/v1/airspace/wards/" + SAI_GON, token(RoleName.DISPATCHER),
                "{\"noFly\":false}").statusCode());
        assertEquals(404, call("PUT", "/v1/airspace/wards/KHONGCO", manager, "{\"noFly\":true}").statusCode());

        var off = call("PUT", "/v1/airspace/wards/" + SAI_GON, token(RoleName.SYSTEM_ADMIN), "{\"noFly\":false}");
        assertEquals(200, off.statusCode(), off.body());
        assertEquals(0, JSON.readTree(call("GET", "/v1/airspace/no-fly-zones", manager, null).body()).size());
    }

    @Test void routesDetourAroundNoFlyWardsAndStationsInsideAreGrounded() throws Exception {
        var before = airspace.check(tanDinh.getId(), xomChieu.getId());
        assertTrue(before.allowed());
        assertFalse(before.route().detour(), "chưa cấm thì bay thẳng");
        call("PUT", "/v1/airspace/wards/" + SAI_GON, token(RoleName.LOGISTICS_MANAGER), "{\"noFly\":true}");

        // Tân Định -> Xóm Chiếu: đường thẳng đi qua phường Sài Gòn, nay bay vòng.
        var detour = airspace.check(tanDinh.getId(), xomChieu.getId());
        assertTrue(detour.allowed(), detour.reason());
        assertTrue(detour.route().detour());
        assertTrue(detour.route().waypoints().size() > 2);
        assertTrue(detour.route().distanceKm() > detour.route().straightKm());
        var saiGonWard = catalog.find(SAI_GON).orElseThrow();
        var w = detour.route().waypoints();
        for (int i = 1; i < w.size(); i++) {
            assertFalse(saiGonWard.crossedBy(w.get(i - 1)[1], w.get(i - 1)[0], w.get(i)[1], w.get(i)[0]), "đoạn " + i);
        }
        var plan = airspace.plan(tanDinh.getId(), xomChieu.getId());
        assertEquals(RoutePlan.Status.DETOUR, plan.status());
        assertTrue(plan.km() > detour.route().straightKm());

        // Trạm nằm trong phường cấm: không cất/hạ cánh được.
        var grounded = airspace.check(saiGon.getId(), vinhHoi.getId());
        assertFalse(grounded.allowed());
        assertTrue(grounded.reason().contains("Phường Sài Gòn"), grounded.reason());
        var ex = assertThrows(ApiException.class, () -> airspace.requireRouteAllowed(saiGon.getId(), vinhHoi.getId()));
        assertEquals(ErrorCode.NO_FLY_ZONE, ex.getErrorCode());
        assertTrue(airspace.groundedStationIds().contains(saiGon.getId()));
        airspace.requireRouteAllowed(tanDinh.getId(), xomChieu.getId()); // bay vòng được thì không chặn

        // API đường bay cho bản đồ (mọi vai trò).
        var api = call("GET", "/v1/airspace/route?fromLat=" + tanDinh.getLatitude() + "&fromLng=" + tanDinh.getLongitude()
                + "&toLat=" + xomChieu.getLatitude() + "&toLng=" + xomChieu.getLongitude(), token(RoleName.CUSTOMER), null);
        assertEquals(200, api.statusCode(), api.body());
        JsonNode route = JSON.readTree(api.body());
        assertTrue(route.get("allowed").asBoolean());
        assertTrue(route.get("detour").asBoolean());
        assertTrue(route.get("waypoints").size() > 2);
        var none = JSON.readTree(call("GET", "/v1/airspace/route?fromLat=10.779197&fromLng=106.699928&toLat=10.756139&toLng=106.693623",
                token(RoleName.CUSTOMER), null).body());
        assertFalse(none.get("allowed").asBoolean());
        assertTrue(none.get("reason").asString().contains("Phường Sài Gòn"));
    }
}

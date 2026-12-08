package com.smartdrone.api.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.smartdrone.application.dispatch.DroneDispatchService;
import com.smartdrone.application.dispatch.FlightService;
import com.smartdrone.application.dispatch.dto.FlightView;
import com.smartdrone.application.dispatch.dto.DispatchBoardView;
import com.smartdrone.application.dispatch.dto.DispatchView;
import com.smartdrone.domain.enums.RoleName;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/v1")
@Tag(name = "Drone dispatch", description = "Điều phối drone tự động (ước tính theo công thức)")
@SecurityRequirement(name = "bearerAuth")
public class DroneDispatchController {
    private final DroneDispatchService service;
    private final FlightService flights;

    public DroneDispatchController(DroneDispatchService service, FlightService flights) {
        this.service = service;
        this.flights = flights;
    }

    /** GET /v1/orders/{id}/dispatch: xem kế hoạch điều phối drone của một đơn (khách không thấy mã drone, trạm sạc). */
    @GetMapping("/orders/{id}/dispatch")
    @PreAuthorize("hasAnyRole('CUSTOMER','DISPATCHER','STATION_OPERATOR','LOGISTICS_MANAGER')")
    @Operation(summary = "Kế hoạch điều phối drone của đơn: thời gian chờ, lý do chờ, giờ khởi hành và đến dự kiến. Khách hàng không thấy chi tiết vận hành")
    public ResponseEntity<DispatchView> view(JwtAuthenticationToken auth, @PathVariable UUID id) {
        return noStore(service.view(UUID.fromString(auth.getName()), role(auth), id));
    }

    /** GET /v1/dispatch/board: bảng điều phối gồm đội drone và các đơn đang chờ/đang bay của trạm được phân công. */
    @GetMapping("/dispatch/board")
    @PreAuthorize("hasAnyRole('DISPATCHER','STATION_OPERATOR','LOGISTICS_MANAGER')")
    @Operation(summary = "Bảng điều phối: đội drone và các đơn đang cần hoặc đã có drone (trong phạm vi trạm được phân công)")
    public ResponseEntity<DispatchBoardView> board(JwtAuthenticationToken auth) {
        return noStore(service.board(UUID.fromString(auth.getName()), role(auth)));
    }

    /** POST /v1/orders/{id}/dispatch-plan: nhân viên trạm gửi yêu cầu điều phối drone ngay cho đơn (coi là đơn gấp). */
    @PostMapping("/orders/{id}/dispatch-plan")
    @PreAuthorize("hasRole('STATION_OPERATOR')")
    @Operation(summary = "Phân công hoặc tính lại drone cho đơn đã nhận kiện tại trạm gửi")
    public ResponseEntity<DispatchView> assign(JwtAuthenticationToken auth, @PathVariable UUID id) {
        return noStore(service.assignManually(UUID.fromString(auth.getName()), id));
    }

    /** GET /v1/dispatch/flights: danh sách chuyến bay đang chờ khởi hành hoặc đang bay của trạm người xem. */
    @GetMapping("/dispatch/flights")
    @PreAuthorize("hasAnyRole('DISPATCHER','STATION_OPERATOR','LOGISTICS_MANAGER')")
    @Operation(summary = "Các chuyến bay (đơn ghép chung drone) đang chờ khởi hành hoặc đang bay, trong phạm vi trạm được phân công")
    public ResponseEntity<List<FlightView>> flights(JwtAuthenticationToken auth) {
        return noStore(flights.list(UUID.fromString(auth.getName()), role(auth)));
    }

    /** POST /v1/dispatch/flights/{id}/depart: xác nhận khởi hành cả chuyến (mọi đơn cùng sang IN_TRANSIT). */
    @PostMapping("/dispatch/flights/{id}/depart")
    @PreAuthorize("hasAnyRole('STATION_OPERATOR','DISPATCHER')")
    @Operation(summary = "Xác nhận khởi hành cả chuyến: mọi đơn trong chuyến chuyển sang IN_TRANSIT cùng lúc (nhân viên trạm gửi, hoặc điều phối viên làm thay trong trạm được phân công)")
    public ResponseEntity<FlightView> depart(JwtAuthenticationToken auth, @PathVariable UUID id) {
        return noStore(flights.depart(UUID.fromString(auth.getName()), role(auth), id));
    }

    /** POST /v1/dispatch/flights/{id}/arrive: xác nhận cả chuyến đã đến trạm nhận (mọi đơn sang AWAITING_PICKUP). */
    @PostMapping("/dispatch/flights/{id}/arrive")
    @PreAuthorize("hasAnyRole('STATION_OPERATOR','DISPATCHER')")
    @Operation(summary = "Xác nhận cả chuyến đã đến trạm nhận: mọi đơn đang bay chuyển sang AWAITING_PICKUP (nhân viên trạm nhận, hoặc điều phối viên làm thay trong trạm được phân công)")
    public ResponseEntity<FlightView> arrive(JwtAuthenticationToken auth, @PathVariable UUID id) {
        return noStore(flights.arrive(UUID.fromString(auth.getName()), role(auth), id));
    }

    /** Trả 200 kèm Cache-Control: no-store. */
    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    /** Lấy vai trò nghiệp vụ từ token; không thuộc 4 vai trò được hỗ trợ thì trả 403. */
    private static RoleName role(JwtAuthenticationToken auth) {
        for (var role : List.of(RoleName.CUSTOMER, RoleName.STATION_OPERATOR, RoleName.DISPATCHER,
                RoleName.LOGISTICS_MANAGER)) {
            if (auth.getAuthorities().stream().anyMatch(a -> ("ROLE_" + role.name()).equals(a.getAuthority()))) {
                return role;
            }
        }
        throw new AccessDeniedException("Không có quyền xem điều phối drone");
    }
}

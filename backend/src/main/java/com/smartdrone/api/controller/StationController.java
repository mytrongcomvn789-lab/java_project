package com.smartdrone.api.controller;

import java.util.List;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.RequestParam;

import com.smartdrone.application.stations.StationMonitoringService;
import com.smartdrone.application.stations.dto.StationMonitoringView;
import com.smartdrone.domain.enums.StationStatus;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.smartdrone.application.stations.StationMonitoringService;
import com.smartdrone.application.stations.StationService;
import com.smartdrone.application.stations.dto.StationInput;
import com.smartdrone.application.stations.dto.StationStatusInput;
import com.smartdrone.application.stations.dto.StationView;
import com.smartdrone.domain.enums.RoleName;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/v1/stations")
@Tag(name = "Stations", description = "Quản lý thông tin trạm hạ cánh")
@SecurityRequirement(name = "bearerAuth")
public class StationController {
    private final StationService service;
    private final StationMonitoringService monitoring;   // <-- thêm dòng này

    public StationController(StationService service, StationMonitoringService monitoring) {  // <-- thêm tham số
        this.service = service;
        this.monitoring = monitoring;                    // <-- thêm dòng này
    }



    /** GET /v1/stations: danh sách mọi trạm. */
    @GetMapping
    @PreAuthorize("hasAnyRole('CUSTOMER','DISPATCHER','STATION_OPERATOR','LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    @Operation(summary = "Danh sách trạm")
    public ResponseEntity<List<StationView>> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list());
    }

    /** POST /v1/stations: quản lý hậu cần tạo trạm mới, trả 201 kèm Location. */
    @PostMapping
    @PreAuthorize("hasRole('LOGISTICS_MANAGER')")
    @Operation(summary = "Tạo trạm")
    public ResponseEntity<StationView> create(@Valid @RequestBody StationInput input) {
        StationView result = service.create(input);
        URI location = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .path("/{id}").buildAndExpand(result.id()).toUri();
        return ResponseEntity.created(location).cacheControl(CacheControl.noStore()).body(result);
    }

    /** PUT /v1/stations/{id}: quản lý hậu cần sửa thông tin trạm. */
    @PutMapping("/{id}")
    @PreAuthorize("hasRole('LOGISTICS_MANAGER')")
    @Operation(summary = "Cập nhật thông tin trạm")
    public ResponseEntity<StationView> update(@PathVariable UUID id, @Valid @RequestBody StationInput input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.update(id, input));
    }

    /** PATCH /v1/stations/{id}/status: đổi trạng thái trạm (hoạt động, bảo trì, ngừng) và ghi lịch sử. */
    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','STATION_OPERATOR')")
    @Operation(summary = "Đổi trạng thái vận hành trạm (ACTIVE, MAINTENANCE, INACTIVE); operator chỉ đổi trạm được phân công")
    public ResponseEntity<StationView> changeStatus(JwtAuthenticationToken auth, @PathVariable UUID id,
            @Valid @RequestBody StationStatusInput input) {
        var role = auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_LOGISTICS_MANAGER".equals(a.getAuthority()))
                ? RoleName.LOGISTICS_MANAGER : RoleName.STATION_OPERATOR;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.changeStatus(UUID.fromString(auth.getName()), role, id, input));
                
    }

    /**
     * GET /v1/stations/monitoring: giám sát trạm (trạng thái, chỗ đang giữ, số kiện); nhân viên chỉ thấy trạm của mình.
     */
    @GetMapping("/monitoring")
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','DISPATCHER','STATION_OPERATOR')")
    @Operation(summary = "Giám sát trạm: trạng thái vận hành, kết nối, số kiện đang xử lý")
    public ResponseEntity<List<StationMonitoringView>> monitoring(JwtAuthenticationToken auth,
            @RequestParam(required = false) StationStatus status) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(monitoring.monitor(UUID.fromString(auth.getName()), staffRole(auth), status));
    }

    /** Xác định vai trò nhân viên của người gọi từ token (đã được @PreAuthorize giới hạn ở 3 vai trò). */
    private static RoleName staffRole(JwtAuthenticationToken auth) {
        for (var role : List.of(RoleName.LOGISTICS_MANAGER, RoleName.DISPATCHER, RoleName.STATION_OPERATOR)) {
            if (auth.getAuthorities().stream()
                    .anyMatch(a -> ("ROLE_" + role.name()).equals(a.getAuthority()))) {
                return role;
            }
        }
        throw new AccessDeniedException("Không có quyền giám sát trạm");
    }
}
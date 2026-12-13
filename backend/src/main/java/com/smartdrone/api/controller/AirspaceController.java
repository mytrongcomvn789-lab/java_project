package com.smartdrone.api.controller;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.smartdrone.application.airspace.AirspaceService;
import com.smartdrone.application.airspace.dto.AffectedOrder;
import com.smartdrone.application.airspace.dto.DefaultNoFlyPreview;
import com.smartdrone.application.airspace.dto.WardAtView;
import com.smartdrone.application.airspace.dto.WardBulkInput;
import com.smartdrone.application.airspace.dto.WardBulkResult;
import com.smartdrone.application.airspace.dto.AirspaceCheck;
import com.smartdrone.application.airspace.dto.NoFlyZoneView;
import com.smartdrone.application.airspace.dto.RouteView;
import com.smartdrone.application.airspace.dto.WardRestrictionInput;
import com.smartdrone.application.airspace.dto.WardRestrictionView;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/v1/airspace")
@Tag(name = "Airspace", description = "Vùng cấm bay theo phường/xã/đặc khu")
@SecurityRequirement(name = "bearerAuth")
public class AirspaceController {
    private final AirspaceService service;

    public AirspaceController(AirspaceService service) { this.service = service; }

    /** GET /v1/airspace/no-fly-zones: ranh giới các phường/xã đang cấm bay, để vẽ trên bản đồ. */
    @GetMapping("/no-fly-zones")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Vùng cấm bay đang áp dụng")
    public ResponseEntity<List<NoFlyZoneView>> noFlyZones() {
        // Quản lý bật/tắt là bản đồ phải thấy ngay: trình duyệt luôn hỏi lại, ETag theo danh sách mã phường
        // để khi không đổi thì trả 304, khỏi tải lại toàn bộ ranh giới.
        var zones = service.noFlyZones();
        String tag = Integer.toHexString(zones.stream().map(NoFlyZoneView::code).toList().hashCode());
        return ResponseEntity.ok().cacheControl(CacheControl.noCache().cachePrivate()).eTag(tag).body(zones);
    }

    /** GET /v1/airspace/boundaries: ranh giới mọi phường/xã (trang quản lý). */
    @GetMapping("/boundaries")
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    @Operation(summary = "Ranh giới mọi phường/xã/đặc khu")
    public ResponseEntity<List<NoFlyZoneView>> boundaries() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .body(service.boundaries());
    }

    /** GET /v1/airspace/wards: mọi phường/xã kèm trạng thái cấm bay và trạm bên trong. */
    @GetMapping("/wards")
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    @Operation(summary = "Trạng thái cấm bay của từng phường/xã")
    public ResponseEntity<List<WardRestrictionView>> wards() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.wards());
    }

    /** PUT /v1/airspace/wards/{code}: bật/tắt cấm bay cho một phường/xã. */
    @PutMapping("/wards/{code}")
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    @Operation(summary = "Bật/tắt cấm bay cho một phường/xã")
    public WardRestrictionView set(JwtAuthenticationToken auth, @PathVariable String code,
                                   @Valid @RequestBody WardRestrictionInput input) {
        return service.set(UUID.fromString(auth.getName()), code, input);
    }

    /** GET /v1/airspace/wards/{code}/impact: nếu cấm bay phường/xã này thì đơn nào bị ảnh hưởng (chưa lưu gì). */
    @GetMapping("/wards/{code}/impact")
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    @Operation(summary = "Xem trước đơn bị ảnh hưởng khi cấm bay một phường/xã")
    public List<AffectedOrder> impact(@PathVariable String code) {
        return service.impactOf(List.of(code));
    }

    /** POST /v1/airspace/wards/impact: như trên cho nhiều phường/xã (noFly=false thì không đơn nào). */
    @PostMapping("/wards/impact")
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    @Operation(summary = "Xem trước đơn bị ảnh hưởng khi cấm bay nhiều phường/xã")
    public List<AffectedOrder> impactMany(@Valid @RequestBody WardBulkInput input) {
        return input.noFly() ? service.impactOf(input.codes()) : List.of();
    }

    /** PUT /v1/airspace/wards: bật/tắt cấm bay cho nhiều phường/xã. */
    @PutMapping("/wards")
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    @Operation(summary = "Bật/tắt cấm bay cho nhiều phường/xã")
    public WardBulkResult setMany(JwtAuthenticationToken auth, @Valid @RequestBody WardBulkInput input) {
        return service.setMany(UUID.fromString(auth.getName()), input);
    }

    /** GET /v1/airspace/wards/defaults: danh sách mặc định còn thiếu những đơn vị nào. */
    @GetMapping("/wards/defaults")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    @Operation(summary = "Xem trước việc nạp danh sách cấm bay mặc định")
    public DefaultNoFlyPreview defaults() {
        return service.defaultsPreview();
    }

    /** POST /v1/airspace/wards/defaults: cấm bay các đơn vị mặc định còn thiếu. */
    @PostMapping("/wards/defaults")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    @Operation(summary = "Nạp danh sách cấm bay mặc định (không ghi đè dòng đã có)")
    public WardBulkResult loadDefaults(JwtAuthenticationToken auth) {
        return service.loadDefaults(UUID.fromString(auth.getName()));
    }

    /** GET /v1/airspace/at: phường/xã chứa một điểm (dùng khi đặt vị trí trạm). */
    @GetMapping("/at")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Phường/xã chứa một điểm và trạng thái cấm bay")
    public WardAtView at(@RequestParam double lat, @RequestParam double lng) {
        return service.wardAt(lat, lng);
    }

    /** GET /v1/airspace/buffer: biên khoảng đệm an toàn quanh vùng cấm (trang quản lý vẽ nét đứt). */
    @GetMapping("/buffer")
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    @Operation(summary = "Biên khoảng đệm quanh vùng cấm bay")
    public List<List<double[]>> buffer() {
        return service.bufferRings();
    }

    /** GET /v1/airspace/route: đường bay ngắn nhất né vùng cấm giữa hai tọa độ (bản đồ vẽ theo đường này). */
    @GetMapping("/route")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Đường bay né vùng cấm giữa hai tọa độ")
    public ResponseEntity<RouteView> route(@RequestParam double fromLat, @RequestParam double fromLng,
                                           @RequestParam double toLat, @RequestParam double toLng) {
        // Đường bay đổi theo vùng cấm nên cũng không được dùng lại bản cũ.
        return ResponseEntity.ok().cacheControl(CacheControl.noCache().cachePrivate())
                .body(service.routeView(fromLat, fromLng, toLat, toLng));
    }

    /** GET /v1/airspace/check: cặp trạm có bay được không (điều phối xem trước khi chọn trạm). */
    @GetMapping("/check")
    @PreAuthorize("hasAnyRole('DISPATCHER','LOGISTICS_MANAGER')")
    @Operation(summary = "Kiểm tra tuyến bay giữa hai trạm")
    public AirspaceCheck check(@RequestParam UUID pickupStationId, @RequestParam UUID dropoffStationId) {
        return service.check(pickupStationId, dropoffStationId);
    }
}

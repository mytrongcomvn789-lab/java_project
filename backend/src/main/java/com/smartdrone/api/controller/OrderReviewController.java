package com.smartdrone.api.controller;

import com.smartdrone.application.orders.OrderStationChangeService;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import com.smartdrone.application.advice.DispatchAdviceService;
import com.smartdrone.application.common.IfMatchVersion;
import com.smartdrone.application.orders.OrderReviewService;
import com.smartdrone.application.orders.dto.ApproveOrderRequest;
import com.smartdrone.application.orders.dto.OrderDetail;
import com.smartdrone.application.orders.dto.RejectOrderRequest;
import com.smartdrone.application.pricing.PriceQuote;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/v1/orders")
@PreAuthorize("hasRole('DISPATCHER')")
@Tag(name = "Order review", description = "4.1 Điều phối viên duyệt hoặc từ chối đơn trong phạm vi trạm")
@SecurityRequirement(name = "bearerAuth")
public class OrderReviewController {
    private final OrderReviewService service;
    private final DispatchAdviceService advice;
    private final OrderStationChangeService stationChange;

    public OrderReviewController(OrderReviewService service, DispatchAdviceService advice,
            OrderStationChangeService stationChange) {
        this.service = service;
        this.advice = advice;
        this.stationChange = stationChange;
    }

    /** POST /v1/orders/{id}/approve: điều phối viên duyệt đơn, có thể chọn lại cặp trạm gửi/nhận. */
    @PostMapping("/{id}/approve")
    @Operation(summary = "Duyệt đơn PENDING; bắt buộc If-Match")
    public ResponseEntity<OrderDetail> approve(JwtAuthenticationToken auth, @PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody(required = false) ApproveOrderRequest request) {
        UUID pickup = request == null ? null : request.pickupStationId();
        UUID dropoff = request == null ? null : request.dropoffStationId();
        return response(service.approve(UUID.fromString(auth.getName()), id,
                IfMatchVersion.parse(ifMatch), pickup, dropoff));
    }

    /**
     * GET /v1/orders/{id}/station-suggestions: gợi ý các trạm gần địa chỉ lấy hàng và địa chỉ nhận để điều phối chọn.
     */
    @GetMapping("/{id}/station-suggestions")
    @Operation(summary = "Trạm gợi ý cho đơn (gần nơi lấy hàng / nơi giao hàng nhất trước)")
    public ResponseEntity<OrderReviewService.StationSuggestions> suggestions(
            JwtAuthenticationToken auth, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.suggestions(UUID.fromString(auth.getName()), id));
    }

    /** GET /v1/orders/{id}/dispatch-options: các phương án cặp trạm đã xếp hạng, tốt nhất trước. */
    @GetMapping("/{id}/dispatch-options")
    @Operation(summary = "Phương án điều phối cho đơn PENDING: thời gian giao, giá, tải trạm của từng cặp trạm")
    public ResponseEntity<DispatchAdviceService.DispatchOptions> dispatchOptions(
            JwtAuthenticationToken auth, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(advice.options(UUID.fromString(auth.getName()), id));
    }

    /** GET /v1/orders/{id}/price-preview: xem giá đơn nếu đổi sang cặp trạm khác. */
    @GetMapping("/{id}/price-preview")
    public ResponseEntity<PriceQuote> pricePreview(JwtAuthenticationToken auth, @PathVariable UUID id,
            @RequestParam UUID pickupStationId, @RequestParam UUID dropoffStationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.previewPrice(
                UUID.fromString(auth.getName()), id, pickupStationId, dropoffStationId));
    }

    /** POST /v1/orders/{id}/price-proposal: đề xuất giá mới cho khách khi đổi trạm làm tăng giá. */
    @PostMapping("/{id}/price-proposal")
    public ResponseEntity<OrderDetail> proposePrice(JwtAuthenticationToken auth, @PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody ApproveOrderRequest request) {
        return response(service.proposePrice(UUID.fromString(auth.getName()), id,
                IfMatchVersion.parse(ifMatch), request.pickupStationId(), request.dropoffStationId()));
    }

    /** POST /v1/orders/{id}/reject: điều phối viên từ chối đơn, bắt buộc có lý do. */
    @PostMapping("/{id}/reject")
    @Operation(summary = "Từ chối đơn PENDING; bắt buộc If-Match và lý do")
    public ResponseEntity<OrderDetail> reject(JwtAuthenticationToken auth, @PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody RejectOrderRequest request) {
        return response(service.reject(UUID.fromString(auth.getName()), id,
                IfMatchVersion.parse(ifMatch), request.reason()));
    }

    /** POST /v1/orders/{id}/stations: đổi trạm cho đơn đã duyệt, đã lên lịch hoặc giao thất bại. */
    @PostMapping("/{id}/stations")
    @Operation(summary = "Đổi trạm cho đơn APPROVED/SCHEDULED/FAILED; bắt buộc If-Match. Phí đã chốt giữ nguyên")
    public ResponseEntity<OrderDetail> changeStations(JwtAuthenticationToken auth, @PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody(required = false) ApproveOrderRequest request) {
        long version = IfMatchVersion.parse(ifMatch);
        return response(stationChange.change(UUID.fromString(auth.getName()), id, version,
                request == null ? null : request.pickupStationId(),
                request == null ? null : request.dropoffStationId()));
    }

    /** Trả chi tiết đơn kèm no-store và ETag phiên bản mới. */
    private ResponseEntity<OrderDetail> response(OrderDetail detail) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.ETAG, IfMatchVersion.format(detail.version())).body(detail);
    }
}

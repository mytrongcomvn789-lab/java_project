package com.smartdrone.api.controller;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

import com.smartdrone.application.common.IfMatchVersion;
import com.smartdrone.application.orders.CustomerReceiptService;
import com.smartdrone.application.orders.dto.OrderView;
import com.smartdrone.application.orders.dto.ReportIssueRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/v1/orders")
@PreAuthorize("hasRole('CUSTOMER')")
@Tag(name = "Customer receipt", description = "Người gửi báo sự cố khi kiện đang chờ nhận ở trạm")
@SecurityRequirement(name = "bearerAuth")
public class CustomerReceiptController {
    private final CustomerReceiptService service;

    public CustomerReceiptController(CustomerReceiptService service) { this.service = service; }

    @PostMapping("/{id}/issues")
    @Operation(summary = "FAIL bởi khách: AWAITING_PICKUP → FAILED kèm mô tả sự cố (bắt buộc If-Match)")
    public ResponseEntity<OrderView> reportIssue(JwtAuthenticationToken auth, @PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody ReportIssueRequest request) {
        return ok(service.reportIssue(UUID.fromString(auth.getName()), id, IfMatchVersion.parse(ifMatch),
                request.note()));
    }

    private static ResponseEntity<OrderView> ok(OrderView order) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.ETAG, IfMatchVersion.format(order.version())).body(order);
    }
}

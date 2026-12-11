package com.smartdrone.api.controller;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.smartdrone.application.notifications.CustomerNotificationService;
import com.smartdrone.application.notifications.dto.NotificationPage;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/v1/notifications")
@PreAuthorize("hasAnyRole('CUSTOMER','DISPATCHER','STATION_OPERATOR')")
@Tag(name = "Notifications", description = "4.9 Hộp thông báo: trạng thái đơn của khách, cảnh báo cấm bay của nhân viên")
@SecurityRequirement(name = "bearerAuth")
public class NotificationController {
    private final CustomerNotificationService service;

    public NotificationController(CustomerNotificationService service) {
        this.service = service;
    }

    /** GET /v1/notifications: danh sách thông báo của khách, lọc chưa đọc, có phân trang và số chưa đọc. */
    @GetMapping
    @Operation(summary = "Hộp thông báo của tôi (mới nhất trước, kèm số chưa đọc); dùng để tải bù khi kết nối lại")
    public ResponseEntity<NotificationPage> list(JwtAuthenticationToken auth,
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.list(userId(auth), unreadOnly, page, pageSize));
    }

    /** POST /v1/notifications/{id}/read: đánh dấu một thông báo đã đọc, trả 204 (gọi lại vẫn 204). */
    @PostMapping("/{id}/read")
    @Operation(summary = "Đánh dấu một thông báo đã đọc (idempotent)")
    public ResponseEntity<Void> markRead(JwtAuthenticationToken auth, @PathVariable UUID id) {
        service.markRead(userId(auth), id);
        return ResponseEntity.noContent().build();
    }

    /** POST /v1/notifications/read-all: đánh dấu mọi thông báo của khách là đã đọc. */
    @PostMapping("/read-all")
    @Operation(summary = "Đánh dấu tất cả thông báo của tôi đã đọc")
    public ResponseEntity<Void> markAllRead(JwtAuthenticationToken auth) {
        service.markAllRead(userId(auth));
        return ResponseEntity.noContent().build();
    }

    /** Lấy id người dùng từ JWT. */
    private static UUID userId(JwtAuthenticationToken auth) {
        return UUID.fromString(auth.getName());
    }
}
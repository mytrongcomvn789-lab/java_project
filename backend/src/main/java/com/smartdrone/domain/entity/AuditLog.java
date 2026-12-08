package com.smartdrone.domain.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

// Nhật ký thao tác quan trọng (NFR-07): thao tác quản trị, đăng nhập/đăng xuất, đổi quyền, quản lý trạm...
// Chỉ thêm mới. Admin tra cứu qua GET /v1/audit-events (task 2.4).
// Không bao giờ ghi mật khẩu/token vào detail.
@Entity
@Table(name = "audit_logs", indexes = {
        @Index(name = "ix_audit_logs_time", columnList = "occurred_at"),
        @Index(name = "ix_audit_logs_actor", columnList = "actor_id, occurred_at"),
        @Index(name = "ix_audit_logs_target", columnList = "target_type, target_id, occurred_at")
})
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "actor_id", updatable = false)
    private UUID actorId;

    @Column(name = "actor_email", length = 150, updatable = false)
    private String actorEmail;

    @Column(name = "actor_role", length = 30, updatable = false)
    private String actorRole;

    @Column(nullable = false, length = 60, updatable = false)
    private String action;

    @Column(name = "target_type", nullable = false, length = 40, updatable = false)
    private String targetType;

    @Column(name = "target_id", length = 100, updatable = false)
    private String targetId;

    @org.hibernate.annotations.Nationalized // mô tả có tên trạm, lý do bằng tiếng Việt
    @Column(length = 1000, updatable = false)
    private String detail;

    // 2.4: IP kết nối và traceId của request, để từ dòng audit tra ra log ứng dụng.
    @Column(name = "ip_address", length = 45, updatable = false)
    private String ipAddress;

    @Column(name = "trace_id", length = 36, updatable = false)
    private String traceId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected AuditLog() { }

    /** Tạo một dòng nhật ký thao tác: ai làm, vai trò, hành động, đối tượng, mô tả, IP, traceId và thời điểm. */
    public AuditLog(UUID actorId, String actorEmail, String actorRole, String action,
            String targetType, String targetId, String detail, String ipAddress, String traceId,
            Instant occurredAt) {
        this.actorId = actorId;
        this.actorEmail = actorEmail;
        this.actorRole = actorRole;
        this.action = action;
        this.targetType = targetType;
        this.targetId = targetId;
        this.detail = detail == null || detail.length() <= 1000 ? detail : detail.substring(0, 1000);
        this.ipAddress = ipAddress;
        this.traceId = traceId;
        this.occurredAt = occurredAt;
    }

    public UUID getId() { return id; }
    public UUID getActorId() { return actorId; }
    public String getActorEmail() { return actorEmail; }
    public String getActorRole() { return actorRole; }
    public String getAction() { return action; }
    public String getTargetType() { return targetType; }
    public String getTargetId() { return targetId; }
    public String getDetail() { return detail; }
    public String getIpAddress() { return ipAddress; }
    public String getTraceId() { return traceId; }
    public Instant getOccurredAt() { return occurredAt; }
}

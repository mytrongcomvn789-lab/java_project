package com.smartdrone.domain.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Nationalized;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Cấm bay theo phường/xã/đặc khu: drone không được bay qua ranh giới đơn vị có noFly = true.
 * Chỉ lưu các đơn vị đã được đặt (thiếu dòng = được bay). Ranh giới lấy từ file seed, không lưu DB.
 */
@Entity
@Table(name = "ward_flight_restrictions")
@EntityListeners(AirspaceChanges.class)
public class WardFlightRestriction {

    /** Mã đơn vị hành chính (như cột code của seed/hcm-ward-stations.csv). */
    @Id
    @Column(name = "ward_code", length = 10)
    private String wardCode;

    @Nationalized
    @Column(name = "ward_name", nullable = false, length = 120)
    private String wardName;

    @Column(name = "no_fly", nullable = false)
    private boolean noFly;

    @Nationalized
    @Column(length = 300)
    private String note;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    protected WardFlightRestriction() { }

    public WardFlightRestriction(String wardCode, String wardName, boolean noFly, String note,
                                 UUID updatedBy, Instant now) {
        this.wardCode = wardCode;
        this.wardName = wardName;
        this.noFly = noFly;
        this.note = note;
        this.updatedBy = updatedBy;
        this.updatedAt = now;
    }

    /** Bật/tắt cấm bay, kèm ghi chú (lý do, văn bản). */
    public void set(boolean noFly, String note, UUID actor, Instant now) {
        this.noFly = noFly;
        this.note = note;
        this.updatedBy = actor;
        this.updatedAt = now;
    }

    public String getWardCode() { return wardCode; }
    public String getWardName() { return wardName; }
    public boolean isNoFly() { return noFly; }
    public String getNote() { return note; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getUpdatedBy() { return updatedBy; }
}

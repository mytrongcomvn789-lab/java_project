package com.smartdrone.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Bảng giá demo có phiên bản; chỉ quản trị viên được thay đổi qua API. */
@Entity
@Table(name = "pricing_policy")
public class PricingPolicy {
    @Id private Integer id = 1;
    @Column(nullable = false) private long revision = 1;
    @Column(nullable = false) private long baseFee = 15000;
    @Column(nullable = false) private long mediumFee = 10000;
    @Column(nullable = false) private long bulkyFee = 25000;
    @Column(nullable = false) private long perKmFee = 4000;

    protected PricingPolicy() { }
    /** Bảng giá mặc định dùng cho demo khi chưa có cấu hình. */
    public static PricingPolicy demoDefault() { return new PricingPolicy(); }
    /** Cập nhật các mức phí và tăng số phiên bản bảng giá. */
    public void update(long baseFee, long mediumFee, long bulkyFee, long perKmFee) {
        this.baseFee = baseFee;
        this.mediumFee = mediumFee;
        this.bulkyFee = bulkyFee;
        this.perKmFee = perKmFee;
        revision++;
    }
    public long getRevision() { return revision; }
    public long getBaseFee() { return baseFee; }
    public long getMediumFee() { return mediumFee; }
    public long getBulkyFee() { return bulkyFee; }
    public long getPerKmFee() { return perKmFee; }
}

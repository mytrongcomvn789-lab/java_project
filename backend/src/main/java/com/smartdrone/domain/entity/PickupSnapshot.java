package com.smartdrone.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import org.hibernate.annotations.Nationalized;

/**
 * Bản chụp nơi lấy hàng (nhà khách) lúc đặt đơn. Cột cho phép NULL vì đơn tạo trước khi có
 * tính năng này không có địa chỉ lấy hàng; đơn mới luôn có đủ.
 */
@Embeddable
public class PickupSnapshot {

    @Nationalized
    @Column(name = "pickup_contact_name", length = 120)
    private String name;

    @Column(name = "pickup_contact_phone", length = 20)
    private String phone;

    @Nationalized
    @Column(name = "pickup_address_line", length = 500)
    private String addressLine;

    @Column(name = "pickup_latitude")
    private Double latitude;

    @Column(name = "pickup_longitude")
    private Double longitude;

    protected PickupSnapshot() { }

    public PickupSnapshot(String name, String phone, String addressLine,
                          double latitude, double longitude) {
        this.name = name;
        this.phone = phone;
        this.addressLine = addressLine;
        this.latitude = latitude;
        this.longitude = longitude;
    }

    public String getName() { return name; }
    public String getPhone() { return phone; }
    public String getAddressLine() { return addressLine; }
    public Double getLatitude() { return latitude; }
    public Double getLongitude() { return longitude; }
}

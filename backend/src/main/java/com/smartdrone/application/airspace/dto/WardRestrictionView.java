package com.smartdrone.application.airspace.dto;

import java.time.Instant;
import java.util.List;

import com.smartdrone.application.airspace.WardBoundaryCatalog.Ward;
import com.smartdrone.domain.entity.WardFlightRestriction;

/**
 * Một phường/xã trên trang quản lý: trạng thái cấm bay, ghi chú, lần sửa cuối, các trạm nằm bên trong,
 * số đơn chưa kết thúc dùng các trạm đó, và (chỉ sau khi vừa bật cấm) danh sách đơn bị ảnh hưởng.
 */
public record WardRestrictionView(String code, String name, boolean noFly, String note, Instant updatedAt,
                                  List<String> stations, int orderCount, List<AffectedOrder> affectedOrders) {
    public static WardRestrictionView of(Ward ward, WardFlightRestriction row, List<String> stations,
                                         int orderCount) {
        return new WardRestrictionView(ward.code(), ward.name(), row != null && row.isNoFly(),
                row == null ? null : row.getNote(), row == null ? null : row.getUpdatedAt(), stations,
                orderCount, List.of());
    }
}

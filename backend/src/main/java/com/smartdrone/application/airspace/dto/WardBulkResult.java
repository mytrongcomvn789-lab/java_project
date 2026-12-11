package com.smartdrone.application.airspace.dto;

import java.util.List;

/** Trạng thái mới của các phường/xã vừa đổi và các đơn bị ảnh hưởng (gộp). */
public record WardBulkResult(List<WardRestrictionView> wards, List<AffectedOrder> affectedOrders) { }

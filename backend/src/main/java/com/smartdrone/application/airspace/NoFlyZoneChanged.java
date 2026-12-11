package com.smartdrone.application.airspace;

import java.util.List;

import com.smartdrone.application.airspace.dto.AffectedOrder;

/** Vừa bật cấm bay và có đơn bị ảnh hưởng: dùng để báo cho điều phối và nhân viên trạm sau khi commit. */
public record NoFlyZoneChanged(List<String> wardNames, List<AffectedOrder> orders) { }

package com.smartdrone.application.airspace.dto;

import java.util.List;

/**
 * Nếu nạp danh sách mặc định thì thêm những đơn vị nào. total = số đơn vị trong danh sách; kept = số đơn vị đã có
 * trong bảng (đang cấm, hoặc quản lý đã chỉnh) nên được giữ nguyên.
 */
public record DefaultNoFlyPreview(List<Item> toAdd, int total, int kept) {
    public record Item(String code, String name) { }
}

package com.smartdrone.application.airspace.dto;

import java.util.List;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Bật/tắt cấm bay cho nhiều phường/xã cùng lúc (cũng dùng để xem trước ảnh hưởng). */
public record WardBulkInput(
        @NotEmpty(message = "Cần chọn ít nhất một phường/xã") @Size(max = 168, message = "Chọn tối đa 168 đơn vị")
        List<String> codes,
        @NotNull(message = "Cần chọn cấm bay hay cho phép") Boolean noFly,
        @Size(max = 300, message = "Ghi chú tối đa 300 ký tự") String note) { }

package com.smartdrone.application.airspace.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Bật/tắt cấm bay cho một phường/xã; ghi chú (lý do, số văn bản) không bắt buộc. */
public record WardRestrictionInput(@NotNull(message = "Cần chọn cấm bay hay cho phép") Boolean noFly,
                                   @Size(max = 300, message = "Ghi chú tối đa 300 ký tự") String note) { }

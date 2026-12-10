package com.smartdrone.application.ai;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;

import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.eta.EtaService;
import com.smartdrone.application.orders.OrderQueryService;
import com.smartdrone.application.orders.OrderTrackingService;
import com.smartdrone.application.orders.dto.OrderDetail;
import com.smartdrone.application.orders.dto.TrackingView;
import com.smartdrone.application.statistics.DateBasis;
import com.smartdrone.application.statistics.StatisticsService;
import com.smartdrone.domain.enums.RoleName;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Cổng truy cập dữ liệu đơn của module AI (7.5 dùng OperationsDataReader qua StatisticsService): kiểm vai trò theo tác vụ và phạm vi đơn/trạm TRƯỚC khi lấy dữ liệu,
 * rồi chỉ trả về dữ liệu tối thiểu (không email, SĐT, địa chỉ chi tiết, tên người nhận, mã nhận hàng).
 * Chỉ đi qua OrderQueryService/OrderTrackingService/EtaService (khách chỉ đơn của mình, nhân viên theo trạm) và StatisticsService (số liệu tổng hợp);
 * không chạm repository/entity. Đơn ngoài phạm vi và đơn không tồn tại cùng trả 404 (quy ước của repo).
 */
@Component
public class AiDataAccessGuard {
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private final OrderQueryService orders;
    private final OrderTrackingService tracking;
    private final EtaService eta;
    private final StatisticsService statistics;
    private final ObjectMapper mapper = new ObjectMapper();

    public AiDataAccessGuard(OrderQueryService orders, OrderTrackingService tracking, EtaService eta,
                             StatisticsService statistics) {
        this.orders = orders;
        this.tracking = tracking;
        this.eta = eta;
        this.statistics = statistics;
    }

    /** Vai trò không được phép làm tác vụ này -> 403. */
    public void requireTask(AiTask task, RoleName role) {
        if (!task.isAllowedFor(role)) throw new ApiException(ErrorCode.FORBIDDEN);
    }

    /**
     * Dữ liệu tối thiểu của MỘT đơn mà người dùng được xem; ngoài phạm vi -> 404.
     * Gồm tuyến trạm, gói hàng, phí, khung giờ giao và ETA công thức (7.2) để trợ lý trả lời đúng theo đơn,
     * vẫn không có email, SĐT, địa chỉ chi tiết, tên người nhận hay mã nhận hàng. Giờ in theo giờ Việt Nam.
     */
    @PreAuthorize("hasAnyRole('CUSTOMER','DISPATCHER','STATION_OPERATOR')")
    public List<AiDataBlock> orderBlocks(AiTask task, UUID userId, RoleName role, UUID orderId) {
        requireTask(task, role);
        OrderDetail o = orders.get(userId, role, orderId);
        TrackingView t = tracking.get(userId, role, orderId);
        StringBuilder sb = new StringBuilder();
        sb.append("orderId: ").append(o.id()).append('\n');
        sb.append("status: ").append(o.status()).append(" (").append(o.statusLabel()).append(")\n");
        sb.append("createdAt: ").append(time(o.createdAt())).append('\n');
        sb.append("updatedAt: ").append(time(o.updatedAt())).append('\n');
        sb.append("pickupStation: ").append(station(t.pickup())).append('\n');
        sb.append("dropoffStation: ").append(station(t.dropoff())).append('\n');
        if (o.packageInfo() != null) {
            var p = o.packageInfo();
            if (p.description() != null && !p.description().isBlank())
                sb.append("packageDescription: ").append(p.description().strip()).append('\n');
            sb.append("packageWeightGrams: ").append(p.weightGrams()).append('\n');
            sb.append("packageSizeCm: ").append(p.lengthCm()).append('x').append(p.widthCm()).append('x')
                    .append(p.heightCm()).append('\n');
            sb.append("packagePhotos: ").append(p.photoFileIds() == null ? 0 : p.photoFileIds().size()).append('\n');
        }
        if (o.price() != null) {
            sb.append("price: ").append(money(o.price().totalFee())).append(" (bảng giá ").append(o.price().tier())
                    .append(", khoảng cách ").append(km(o.price().distanceKm())).append(" km đường chim bay")
                    .append(o.price().approximate() ? ", ước tính" : "").append(")\n");
        }
        if (o.proposedPrice() != null) {
            sb.append("proposedPrice: ").append(money(o.proposedPrice().totalFee())).append(", ")
                    .append(o.proposedPriceAccepted() ? "khách đã đồng ý" : "đang chờ khách đồng ý trong chi tiết đơn")
                    .append('\n');
        }
        sb.append("deliveryAttemptsUsed: ").append(t.attempts() == null ? 0 : t.attempts().size())
                .append(" / tối đa ").append(t.maxAttempts()).append('\n');
        if (t.attempt() != null) {
            sb.append("currentAttempt: lần ").append(t.attempt().attemptNo()).append(", khung giờ ")
                    .append(time(t.attempt().slotStart())).append(" - ").append(time(t.attempt().slotEnd())).append('\n');
        } else {
            sb.append("currentAttempt: chưa xếp lịch giao\n");
        }
        sb.append(eta(userId, role, orderId));
        if (t.timeline() != null) {
            sb.append("history:\n");
            t.timeline().forEach(h -> {
                sb.append("- ").append(h.toStatus()).append(" (").append(h.toStatusLabel()).append(") lúc ")
                        .append(time(h.occurredAt()));
                if (h.reason() != null && !h.reason().isBlank()) sb.append(", lý do: ").append(h.reason().strip());
                sb.append('\n');
            });
        }
        sb.append("now: ").append(time(Instant.now())).append('\n');
        return List.of(new AiDataBlock("order", sb.toString()));
    }

    /** ETA bản công thức (7.2, không gọi AI); chỉ có khi đơn đã xếp lịch, đang chuẩn bị hoặc đang bay. */
    private String eta(UUID userId, RoleName role, UUID orderId) {
        JsonNode e = eta.estimate(userId, role, orderId).result();
        if (!e.path("applicable").asBoolean()) return "eta: không áp dụng ở trạng thái hiện tại\n";
        if (!e.path("computed").asBoolean()) return "eta: chưa tính được (" + e.path("reason").asString() + ")\n";
        return "eta: dự kiến đến trạm nhận lúc " + time(Instant.parse(e.path("etaAt").asString()))
                + " (khoảng " + e.path("etaMinutes").asLong() + " phút nữa; độ tin cậy THẤP, ước tính theo công thức,"
                + " không phải cam kết)\n";
    }

    /** Tên trạm để đưa vào dữ liệu gửi AI; chưa chọn trạm thì ghi "chưa chọn". */
    private static String station(TrackingView.StationPoint s) {
        return s == null || s.name() == null ? "chưa chọn" : s.name();
    }

    /**
     * Số tiền gửi AI, phân cách hàng nghìn bằng dấu phẩy (45000 -> "45,000 VND"). Viết liền "45000" thì
     * PersonalDataRedactor coi là dãy số dài (OTP) và che thành [number], AI không trả lời được phí giao.
     * Dấu phẩy cũng không nằm trong mẫu số điện thoại nên số tiền lớn (1,250,000) không bị che nhầm.
     */
    public static String money(Long vnd) {
        return vnd == null ? "chưa có" : String.format(java.util.Locale.US, "%,d VND", vnd);
    }

    /** Khoảng cách làm tròn 1 chữ số thập phân; số lẻ dài (12.3456789) cũng bị che thành [number]. */
    static String km(Double value) {
        return value == null ? "không rõ" : String.format(java.util.Locale.US, "%.1f", value);
    }

    /** Định dạng thời điểm theo giờ Việt Nam để gửi AI; không có thì ghi "không rõ". */
    private static String time(Instant at) {
        return at == null ? "không rõ" : TIME.format(at) + " (giờ Việt Nam)";
    }

    /** 7.3: chi tiết MỘT đơn (kèm timeline) mà người dùng được xem; ngoài phạm vi -> 404. Chỉ service tóm tắt dùng, nó tự lọc trường trước khi tạo prompt. */
    @PreAuthorize("hasAnyRole('CUSTOMER','DISPATCHER','STATION_OPERATOR')")
    public OrderDetail orderForSummary(UUID userId, RoleName role, UUID orderId) {
        requireTask(AiTask.ORDER_SUMMARY, role);
        return orders.get(userId, role, orderId);
    }

    /** Số liệu tổng hợp theo bộ lọc thống kê 5.1 (chỉ LOGISTICS_MANAGER, phạm vi trạm do StatisticsService áp). */
    @PreAuthorize("hasRole('LOGISTICS_MANAGER')")
    public List<AiDataBlock> analyticsBlocks(UUID userId, RoleName role, java.time.LocalDate from,
                                             java.time.LocalDate to, DateBasis basis, UUID stationId) {
        requireTask(AiTask.OPS_ANALYSIS, role);
        var summary = statistics.summary(userId, statistics.period(from, to, basis, stationId));
        return List.of(new AiDataBlock("statistics_summary", mapper.writeValueAsString(summary)));
    }
}

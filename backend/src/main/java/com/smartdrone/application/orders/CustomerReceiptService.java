package com.smartdrone.application.orders;

import java.util.Comparator;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.orders.dto.OrderView;
import com.smartdrone.application.packages.PackageService;
import com.smartdrone.application.workflow.OrderTransitionService;
import com.smartdrone.application.workflow.TransitionCommand;
import com.smartdrone.domain.entity.DeliveryAttempt;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.enums.AttemptStatus;
import com.smartdrone.domain.enums.FailureReason;
import com.smartdrone.domain.enums.OrderAction;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.DeliveryAttemptRepository;
import com.smartdrone.infrastructure.persistence.OrderRepository;

/**
 * Người gửi báo sự cố khi kiện đã tới trạm nhận (AWAITING_PICKUP): FAIL → FAILED, điều phối xử lý tiếp.
 * Việc xác nhận ĐÃ GIAO thuộc nhân viên trạm nhận (DeliveryConfirmationService), không phải người gửi.
 * Chỉ đơn của chính khách; mọi đổi trạng thái đi qua OrderTransitionService (If-Match, luật, lịch sử).
 */
@Service
@PreAuthorize("hasRole('CUSTOMER')")
public class CustomerReceiptService {
    private final OrderRepository orders;
    private final DeliveryAttemptRepository attempts;
    private final OrderTransitionService transitions;
    private final PackageService packages;

    public CustomerReceiptService(OrderRepository orders, DeliveryAttemptRepository attempts,
            OrderTransitionService transitions, PackageService packages) {
        this.orders = orders; this.attempts = attempts; this.transitions = transitions; this.packages = packages;
    }

    /** Khách báo sự cố khi nhận (hàng hỏng, thiếu, không thấy kiện...): đơn sang Giao thất bại kèm ghi chú. */
    @Transactional
    public OrderView reportIssue(UUID customerId, UUID orderId, long version, String note) {
        String cleaned = note == null ? "" : note.strip();
        if (cleaned.isEmpty()) throw new ApiException(ErrorCode.VALIDATION_ERROR, "Vui lòng mô tả sự cố");
        if (cleaned.length() > 500) throw new ApiException(ErrorCode.VALIDATION_ERROR, "Mô tả tối đa 500 ký tự");
        Order order = load(customerId, orderId);
        transitions.transition(order, new TransitionCommand(OrderAction.FAIL, customerId, RoleName.CUSTOMER,
                version, "Khách báo sự cố: " + cleaned, activeAttempt(orderId), null, FailureReason.OTHER));
        return view(order);
    }

    private Order load(UUID customerId, UUID orderId) {
        return orders.findByIdAndCustomerId(orderId, customerId)
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private UUID activeAttempt(UUID orderId) {
        return attempts.findByOrderIdOrderByAttemptNoAsc(orderId).stream()
                .filter(a -> a.getStatus() == AttemptStatus.ACTIVE)
                .max(Comparator.comparingInt(DeliveryAttempt::getAttemptNo))
                .map(DeliveryAttempt::getId).orElse(null);
    }

    private OrderView view(Order order) {
        return OrderView.from(order, packages.findByOrderId(order.getId()).orElse(null));
    }
}

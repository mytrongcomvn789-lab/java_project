package com.smartdrone.application.orders.scope;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;
import com.smartdrone.application.orders.dto.OrderListQuery;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.enums.OrderStatus;

public final class OrderSpecs {
    private OrderSpecs() { }

    /** Điều kiện truy vấn giới hạn đơn theo phạm vi (chủ đơn, trạm được phân công, hoặc không gì cả). */
    public static Specification<Order> inScope(OrderScope scope) {
        return switch (scope) {
            case OrderScope.Own own ->
                    (root, q, cb) -> cb.equal(root.get("customerId"), own.customerId());
            case OrderScope.Stations s ->
                    (root, q, cb) -> cb.or(root.get("pickupStationId").in(s.stationIds()),
                                           root.get("dropoffStationId").in(s.stationIds()),
                                           cb.and(cb.isTrue(cb.literal(s.includePendingSuggestions())),
                                               cb.equal(root.get("status"), OrderStatus.PENDING),
                                               cb.or(root.get("suggestedPickupStationId").in(s.stationIds()),
                                                     root.get("suggestedDropoffStationId").in(s.stationIds()))));
            case OrderScope.Nothing n ->
                    (root, q, cb) -> cb.disjunction(); // không khớp dòng nào
        };
    }

    /** Điều kiện lọc theo id đơn. */
    public static Specification<Order> hasId(UUID id) {
        return (root, q, cb) -> cb.equal(root.get("id"), id);
    }

    /** Scope LUÔN được ghép đầu tiên; các bộ lọc chỉ thu hẹp thêm, không bao giờ mở rộng. */
    public static Specification<Order> forList(OrderScope scope, OrderListQuery f) {
        List<Specification<Order>> parts = new ArrayList<>();
        parts.add(inScope(scope));
        if (f.orderId() != null) parts.add(hasId(f.orderId()));
        if (f.status() != null) parts.add(hasStatus(f.status()));
        if (f.from() != null) parts.add(createdFrom(f.from()));
        if (f.to() != null) parts.add(createdBefore(f.to()));
        if (f.stationId() != null) parts.add(atStation(f.stationId()));
        if (f.customerId() != null) parts.add((root, q, cb) -> cb.equal(root.get("customerId"), f.customerId()));
        if (f.text() != null) parts.add(matchesText(f.text()));
        return Specification.allOf(parts);
    }

    /** Ô tìm của nhân viên: đầu mã đơn ("#A1F3", "a1f3c2d0") hoặc một phần tên / số điện thoại / địa chỉ người nhận. */
    private static Specification<Order> matchesText(String text) {
        String t = text.strip().toLowerCase(java.util.Locale.ROOT);
        String code = t.startsWith("#") ? t.substring(1) : t;
        String like = "%" + t.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"; // '!' là ký tự thoát
        return (root, q, cb) -> {
            List<jakarta.persistence.criteria.Predicate> any = new ArrayList<>();
            if (code.matches("[0-9a-f-]{4,36}")) {
                any.add(cb.like(cb.lower(root.get("id").as(String.class)), code + "%"));
            }
            any.add(cb.like(cb.lower(root.get("recipient").get("name")), like, '!'));
            any.add(cb.like(root.get("recipient").get("phone"), like, '!'));
            any.add(cb.like(cb.lower(root.get("recipient").get("addressLine")), like, '!'));
            return cb.or(any.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
    }

    /** Điều kiện lọc theo trạng thái đơn. */
    private static Specification<Order> hasStatus(OrderStatus s) {
        return (root, q, cb) -> cb.equal(root.get("status"), s);
    }
    /** Điều kiện lọc đơn tạo từ thời điểm này trở đi. */
    private static Specification<Order> createdFrom(Instant from) {
        return (root, q, cb) -> cb.greaterThanOrEqualTo(root.get("createdAt"), from);
    }
    private static Specification<Order> createdBefore(Instant to) { // "to" là mốc loại trừ
        return (root, q, cb) -> cb.lessThan(root.get("createdAt"), to);
    }
    /** Điều kiện lọc đơn liên quan một trạm: là trạm gửi/nhận, hoặc là trạm gợi ý của đơn còn chờ duyệt. */
    private static Specification<Order> atStation(UUID stationId) {
        return (root, q, cb) -> cb.or(cb.equal(root.get("pickupStationId"), stationId),
                                      cb.equal(root.get("dropoffStationId"), stationId),
                                      cb.and(cb.equal(root.get("status"), OrderStatus.PENDING),
                                          cb.or(cb.equal(root.get("suggestedPickupStationId"), stationId),
                                                cb.equal(root.get("suggestedDropoffStationId"), stationId))));
    }
}

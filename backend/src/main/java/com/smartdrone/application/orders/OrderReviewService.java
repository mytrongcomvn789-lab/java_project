package com.smartdrone.application.orders;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.orders.dto.OrderDetail;
import com.smartdrone.application.orders.dto.StatusHistoryView;
import com.smartdrone.application.orders.scope.OrderScopeResolver;
import com.smartdrone.application.orders.scope.OrderSpecs;
import com.smartdrone.application.packages.PackageService;
import com.smartdrone.application.pricing.PriceQuote;
import com.smartdrone.application.pricing.PricingService;
import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.stations.StationDirectory;
import com.smartdrone.application.stations.StationSuggestionService;
import com.smartdrone.application.workflow.OrderTransitionService;
import com.smartdrone.application.workflow.TransitionCommand;
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.OrderStatusHistory;
import com.smartdrone.domain.enums.OrderAction;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.OrderRepository;
import com.smartdrone.infrastructure.persistence.OrderStatusHistoryRepository;

/** 4.1: phạm vi giống danh sách 3.7, quyết định và lịch sử cùng transaction. */
@Service
@PreAuthorize("hasRole('DISPATCHER')")
public class OrderReviewService {
    private final OrderRepository orders;
    private final OrderScopeResolver scopes;
    private final OrderTransitionService transitions;
    private final OrderStatusHistoryRepository history;
    private final PackageService packages;
    private final OrderReviewEventPublisher events;
    private final StationDirectory stationDirectory;
    private final StationSuggestionService suggestionService;
    private final Clock clock;
    private final PricingService pricing;
    private final AuditService audit;

    public OrderReviewService(OrderRepository orders, OrderScopeResolver scopes,
            OrderTransitionService transitions, OrderStatusHistoryRepository history,
            PackageService packages, OrderReviewEventPublisher events,
            StationDirectory stationDirectory, StationSuggestionService suggestionService, Clock clock,
            PricingService pricing, AuditService audit) {
        this.orders = orders; this.scopes = scopes; this.transitions = transitions;
        this.history = history; this.packages = packages; this.events = events;
        this.stationDirectory = stationDirectory; this.suggestionService = suggestionService;
        this.clock = clock;
        this.pricing = pricing; this.audit = audit;
    }

    /** Vùng cấm bay: chặn cặp trạm không bay được (kể cả khi đã tính đường vòng). Không có bean thì không kiểm tra. */
    private com.smartdrone.application.airspace.AirspaceService airspace;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAirspace(com.smartdrone.application.airspace.AirspaceService airspace) { this.airspace = airspace; }


    /** Duyệt đơn. Hai trạm đều null = giữ trạm gợi ý; gửi thì phải gửi đủ cả hai. */
    @Transactional
    public OrderDetail approve(UUID actorId, UUID orderId, long version,
                               UUID pickupStationId, UUID dropoffStationId) {
        return review(actorId, orderId, version, OrderAction.APPROVE, null, pickupStationId, dropoffStationId);
    }

    /** Điều phối viên từ chối đơn đang chờ duyệt, lý do dài 1–500 ký tự. */
    @Transactional
    public OrderDetail reject(UUID actorId, UUID orderId, long version, String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Lý do từ chối phải có 1–500 ký tự");
        }
        return review(actorId, orderId, version, OrderAction.REJECT, reason.strip(), null, null);
    }

    /** Trạm gợi ý cho điều phối viên: gần nơi lấy hàng và gần nơi giao hàng nhất trước. */
    @Transactional(readOnly = true)
    public StationSuggestions suggestions(UUID actorId, UUID orderId) {
        Order order = load(actorId, orderId);
        var pickup = order.getPickup();
        var to = order.getRecipient();
        boolean hasPickup = pickup != null && pickup.getLatitude() != null && pickup.getLongitude() != null;
        return new StationSuggestions(order.getPickupStationId(), order.getDropoffStationId(),
                order.getSuggestedPickupStationId(), order.getSuggestedDropoffStationId(),
                suggestionService.nearest(hasPickup ? pickup.getLatitude() : null,
                        hasPickup ? pickup.getLongitude() : null),
                suggestionService.nearest(to.getLatitude(), to.getLongitude()));
    }

    public record StationSuggestions(UUID currentPickupStationId, UUID currentDropoffStationId,
                                     UUID suggestedPickupStationId, UUID suggestedDropoffStationId,
                                     List<StationSuggestionService.Candidate> forPickup,
                                     List<StationSuggestionService.Candidate> forDropoff) { }

    /** Tính thử giá đơn nếu đổi sang cặp trạm khác, không lưu gì. */
    @Transactional(readOnly = true)
    public PriceQuote previewPrice(UUID actorId, UUID orderId, UUID pickup, UUID dropoff) {
        Order order = load(actorId, orderId);
        validateStations(pickup, dropoff);
        return reprice(order, pickup, dropoff);
    }

    /** Đề xuất giá mới cho khách khi cặp trạm mới làm tăng giá; khách phải đồng ý trước khi duyệt. */
    @Transactional
    public OrderDetail proposePrice(UUID actorId, UUID orderId, long version, UUID pickup, UUID dropoff) {
        Order order = load(actorId, orderId);
        if (order.getVersion() != version) throw new ApiException(ErrorCode.VERSION_CONFLICT);
        if (order.getStatus() != com.smartdrone.domain.enums.OrderStatus.PENDING)
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        validateStations(pickup, dropoff);
        PriceQuote next = reprice(order, pickup, dropoff);
        if (next == null || next.totalFee() <= order.getPrice().totalFee())
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Chỉ cần đề nghị giá mới khi giá tăng");
        order.proposePrice(pickup, dropoff, next, clock.instant());
        orders.saveAndFlush(order);
        audit.record(actorId, "ORDER_PRICE_PROPOSED", "ORDER", orderId.toString(),
                "old=" + order.getPrice().totalFee() + ", new=" + next.totalFee());
        return OrderDetail.from(order, packages.findByOrderId(orderId).orElse(null),
                history.findByOrderIdOrderByOrderVersionAsc(orderId).stream()
                        .map(StatusHistoryView::from).toList());
    }

    /** Tìm đơn trong phạm vi của điều phối viên; không thấy thì 404. */
    private Order load(UUID actorId, UUID orderId) {
        var scope = scopes.resolve(actorId, RoleName.DISPATCHER);
        return orders.findOne(OrderSpecs.inScope(scope).and(OrderSpecs.hasId(orderId)))
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    /** Bước chung duyệt/từ chối: chốt cặp trạm (khi duyệt), chuyển trạng thái, ghi audit và phát sự kiện sau commit. */
    private OrderDetail review(UUID actorId, UUID orderId, long version, OrderAction action, String reason,
                               UUID pickupStationId, UUID dropoffStationId) {
        var order = load(actorId, orderId);
        if (action == OrderAction.APPROVE) {
            if (order.getVersion() != version) throw new ApiException(ErrorCode.VERSION_CONFLICT);
            chooseStations(order, pickupStationId, dropoffStationId);
        }
        var result = transitions.transition(order, new TransitionCommand(
                action, actorId, RoleName.DISPATCHER, version, reason, null, null));
        // transition() đã flush cả order và history; không tự đổi status tại đây.
        var entries = history.findByOrderIdOrderByOrderVersionAsc(orderId);
        OrderStatusHistory entry = entries.stream()
                .filter(h -> h.getOrderVersion() == order.getVersion()).findFirst().orElseThrow();
        events.afterCommit(new OrderReviewedEvent(entry.getId(), orderId, order.getCustomerId(),
                order.getPickupStationId(), order.getDropoffStationId(), order.getVersion(),
                entry.getFromStatus(), entry.getToStatus(), action, result.event(),
                actorId, RoleName.DISPATCHER, entry.getReason(), entry.getOccurredAt()));
        return OrderDetail.from(order, packages.findByOrderId(orderId).orElse(null),
                entries.stream().map(StatusHistoryView::from).toList());
    }

    /** Chốt trạm trước khi duyệt: điều phối viên chọn lại thì kiểm tra, không thì dùng trạm gợi ý. */
    private void chooseStations(Order order, UUID pickup, UUID dropoff) {
        if ((pickup == null) != (dropoff == null)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Cần chọn cả trạm gửi và trạm nhận");
        }
        UUID p = pickup != null ? pickup :
                (order.getSuggestedPickupStationId() != null ? order.getSuggestedPickupStationId() : order.getPickupStationId());
        UUID d = dropoff != null ? dropoff :
                (order.getSuggestedDropoffStationId() != null ? order.getSuggestedDropoffStationId() : order.getDropoffStationId());
        if (p == null || d == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Đơn chưa có trạm gửi/trạm nhận, hãy chọn trạm");
        }
        validateStations(p, d);
        PriceQuote next = reprice(order, p, d);
        if (next != null && next.totalFee() > order.getPrice().totalFee() && !acceptedByCustomer(order, p, d, next)) {
            throw new ApiException(ErrorCode.PRICE_CONFIRMATION_REQUIRED);
        }
        if (next != null) order.setPrice(next, clock.instant());
        order.assignStations(p, d, clock.instant());
    }

    /** Khách đã đồng ý đúng cặp trạm này và giá chốt không vượt số tiền khách đã đồng ý. */
    public static boolean acceptedByCustomer(Order order, UUID pickup, UUID dropoff, PriceQuote next) {
        PriceQuote agreed = order.getProposedPrice();
        return order.isProposedPriceAccepted() && agreed != null
                && pickup.equals(order.getProposedPickupStationId())
                && dropoff.equals(order.getProposedDropoffStationId())
                && next.totalFee() <= agreed.totalFee();
    }

    /** Tính lại giá theo cặp trạm mới; đơn cũ chưa có giá thì trả null. */
    private PriceQuote reprice(Order order, UUID pickup, UUID dropoff) {
        if (order.getPrice() == null || order.getPickup() == null) return null; // đơn cũ không có giá
        return pricing.reprice(order.getPrice(), order.getPickup().getLatitude(),
                order.getPickup().getLongitude(), order.getRecipient().getLatitude(),
                order.getRecipient().getLongitude(), pickup, dropoff);
    }

    /** Kiểm tra cặp trạm: đủ hai trạm, khác nhau, và cả hai đang hoạt động. */
    private void validateStations(UUID p, UUID d) {
        if (p == null || d == null) throw new ApiException(ErrorCode.VALIDATION_ERROR, "Cần chọn cả hai trạm");
        if (p.equals(d)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Trạm gửi và trạm nhận phải khác nhau");
        }
        if (!stationDirectory.isActive(p)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Trạm gửi không tồn tại hoặc không hoạt động");
        }
        if (!stationDirectory.isActive(d)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Trạm nhận không tồn tại hoặc không hoạt động");
        }
        if (airspace != null) airspace.requireRouteAllowed(p, d); // phải còn đường bay né vùng cấm chấp nhận được
    }
}

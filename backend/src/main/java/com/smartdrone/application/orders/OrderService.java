package com.smartdrone.application.orders;

import java.time.Clock;
import java.util.Optional;                                                   
import java.util.UUID;

import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.addresses.AddressService;
import com.smartdrone.application.addresses.dto.AddressView;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.orders.dto.OrderCreation;                     
import com.smartdrone.application.orders.dto.OrderRequest;
import com.smartdrone.application.orders.dto.OrderView;
import com.smartdrone.application.packages.PackageService;
import com.smartdrone.application.packages.dto.PackageView;
import com.smartdrone.application.pricing.PriceQuote;
import com.smartdrone.application.pricing.PricingService;
import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.stations.StationSuggestionService;
import com.smartdrone.application.workflow.OrderTransitionService;
import com.smartdrone.application.workflow.TransitionCommand;
import com.smartdrone.domain.entity.IdempotencyRecord;                      
import com.smartdrone.domain.entity.Order;
import com.smartdrone.domain.entity.PickupSnapshot;
import com.smartdrone.domain.entity.RecipientSnapshot;
import com.smartdrone.domain.enums.OrderAction;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.IdempotencyRecordRepository;  
import com.smartdrone.infrastructure.persistence.OrderRepository;

@Service
public class OrderService {

    private final OrderRepository orders;
    private final AddressService addresses;
    private final PackageService packages;
    private final StationSuggestionService suggestions;
    private final OrderTransitionService transitions;
    private final IdempotencyRecordRepository idempotency;                      
    private final Clock clock;
    private final PricingService pricing;
    private final AuditService audit;

    public OrderService(OrderRepository orders, AddressService addresses, PackageService packages,
                        StationSuggestionService suggestions, OrderTransitionService transitions,
                        IdempotencyRecordRepository idempotency,           
                        Clock clock, PricingService pricing, AuditService audit) {
        this.orders = orders;
        this.addresses = addresses;
        this.packages = packages;
        this.suggestions = suggestions;
        this.transitions = transitions;
        this.idempotency = idempotency;                                       
        this.clock = clock;
        this.pricing = pricing;
        this.audit = audit;
    }

    // ================= TẠO ĐƠN =================

    /** Tạo đơn không cần Idempotency-Key (giữ lại cho test và nơi gọi nội bộ). */
    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional
    public OrderView create(UUID customerId, OrderRequest request) {
        return doCreate(customerId, request);                                
    }

    // phần thân của create được tách ra đây để create và createIdempotent dùng chung
    private OrderView doCreate(UUID customerId, OrderRequest request) {
        Prepared p = prepare(customerId, request);

        // Chỉ lưu gợi ý; trạm chính thức được điều phối xác nhận khi duyệt.
        Order order = Order.pending(customerId, p.route().pickupStationId(),
                p.route().dropoffStationId(), p.pickup(), p.recipient(), clock.instant());
        order.setPrice(price(p, request), clock.instant());
        order = orders.saveAndFlush(order);
        PackageView pkg = packages.create(customerId, order.getId(), request.packageInfo());
        transitions.recordCreation(order, customerId, RoleName.CUSTOMER);

        return OrderView.from(order, pkg);
    }

    // tạo đơn có Idempotency-Key
    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional
    public OrderCreation createIdempotent(UUID customerId, String key, OrderRequest request) {
        String hash = OrderRequestFingerprint.of(request);

        // 1. Key này đã dùng rồi? Nếu có thì trả lại đơn cũ (hoặc báo 409 nếu nội dung khác)
        Optional<OrderCreation> replay = findReplay(customerId, key, hash);
        if (replay.isPresent()) return replay.get();

        // 2. Chưa dùng: "chiếm" key trước khi làm việc nặng
        IdempotencyRecord claim = idempotency.saveAndFlush(
                new IdempotencyRecord(customerId, key, hash, clock.instant()));

        // 3. Tạo đơn, rồi ghi lại "key này ứng với đơn nào"
        OrderView created = doCreate(customerId, request);
        claim.complete(created.id());
        return new OrderCreation(created, false);
    }

    // dùng khi hai request cùng key chạy song song, bên thua đọc lại kết quả bên thắng
    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional(readOnly = true)
    public Optional<OrderCreation> replay(UUID customerId, String key, OrderRequest request) {
        return findReplay(customerId, key, OrderRequestFingerprint.of(request));
    }

    
    private Optional<OrderCreation> findReplay(UUID customerId, String key, String hash) {
        return idempotency.findByUserIdAndIdemKey(customerId, key).map(record -> {
            if (!record.getRequestHash().equals(hash)) {
                throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);     // cùng key, khác nội dung
            }
            Order order = load(customerId, record.getOrderId());                // vẫn phải là chủ đơn, không thì 404
            return new OrderCreation(view(order), true);
        });
    }

    // ================= XEM / SỬA / HỦY  =================

    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional(readOnly = true)
    public OrderView getOwn(UUID customerId, UUID orderId) {
        return view(load(customerId, orderId));
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional
    public OrderView update(UUID customerId, UUID orderId, long expectedVersion, OrderRequest request) {
        Order order = load(customerId, orderId);
        if (order.getVersion() != expectedVersion) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Chỉ sửa được đơn đang chờ duyệt (hiện là " + order.getStatus() + ")");
        }

        Prepared p = prepare(customerId, request);
        order.updateDetails(p.route().pickupStationId(), p.route().dropoffStationId(),
                p.pickup(), p.recipient(), clock.instant());
        order.setPrice(price(p, request), clock.instant());
        flushOrder(order);

        PackageView pkg = packages.replace(customerId, order.getId(), request.packageInfo());
        return OrderView.from(order, pkg);
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional
    public OrderView cancel(UUID customerId, UUID orderId, long expectedVersion) {
        Order order = load(customerId, orderId);
        transitions.transition(order, new TransitionCommand(
                OrderAction.CANCEL, customerId, RoleName.CUSTOMER, expectedVersion, null, null, null));
        return view(order);
    }

    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional
    public OrderView acceptPrice(UUID customerId, UUID orderId, long expectedVersion) {
        Order order = load(customerId, orderId);
        if (order.getVersion() != expectedVersion) throw new ApiException(ErrorCode.VERSION_CONFLICT);
        if (order.getStatus() != OrderStatus.PENDING || order.getProposedPrice() == null)
            throw new ApiException(ErrorCode.INVALID_STATE_TRANSITION);
        order.acceptProposedPrice(clock.instant());
        orders.saveAndFlush(order);
        audit.record(customerId, "ORDER_PRICE_ACCEPTED", "ORDER", orderId.toString(),
                "proposed=" + order.getProposedPrice().totalFee());
        return view(order);
    }

    // ================= HÀM PHỤ  =================

    private Order load(UUID customerId, UUID orderId) {
        return orders.findByIdAndCustomerId(orderId, customerId)
                .orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private OrderView view(Order order) {
        return OrderView.from(order, packages.findByOrderId(order.getId()).orElse(null));
    }

    private record Prepared(PickupSnapshot pickup, RecipientSnapshot recipient,
                            StationSuggestionService.Route route) { }

    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional(readOnly = true)
    public PriceQuote preview(UUID customerId, OrderRequest request) {
        return price(prepare(customerId, request), request);
    }

    private PriceQuote price(Prepared p, OrderRequest request) {
        return pricing.quote(p.pickup().getLatitude(), p.pickup().getLongitude(),
                p.recipient().getLatitude(), p.recipient().getLongitude(),
                p.route().pickupStationId(), p.route().dropoffStationId(), request.packageInfo());
    }

    private Prepared prepare(UUID customerId, OrderRequest request) {
        packages.validate(request.packageInfo());
        AddressView from = addresses.snapshotForOrder(customerId, request.pickupAddressId());
        AddressView to = addresses.snapshotForOrder(customerId, request.recipientAddressId());
        var route = suggestions.suggestRoute(from.latitude(), from.longitude(), to.latitude(), to.longitude());
        return new Prepared(
                new PickupSnapshot(from.recipientName(), from.phone(), from.addressLine(),
                        from.latitude(), from.longitude()),
                new RecipientSnapshot(to.recipientName(), to.phone(), to.addressLine(),
                        to.latitude(), to.longitude()),
                route);
    }

    private void flushOrder(Order order) {
        try {
            orders.saveAndFlush(order);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
    }
}

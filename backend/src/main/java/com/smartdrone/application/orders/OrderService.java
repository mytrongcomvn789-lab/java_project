package com.smartdrone.application.orders;

import java.time.Clock;
import java.util.Optional;                                                   
import java.util.UUID;

import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.addresses.AddressService;
import com.smartdrone.application.addresses.Geocoder;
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
    private Geocoder geocoder; // chỉ cần khi khách nhập địa chỉ người nhận trực tiếp

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setGeocoder(Geocoder geocoder) { this.geocoder = geocoder; }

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
        order.choosePickupMethod(request.pickupMethod(), clock.instant());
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

    
    /** Tìm đơn đã tạo với cùng Idempotency-Key: khác nội dung thì 409, cùng nội dung thì trả lại đơn cũ. */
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

    /** Khách sửa đơn khi còn chờ duyệt: kiểm tra phiên bản, tính lại trạm gợi ý, gói hàng và giá. */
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
        order.choosePickupMethod(request.pickupMethod(), clock.instant());
        flushOrder(order);

        PackageView pkg = packages.replace(customerId, order.getId(), request.packageInfo());
        return OrderView.from(order, pkg);
    }

    /** Khách hủy đơn của mình qua state machine (chỉ khi còn PENDING). */
    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional
    public OrderView cancel(UUID customerId, UUID orderId, long expectedVersion) {
        Order order = load(customerId, orderId);
        transitions.transition(order, new TransitionCommand(
                OrderAction.CANCEL, customerId, RoleName.CUSTOMER, expectedVersion, null, null, null));
        return view(order);
    }

    /** Khách đồng ý giá mới do điều phối đề xuất, ghi audit. */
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

    /** Dựng dữ liệu trả về của đơn kèm gói hàng. */
    private OrderView view(Order order) {
        return OrderView.from(order, packages.findByOrderId(order.getId()).orElse(null));
    }

    private record Prepared(PickupSnapshot pickup, RecipientSnapshot recipient,
                            StationSuggestionService.Route route) { }

    /** Báo giá cho nội dung đơn trước khi tạo, không lưu gì. */
    @PreAuthorize("hasRole('CUSTOMER')")
    @Transactional(readOnly = true)
    public PriceQuote preview(UUID customerId, OrderRequest request) {
        return price(prepare(customerId, request), request);
    }

    /** Tính giá từ tọa độ lấy hàng, nơi nhận, cặp trạm gợi ý và thông tin kiện. */
    private PriceQuote price(Prepared p, OrderRequest request) {
        return pricing.quote(p.pickup().getLatitude(), p.pickup().getLongitude(),
                p.recipient().getLatitude(), p.recipient().getLongitude(),
                p.route().pickupStationId(), p.route().dropoffStationId(), request.packageInfo());
    }

    /** Chuẩn bị dữ liệu tạo/sửa đơn: kiểm tra kiện, chụp lại hai địa chỉ và chọn cặp trạm gợi ý gần nhất. */
    private Prepared prepare(UUID customerId, OrderRequest request) {
        packages.validate(request.packageInfo());
        AddressView from = addresses.snapshotForOrder(customerId, request.pickupAddressId());
        AddressView to = recipientOf(customerId, request);
        // Khách tự mang kiện tới trạm đã chọn: dùng trạm đó; ngược lại hệ thống chọn trạm gần nhất.
        boolean homePickup = request.pickupMethod() == com.smartdrone.domain.enums.PickupMethod.HOME_PICKUP;
        if (homePickup && request.dropOffStationId() != null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Chỉ chọn trạm khi bạn tự mang kiện tới trạm");
        }
        var route = request.dropOffStationId() != null
                ? suggestions.routeFromChosenStation(request.dropOffStationId(), to.latitude(), to.longitude())
                : suggestions.suggestRoute(from.latitude(), from.longitude(), to.latitude(), to.longitude());
        return new Prepared(
                new PickupSnapshot(from.recipientName(), from.phone(), from.addressLine(),
                        from.latitude(), from.longitude()),
                new RecipientSnapshot(to.recipientName(), to.phone(), to.addressLine(),
                        to.latitude(), to.longitude()),
                route);
    }

    /** Người nhận từ sổ địa chỉ, hoặc nhập trực tiếp (server tự tìm tọa độ nếu client chưa gửi). */
    private AddressView recipientOf(UUID customerId, OrderRequest request) {
        boolean fromBook = request.recipientAddressId() != null;
        boolean typed = request.recipient() != null;
        if (fromBook == typed) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "Cần chọn địa chỉ giao hàng từ sổ hoặc nhập trực tiếp (chỉ một trong hai)");
        }
        if (fromBook) return addresses.snapshotForOrder(customerId, request.recipientAddressId());
        var r = request.recipient();
        double lat, lng;
        if (r.latitude() != null) {
            lat = r.latitude(); lng = r.longitude();
        } else {
            var point = geocoder.geocode(r.addressLine());
            lat = point.latitude(); lng = point.longitude();
        }
        return new AddressView(null, null, r.name(), r.phone(), r.addressLine(), lat, lng);
    }

    /** Ghi đơn xuống DB ngay; xung đột phiên bản thì trả 412 VERSION_CONFLICT. */
    private void flushOrder(Order order) {
        try {
            orders.saveAndFlush(order);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new ApiException(ErrorCode.VERSION_CONFLICT);
        }
    }
}

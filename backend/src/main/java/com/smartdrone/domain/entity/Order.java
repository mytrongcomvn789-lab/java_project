package com.smartdrone.domain.entity;

import java.time.Instant;
import java.util.UUID;

import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.application.pricing.PriceQuote;
import com.smartdrone.domain.workflow.StatefulOrder;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

// Tên bảng là "orders" vì ORDER là từ khóa của SQL.
@Entity
@Table(name = "orders", indexes = {
        @Index(name = "ix_orders_customer_created", columnList = "customer_id, created_at"),
        @Index(name = "ix_orders_status", columnList = "status"),
        @Index(name = "ix_orders_pickup_created", columnList = "pickup_station_id, created_at"),
        @Index(name = "ix_orders_dropoff_created", columnList = "dropoff_station_id, created_at")})
public class Order implements StatefulOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // Hibernate tự tăng mỗi lần đơn được ghi lại: nền của ETag/If-Match.
    @Version
    private long version;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    // Giữ stationId dưới dạng UUID để đơn cũ tiếp tục tham chiếu trạm sau khi trạm ngừng hoạt động.
    @Column(name = "pickup_station_id")
    private UUID pickupStationId;

    @Column(name = "dropoff_station_id")
    private UUID dropoffStationId;

    @Column(name = "suggested_pickup_station_id")
    private UUID suggestedPickupStationId;

    @Column(name = "suggested_dropoff_station_id")
    private UUID suggestedDropoffStationId;

    @Column(name = "price_tier", length = 12) private String priceTier;
    @Column(name = "price_distance_km") private Double priceDistanceKm;
    @Column(name = "price_base_fee") private Long priceBaseFee;
    @Column(name = "price_category_fee") private Long priceCategoryFee;
    @Column(name = "price_distance_fee") private Long priceDistanceFee;
    @Column(name = "price_total_fee") private Long priceTotalFee;
    @Column(name = "price_per_km_fee") private Long pricePerKmFee;
    @Column(name = "price_policy_revision") private Long pricePolicyRevision;
    @Column(name = "price_approximate") private Boolean priceApproximate;
    @Column(name = "proposed_pickup_station_id") private UUID proposedPickupStationId;
    @Column(name = "proposed_dropoff_station_id") private UUID proposedDropoffStationId;
    @Column(name = "proposed_distance_km") private Double proposedDistanceKm;
    @Column(name = "proposed_distance_fee") private Long proposedDistanceFee;
    @Column(name = "proposed_total_fee") private Long proposedTotalFee;
    @Column(name = "proposed_price_approximate") private Boolean proposedPriceApproximate;
    @Column(name = "proposed_price_accepted") private boolean proposedPriceAccepted;

    @Embedded
    private RecipientSnapshot recipient;

    // Cách kiện tới trạm gửi. Null ở đơn tạo trước khi có lựa chọn này: coi như khách tự mang tới.
    @Enumerated(EnumType.STRING)
    @Column(name = "pickup_method", length = 20)
    private com.smartdrone.domain.enums.PickupMethod pickupMethod;

    // Nơi lấy hàng (nhà khách). Null với đơn cũ.
    @Embedded
    private PickupSnapshot pickup;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Order() { }

    /** Tạo đơn đã có sẵn trạm chính thức, không có địa chỉ lấy hàng (dùng cho dữ liệu/test cũ). */
    public Order(UUID customerId, UUID pickupStationId, UUID dropoffStationId,
                 RecipientSnapshot recipient, Instant now) {
        this(customerId, pickupStationId, dropoffStationId, null, recipient, now);
    }

    /** Constructor tương thích dữ liệu/test cũ đã có trạm chính thức. */
    public Order(UUID customerId, UUID pickupStationId, UUID dropoffStationId,
                 PickupSnapshot pickup, RecipientSnapshot recipient, Instant now) {
        this.customerId = customerId;
        this.pickup = pickup;
        this.pickupStationId = pickupStationId;
        this.dropoffStationId = dropoffStationId;
        this.suggestedPickupStationId = pickupStationId;
        this.suggestedDropoffStationId = dropoffStationId;
        this.recipient = recipient;
        this.status = OrderStatus.PENDING; // đơn mới luôn bắt đầu ở PENDING
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Đơn mới: chỉ lưu gợi ý; trạm chính thức được gán lúc duyệt. */
    public static Order pending(UUID customerId, UUID suggestedPickupStationId,
                                UUID suggestedDropoffStationId, PickupSnapshot pickup,
                                RecipientSnapshot recipient, Instant now) {
        Order order = new Order(customerId, suggestedPickupStationId,
                suggestedDropoffStationId, pickup, recipient, now);
        order.pickupStationId = null;
        order.dropoffStationId = null;
        return order;
    }

    /** Sửa nội dung đơn (chỉ làm khi PENDING, service kiểm tra). Luôn cập nhật updatedAt để version tăng. */
    public void updateDetails(UUID pickupStationId, UUID dropoffStationId,
                              PickupSnapshot pickup, RecipientSnapshot recipient, Instant now) {
        this.suggestedPickupStationId = pickupStationId;
        this.suggestedDropoffStationId = dropoffStationId;
        this.pickup = pickup;
        this.recipient = recipient;
        this.updatedAt = now;
        clearProposal();
    }

    /** Lưu báo giá vào đơn và xóa mọi đề xuất giá cũ. */
    public void setPrice(PriceQuote quote, Instant now) {
        if (quote == null) return;
        priceTier = quote.tier(); priceDistanceKm = quote.distanceKm();
        priceBaseFee = quote.baseFee(); priceCategoryFee = quote.categoryFee();
        priceDistanceFee = quote.distanceFee(); priceTotalFee = quote.totalFee();
        pricePerKmFee = quote.perKmFee(); pricePolicyRevision = quote.policyRevision();
        priceApproximate = quote.approximate(); updatedAt = now;
        clearProposal();
    }

    /** Báo giá đang áp dụng của đơn; đơn cũ chưa có giá thì null. */
    public PriceQuote getPrice() {
        if (priceTotalFee == null) return null;
        return new PriceQuote(priceTier, priceDistanceKm, priceBaseFee, priceCategoryFee,
                priceDistanceFee, priceTotalFee, pricePerKmFee, pricePolicyRevision,
                Boolean.TRUE.equals(priceApproximate));
    }

    /** Giá mới do điều phối đề xuất (khi đổi trạm); không có đề xuất thì null. */
    public PriceQuote getProposedPrice() {
        if (proposedTotalFee == null || getPrice() == null) return null;
        return new PriceQuote(priceTier, proposedDistanceKm, priceBaseFee, priceCategoryFee,
                proposedDistanceFee, proposedTotalFee, pricePerKmFee, pricePolicyRevision,
                Boolean.TRUE.equals(proposedPriceApproximate));
    }

    /** Ghi đề xuất giá mới theo cặp trạm khác; khách cần đồng ý lại. */
    public void proposePrice(UUID pickup, UUID dropoff, PriceQuote quote, Instant now) {
        proposedPickupStationId = pickup; proposedDropoffStationId = dropoff;
        proposedDistanceKm = quote.distanceKm(); proposedDistanceFee = quote.distanceFee();
        proposedTotalFee = quote.totalFee(); proposedPriceApproximate = quote.approximate();
        proposedPriceAccepted = false; updatedAt = now;
    }

    /** Ghi nhận khách đã đồng ý giá đề xuất. */
    public void acceptProposedPrice(Instant now) {
        proposedPriceAccepted = true; updatedAt = now;
    }

    /** Xóa đề xuất giá và cặp trạm đề xuất. */
    public void clearProposal() {
        proposedPickupStationId = null; proposedDropoffStationId = null;
        proposedDistanceKm = null; proposedDistanceFee = null;
        proposedTotalFee = null; proposedPriceApproximate = null; proposedPriceAccepted = false;
    }

    /** Điều phối viên chọn lại trạm khi duyệt (service đã kiểm tra trạm hợp lệ). */
    public void assignStations(UUID pickupStationId, UUID dropoffStationId, Instant now) {
        this.pickupStationId = pickupStationId;
        this.dropoffStationId = dropoffStationId;
        this.updatedAt = now;
    }

    /** Chỉ OrderTransitionService được gọi hàm này; không nơi nào khác được đổi trạng thái. */
    @Override
    public void changeStatus(OrderStatus newStatus) {
        this.status = newStatus;
        this.updatedAt = Instant.now();
    }

    @Override public UUID getId() { return id; }
    @Override public long getVersion() { return version; }
    @Override public OrderStatus getStatus() { return status; }
    public UUID getCustomerId() { return customerId; }
    public UUID getPickupStationId() { return pickupStationId; }
    public UUID getDropoffStationId() { return dropoffStationId; }
    public UUID getSuggestedPickupStationId() { return suggestedPickupStationId; }
    public UUID getSuggestedDropoffStationId() { return suggestedDropoffStationId; }
    public RecipientSnapshot getRecipient() { return recipient; }
    public PickupSnapshot getPickup() { return pickup; }
    /** Cách kiện tới trạm gửi; đơn cũ chưa có thì là khách tự mang tới. */
    public com.smartdrone.domain.enums.PickupMethod getPickupMethod() {
        return pickupMethod == null ? com.smartdrone.domain.enums.PickupMethod.DROP_OFF : pickupMethod;
    }

    /** Đổi cách kiện tới trạm gửi (khi tạo hoặc sửa đơn còn chờ duyệt). */
    public void choosePickupMethod(com.smartdrone.domain.enums.PickupMethod method, Instant now) {
        this.pickupMethod = method == null ? com.smartdrone.domain.enums.PickupMethod.DROP_OFF : method;
        this.updatedAt = now;
    }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getProposedPickupStationId() { return proposedPickupStationId; }
    public UUID getProposedDropoffStationId() { return proposedDropoffStationId; }
    public boolean isProposedPriceAccepted() { return proposedPriceAccepted; }
}

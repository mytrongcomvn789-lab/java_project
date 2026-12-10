/// Model cho luồng tạo/xem/hủy đơn của khách (task 6.2). Khớp DTO backend:
/// OrderSummary, OrderDetail, OrderRequest, AddressView, StationView, UploadTicketResponse.
/// Phần theo dõi realtime (6.3) nằm ở order_models.dart.
library;

import 'dart:math' as math;
import 'order_models.dart' show labelOfStatus;

DateTime? _time(Object? v) =>
    v is String ? DateTime.tryParse(v)?.toLocal() : null;

/// Chỉ đơn PENDING mới được khách hủy (nguồn quyết định vẫn là server;
/// giá trị này chỉ để quyết định có HIỆN nút hay không).
bool canCancelStatus(String status) => status == 'PENDING';

class OrderSummary {
  const OrderSummary(
      {required this.id,
      required this.status,
      required this.statusLabel,
      required this.pickupStationId,
      required this.dropoffStationId,
      required this.recipientName,
      required this.recipientAddressLine,
      this.packageDescription,
      this.packageWeightGrams,
      this.createdAt,
      this.updatedAt});
  final String id, status, statusLabel;
  final String pickupStationId, dropoffStationId;
  final String recipientName, recipientAddressLine;
  final String? packageDescription;
  final int? packageWeightGrams;
  final DateTime? createdAt, updatedAt;

  String get shortCode =>
      id.length >= 8 ? id.substring(0, 8).toUpperCase() : id;

  factory OrderSummary.fromJson(Map<String, dynamic> json) => OrderSummary(
      id: json['id'] as String,
      status: json['status'] as String,
      statusLabel: json['statusLabel'] as String? ??
          labelOfStatus(json['status'] as String),
      pickupStationId: json['pickupStationId'] as String? ?? '',
      dropoffStationId: json['dropoffStationId'] as String? ?? '',
      recipientName: json['recipientName'] as String? ?? '',
      recipientAddressLine: json['recipientAddressLine'] as String? ?? '',
      packageDescription: json['packageDescription'] as String?,
      packageWeightGrams: (json['packageWeightGrams'] as num?)?.toInt(),
      createdAt: _time(json['createdAt']),
      updatedAt: _time(json['updatedAt']));
}

class OrderPage {
  const OrderPage(
      {required this.items,
      required this.page,
      required this.pageSize,
      required this.total});
  final List<OrderSummary> items;
  final int page, pageSize, total;

  /// Còn trang sau hay không (dựa vào tổng số, không đoán theo độ dài trang).
  bool get hasMore => page * pageSize < total;

  factory OrderPage.fromJson(Map<String, dynamic> json) => OrderPage(
          items: [
            for (final e in (json['items'] as List<dynamic>? ?? const []))
              OrderSummary.fromJson(e as Map<String, dynamic>)
          ],
          page: (json['page'] as num?)?.toInt() ?? 1,
          pageSize: (json['pageSize'] as num?)?.toInt() ?? 0,
          total: (json['total'] as num?)?.toInt() ?? 0);
}

class OrderRecipient {
  const OrderRecipient(
      {required this.name,
      required this.phone,
      required this.addressLine,
      required this.latitude,
      required this.longitude});
  final String name, phone, addressLine;
  final double latitude, longitude;

  factory OrderRecipient.fromJson(Map<String, dynamic> json) => OrderRecipient(
      name: json['name'] as String? ?? '',
      phone: json['phone'] as String? ?? '',
      addressLine: json['addressLine'] as String? ?? '',
      latitude: (json['latitude'] as num?)?.toDouble() ?? 0,
      longitude: (json['longitude'] as num?)?.toDouble() ?? 0);
}

class PackageInfo {
  const PackageInfo(
      {required this.description,
      required this.weightGrams,
      required this.lengthCm,
      required this.widthCm,
      required this.heightCm,
      required this.photoFileIds});
  final String description;
  final int weightGrams;
  final double lengthCm, widthCm, heightCm;
  final List<String> photoFileIds;

  factory PackageInfo.fromJson(Map<String, dynamic> json) => PackageInfo(
          description: json['description'] as String? ?? '',
          weightGrams: (json['weightGrams'] as num?)?.toInt() ?? 0,
          lengthCm: (json['lengthCm'] as num?)?.toDouble() ?? 0,
          widthCm: (json['widthCm'] as num?)?.toDouble() ?? 0,
          heightCm: (json['heightCm'] as num?)?.toDouble() ?? 0,
          photoFileIds: [
            for (final e
                in (json['photoFileIds'] as List<dynamic>? ?? const []))
              e as String
          ]);
}

class OrderHistoryEntry {
  const OrderHistoryEntry(
      {required this.eventId,
      required this.orderVersion,
      required this.toStatus,
      this.fromStatus,
      this.reason,
      this.occurredAt});
  final String eventId, toStatus;
  final String? fromStatus, reason;
  final int orderVersion;
  final DateTime? occurredAt;

  String get toLabel => labelOfStatus(toStatus);

  factory OrderHistoryEntry.fromJson(Map<String, dynamic> json) =>
      OrderHistoryEntry(
          eventId: json['eventId'] as String,
          orderVersion: (json['orderVersion'] as num?)?.toInt() ?? 0,
          fromStatus: json['fromStatus'] as String?,
          toStatus: json['toStatus'] as String,
          reason: json['reason'] as String?,
          occurredAt: _time(json['occurredAt']));
}

/// Cỡ kiện có sẵn, khớp web (cm). Khối lượng tối đa khớp backend.
const packageSizes = <({String code, String label, int length, int width, int height})>[
  (code: 'S', label: 'Nhỏ', length: 25, width: 20, height: 10),
  (code: 'M', label: 'Vừa', length: 35, width: 25, height: 15),
  (code: 'L', label: 'Lớn', length: 50, width: 40, height: 30),
];
const maxWeightKg = 5.0;

/// Trạm đang hoạt động và có tọa độ, gần điểm cho trước nhất lên đầu (đường chim bay).
List<({Station station, double km})> stationsNear(
    List<Station> stations, double latitude, double longitude) {
  const r = math.pi / 180;
  double distance(Station s) {
    final h = math.pow(math.sin((s.latitude - latitude) * r / 2), 2) +
        math.cos(latitude * r) *
            math.cos(s.latitude * r) *
            math.pow(math.sin((s.longitude - longitude) * r / 2), 2);
    return 12742 * math.asin(math.min(1, math.sqrt(h)));
  }

  return [
    for (final s in stations)
      if (s.isActive && (s.latitude != 0 || s.longitude != 0))
        (station: s, km: distance(s))
  ]..sort((a, b) => a.km.compareTo(b.km));
}

/// Cách kiện tới trạm gửi (PickupMethod của backend), cùng nhãn với web.
const pickupMethods = <String, String>{
  'DROP_OFF': 'Tự mang đến trạm',
  'HOME_PICKUP': 'Nhân viên đến lấy',
};
String pickupMethodLabel(String method) =>
    pickupMethods[method] ?? pickupMethods['DROP_OFF']!;

/// Người nhận nhập trực tiếp (RecipientInput). Không gửi tọa độ: server tự tìm từ địa chỉ.
class DirectRecipient {
  const DirectRecipient(
      {required this.name, required this.phone, required this.addressLine});
  final String name, phone, addressLine;
  Map<String, dynamic> toJson() =>
      {'name': name, 'phone': phone, 'addressLine': addressLine};
}

/// Chi tiết đơn + `version` (cũng là ETag) dùng cho `If-Match` khi hủy.
class OrderDetail {
  const OrderDetail(
      {required this.id,
      required this.version,
      required this.status,
      required this.statusLabel,
      required this.pickupStationId,
      required this.dropoffStationId,
      required this.recipient,
      required this.package,
      required this.history,
      this.pickup,
      this.price,
      this.proposedPrice,
      this.proposedPriceAccepted = false,
      this.proposedPickupStationId,
      this.proposedDropoffStationId,
      this.pickupMethod = 'DROP_OFF',
      this.suggestedPickupStationId,
      this.createdAt,
      this.updatedAt});
  final String id, status, statusLabel;
  final String pickupStationId, dropoffStationId;
  final int version;
  final OrderRecipient recipient;
  final OrderRecipient? pickup;
  final PriceQuote? price, proposedPrice;
  final bool proposedPriceAccepted;
  final String? proposedPickupStationId, proposedDropoffStationId;
  final String pickupMethod;

  /// Trạm gửi gợi ý của đơn chờ duyệt (trạm khách chọn mang tới, hoặc trạm gần nhất).
  final String? suggestedPickupStationId;
  final PackageInfo package;
  final List<OrderHistoryEntry> history;
  final DateTime? createdAt, updatedAt;

  String get shortCode =>
      id.length >= 8 ? id.substring(0, 8).toUpperCase() : id;
  bool get canCancel => canCancelStatus(status);

  /// Dùng khi hủy xong: server trả OrderView (không có history) nên giữ
  /// lịch sử cũ và cập nhật trạng thái/phiên bản.
  OrderDetail withView(OrderDetail view) => OrderDetail(
      id: view.id,
      version: view.version,
      status: view.status,
      statusLabel: view.statusLabel,
      pickupStationId: view.pickupStationId,
      dropoffStationId: view.dropoffStationId,
      recipient: view.recipient,
      pickup: view.pickup,
      price: view.price,
      proposedPrice: view.proposedPrice,
      proposedPriceAccepted: view.proposedPriceAccepted,
      proposedPickupStationId: view.proposedPickupStationId,
      proposedDropoffStationId: view.proposedDropoffStationId,
      pickupMethod: view.pickupMethod,
      suggestedPickupStationId: view.suggestedPickupStationId,
      package: view.package,
      history: history,
      createdAt: view.createdAt,
      updatedAt: view.updatedAt);

  factory OrderDetail.fromJson(Map<String, dynamic> json) => OrderDetail(
      id: json['id'] as String,
      version: (json['version'] as num).toInt(),
      status: json['status'] as String,
      statusLabel: json['statusLabel'] as String? ??
          labelOfStatus(json['status'] as String),
      pickupStationId: json['pickupStationId'] as String? ?? '',
      dropoffStationId: json['dropoffStationId'] as String? ?? '',
      recipient:
          OrderRecipient.fromJson(json['recipient'] as Map<String, dynamic>),
      pickup: json['pickup'] is Map<String, dynamic>
          ? OrderRecipient.fromJson(json['pickup'] as Map<String, dynamic>)
          : null,
      price: json['price'] is Map<String, dynamic>
          ? PriceQuote.fromJson(json['price'] as Map<String, dynamic>)
          : null,
      proposedPrice: json['proposedPrice'] is Map<String, dynamic>
          ? PriceQuote.fromJson(json['proposedPrice'] as Map<String, dynamic>)
          : null,
      proposedPriceAccepted: json['proposedPriceAccepted'] == true,
      proposedPickupStationId: json['proposedPickupStationId'] as String?,
      proposedDropoffStationId: json['proposedDropoffStationId'] as String?,
      pickupMethod: json['pickupMethod'] as String? ?? 'DROP_OFF',
      suggestedPickupStationId: json['suggestedPickupStationId'] as String?,
      package: PackageInfo.fromJson(json['package'] as Map<String, dynamic>),
      history: [
        for (final e in (json['history'] as List<dynamic>? ?? const []))
          OrderHistoryEntry.fromJson(e as Map<String, dynamic>)
      ],
      createdAt: _time(json['createdAt']),
      updatedAt: _time(json['updatedAt']));
}

/// Số tiền VND có dấu chấm ngăn cách hàng nghìn, ví dụ 25.000 đ.
String formatVnd(int amount) =>
    '${amount.toString().replaceAllMapped(RegExp(r'(\d)(?=(\d{3})+(?!\d))'), (m) => '${m[1]}.')} đ';

class PriceQuote {
  const PriceQuote(
      {required this.tier,
      required this.distanceKm,
      this.pickupStationName,
      this.dropoffStationName,
      required this.baseFee,
      required this.categoryFee,
      required this.distanceFee,
      required this.totalFee,
      required this.approximate});
  final String tier;
  final double distanceKm;
  final String? pickupStationName, dropoffStationName;
  final int baseFee, categoryFee, distanceFee, totalFee;
  final bool approximate;
  String get tierLabel => switch (tier) {
        'SMALL' => 'Hàng nhỏ',
        'MEDIUM' => 'Hàng trung',
        _ => 'Hàng cồng kềnh'
      };
  String get totalLabel => formatVnd(totalFee);
  factory PriceQuote.fromJson(Map<String, dynamic> json) => PriceQuote(
      tier: json['tier'] as String? ?? 'SMALL',
      distanceKm: (json['distanceKm'] as num?)?.toDouble() ?? 0,
      pickupStationName: json['pickupStationName'] as String?,
      dropoffStationName: json['dropoffStationName'] as String?,
      baseFee: (json['baseFee'] as num?)?.toInt() ?? 0,
      categoryFee: (json['categoryFee'] as num?)?.toInt() ?? 0,
      distanceFee: (json['distanceFee'] as num?)?.toInt() ?? 0,
      totalFee: (json['totalFee'] as num?)?.toInt() ?? 0,
      approximate: json['approximate'] == true);
}

class Address {
  const Address(
      {required this.id,
      required this.label,
      required this.recipientName,
      required this.phone,
      required this.addressLine,
      required this.latitude,
      required this.longitude});
  final String id, label, recipientName, phone, addressLine;
  final double latitude, longitude;

  factory Address.fromJson(Map<String, dynamic> json) => Address(
      id: json['id'] as String,
      label: json['label'] as String? ?? '',
      recipientName: json['recipientName'] as String? ?? '',
      phone: json['phone'] as String? ?? '',
      addressLine: json['addressLine'] as String? ?? '',
      latitude: (json['latitude'] as num?)?.toDouble() ?? 0,
      longitude: (json['longitude'] as num?)?.toDouble() ?? 0);
}

class AddressPage {
  const AddressPage(
      {required this.items,
      required this.page,
      required this.pageSize,
      required this.total});
  final List<Address> items;
  final int page, pageSize, total;
  bool get hasMore => page * pageSize < total;

  factory AddressPage.fromJson(Map<String, dynamic> json) => AddressPage(
          items: [
            for (final e in (json['items'] as List<dynamic>? ?? const []))
              Address.fromJson(e as Map<String, dynamic>)
          ],
          page: (json['page'] as num?)?.toInt() ?? 1,
          pageSize: (json['pageSize'] as num?)?.toInt() ?? 0,
          total: (json['total'] as num?)?.toInt() ?? 0);
}

/// Dữ liệu gửi lên khi thêm địa chỉ (AddressInput). Server kiểm tra lại mọi ràng buộc.
class AddressInput {
  const AddressInput(
      {required this.label,
      required this.recipientName,
      required this.phone,
      required this.addressLine});
  final String label, recipientName, phone, addressLine;

  // Không gửi tọa độ: server tự tìm vị trí từ addressLine.
  Map<String, dynamic> toJson() => {
        'label': label,
        'recipientName': recipientName,
        'phone': phone,
        'addressLine': addressLine,
      };
}

class Station {
  const Station(
      {required this.id,
      required this.name,
      required this.latitude,
      required this.longitude,
      required this.status,
      this.address});
  final String id, name, status;
  final double latitude, longitude;

  /// Địa chỉ dễ đọc của trạm; có thể trống với trạm tạo trước khi có cột này.
  final String? address;

  /// Chỉ trạm ACTIVE mới chọn làm trạm gửi/nhận được (server vẫn kiểm tra lại).
  bool get isActive => status == 'ACTIVE';

  factory Station.fromJson(Map<String, dynamic> json) => Station(
      id: json['id'] as String,
      name: json['name'] as String? ?? '',
      status: json['status'] as String? ?? '',
      address: json['address'] as String?,
      latitude: (json['latitude'] as num?)?.toDouble() ?? 0,
      longitude: (json['longitude'] as num?)?.toDouble() ?? 0);
}

/// Nội dung tạo đơn (OrderRequest). Không chứa trạng thái/chủ đơn: server từ chối trường thừa.
class CreateOrderInput {
  const CreateOrderInput(
      {required this.pickupAddressId,
      this.recipientAddressId,
      this.recipient,
      this.pickupMethod = 'DROP_OFF',
      this.dropOffStationId,
      required this.description,
      required this.weightGrams,
      required this.lengthCm,
      required this.widthCm,
      required this.heightCm,
      this.photoFileIds = const []});
  final String pickupAddressId;

  /// Đúng một trong hai: địa chỉ trong sổ hoặc [recipient] nhập trực tiếp.
  final String? recipientAddressId;
  final DirectRecipient? recipient;
  final String pickupMethod;

  /// Chỉ gửi khi khách tự mang tới trạm; bỏ trống thì server chọn trạm gần nhất.
  final String? dropOffStationId;
  final String description;
  final int weightGrams;
  final double lengthCm, widthCm, heightCm;
  final List<String> photoFileIds;

  Map<String, dynamic> toJson() => {
        'pickupAddressId': pickupAddressId,
        if (recipient == null) 'recipientAddressId': recipientAddressId,
        if (recipient != null) 'recipient': recipient!.toJson(),
        'pickupMethod': pickupMethod,
        if (pickupMethod == 'DROP_OFF' && dropOffStationId != null)
          'dropOffStationId': dropOffStationId,
        'package': {
          'description': description,
          'weightGrams': weightGrams,
          'lengthCm': lengthCm,
          'widthCm': widthCm,
          'heightCm': heightCm,
          'photoFileIds': photoFileIds,
        },
      };
}

/// Kết quả tạo đơn. [replayed] = true khi server trả lại đơn cũ của cùng
/// Idempotency-Key (không tạo thêm).
class CreatedOrder {
  const CreatedOrder(this.order, {required this.replayed});
  final OrderDetail order;
  final bool replayed;
}

/// Quyền tải ảnh lên có hạn do `POST /v1/files/upload-tickets` cấp.
class UploadTicket {
  const UploadTicket(
      {required this.fileId,
      required this.url,
      required this.method,
      required this.fileFieldName,
      required this.fields,
      required this.maxSizeBytes});
  final String fileId, url, method, fileFieldName;
  final Map<String, String> fields;
  final int maxSizeBytes;

  factory UploadTicket.fromJson(Map<String, dynamic> json) {
    final upload = json['upload'] as Map<String, dynamic>;
    return UploadTicket(
        fileId: json['fileId'] as String,
        url: upload['url'] as String,
        method: upload['method'] as String? ?? 'POST',
        fileFieldName: upload['fileFieldName'] as String? ?? 'file',
        fields: {
          for (final e
              in (upload['fields'] as Map<String, dynamic>? ?? const {})
                  .entries)
            e.key: '${e.value}'
        },
        maxSizeBytes: (json['maxSizeBytes'] as num?)?.toInt() ?? 0);
  }
}

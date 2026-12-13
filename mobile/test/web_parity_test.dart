import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:smartdrone_mobile/core/theme/app_theme.dart';
import 'package:smartdrone_mobile/features/airspace/airspace_api.dart';
import 'package:smartdrone_mobile/features/dispatcher/dispatcher_api.dart';
import 'package:smartdrone_mobile/features/manager/airspace_tab.dart';
import 'package:smartdrone_mobile/features/orders/customer_order_models.dart';
import 'package:smartdrone_mobile/features/orders/customer_orders_api.dart';
import 'package:smartdrone_mobile/features/orders/order_models.dart'
    show StationPoint;
import 'package:smartdrone_mobile/features/orders/report_issue_card.dart';
import 'package:smartdrone_mobile/features/orders/tracking_screen.dart';

import 'support/fakes.dart';

/// Các tính năng đồng bộ từ web: người nhận nhập trực tiếp, cách gửi kiện, tìm đơn, báo sự cố,
/// vùng cấm bay và đường bay vòng.
class _IssueApi extends CustomerOrdersApi {
  _IssueApi() : super(Dio());
  final reports = <(String, int, String)>[];
  @override
  Future<void> reportIssue(String id, int version, String note) async =>
      reports.add((id, version, note));
}

class _AirspaceApi extends AirspaceApi {
  _AirspaceApi() : super(Dio());
  final changes = <(String, bool, String?)>[];
  @override
  Future<List<Ward>> wards() async => const [
        Ward(code: '1', name: 'Phường Bến Thành', noFly: false),
        Ward(code: '2', name: 'Phường Tân Sơn Nhất', noFly: true),
      ];
  @override
  Future<void> setWard(String code,
          {required bool noFly, String? note}) async =>
      changes.add((code, noFly, note));
}

Widget _app(Widget home, List<Override> overrides) => ProviderScope(
    overrides: overrides,
    child: MaterialApp(theme: buildAppTheme(), home: Scaffold(body: home)));

void main() {
  test('đơn nhập người nhận trực tiếp: gửi recipient, không gửi mã sổ địa chỉ',
      () {
    const input = CreateOrderInput(
        pickupAddressId: 'a',
        recipient: DirectRecipient(
            name: 'Bình', phone: '0901234567', addressLine: '2 Hai Bà Trưng'),
        pickupMethod: 'HOME_PICKUP',
        dropOffStationId: 's1',
        description: 'x',
        weightGrams: 10,
        lengthCm: 1,
        widthCm: 2,
        heightCm: 3);
    final json = input.toJson();
    expect(json.containsKey('recipientAddressId'), isFalse);
    expect((json['recipient'] as Map)['name'], 'Bình');
    // Nhân viên tới lấy thì không có trạm khách tự mang tới.
    expect(json.containsKey('dropOffStationId'), isFalse);
  });

  test('trạm gần nhất đứng đầu, bỏ trạm không hoạt động', () {
    Station s(String id, double lat, [String status = 'ACTIVE']) => Station(
        id: id, name: id, latitude: lat, longitude: 106.7, status: status);
    final near = stationsNear(
        [s('xa', 10.9), s('gan', 10.78), s('hong', 10.77, 'MAINTENANCE')],
        10.77,
        106.7);
    expect([for (final n in near) n.station.id], ['gan', 'xa']);
  });

  test('điều phối tìm đơn: gửi q cùng trạng thái, "tất cả" thì bỏ status',
      () async {
    final adapter = FakeAdapter((_) =>
        jsonResponse({'items': [], 'page': 1, 'pageSize': 20, 'total': 0}));
    final api = DispatcherApi(Dio()..httpClientAdapter = adapter);
    await api.search(status: 'PENDING', query: 'Bình');
    await api.search(status: '', query: '0901');
    expect(adapter.requests.first.queryParameters['q'], 'Bình');
    expect(adapter.requests.first.queryParameters['status'], 'PENDING');
    expect(adapter.requests.last.queryParameters.containsKey('status'), isFalse);
  });

  testWidgets('báo sự cố: gửi loại và mô tả kèm phiên bản đang xem',
      (tester) async {
    final api = _IssueApi();
    var reloaded = 0;
    await tester.pumpWidget(_app(
        SingleChildScrollView(
            child: ReportIssueCard(
                orderId: 'o1', version: 7, onReported: () async => reloaded++)),
        [customerOrdersApiProvider.overrideWithValue(api)]));
    await tester.tap(find.byKey(const Key('issue-open')));
    await tester.pump();
    await tester.tap(find.text('Khác'));
    await tester.pump();
    await tester.ensureVisible(find.byKey(const Key('issue-send')));
    await tester.tap(find.byKey(const Key('issue-send')));
    await tester.pump();
    expect(find.text('Hãy mô tả sự cố.'), findsOneWidget);
    expect(api.reports, isEmpty);
    await tester.enterText(
        find.byKey(const Key('issue-detail')), 'Kiện bị ướt');
    await tester.ensureVisible(find.byKey(const Key('issue-send')));
    await tester.tap(find.byKey(const Key('issue-send')));
    await tester.pumpAndSettle();
    expect(api.reports.single, ('o1', 7, 'Khác. Kiện bị ướt'));
    expect(reloaded, 1);
  });

  testWidgets('vùng cấm bay: tìm không dấu, bật cấm bay có hỏi xác nhận',
      (tester) async {
    final api = _AirspaceApi();
    await tester.pumpWidget(_app(
        const AirspaceTab(), [airspaceApiProvider.overrideWithValue(api)]));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const Key('ward-search')), 'ben thanh');
    await tester.pump();
    expect(find.text('Phường Tân Sơn Nhất'), findsNothing);
    await tester.tap(find.byKey(const Key('ward-1')));
    await tester.pumpAndSettle();
    expect(api.changes, isEmpty);
    await tester.enterText(find.byKey(const Key('ward-note')), 'Sự kiện');
    await tester.tap(find.byKey(const Key('ward-confirm')));
    await tester.pumpAndSettle();
    expect(api.changes.single, ('1', true, 'Sự kiện'));
  });

  testWidgets('bản đồ: đường bay vòng được ghi chú, drone vẫn vẽ trên đường',
      (tester) async {
    await tester.pumpWidget(_app(
        const RouteMap(
            pickup: StationPoint(
                'A', latitude: 10.77, longitude: 106.68),
            dropoff: StationPoint(
                'B', latitude: 10.80, longitude: 106.72),
            phase: 'IN_FLIGHT',
            route: FlightRoute(allowed: true, detour: true, waypoints: [
              (lng: 106.68, lat: 10.77),
              (lng: 106.74, lat: 10.775),
              (lng: 106.72, lat: 10.80),
            ]),
            zones: [
              [
                (lng: 106.69, lat: 10.775),
                (lng: 106.71, lat: 10.775),
                (lng: 106.70, lat: 10.79),
              ]
            ]),
        const []));
    await tester.pump(); // bản đồ căn khung sau khung hình đầu
    expect(find.text('Đường bay vòng tránh vùng cấm'), findsOneWidget);
    expect(find.byKey(const Key('map-drone')), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  test('vị trí drone tính theo độ dài đường gấp khúc', () {
    final path = [Offset.zero, const Offset(10, 0), const Offset(10, 30)];
    expect(RouteMap.along(path, 0.5), const Offset(10, 10));
    expect(RouteMap.along(path, 1), const Offset(10, 30));
  });
}

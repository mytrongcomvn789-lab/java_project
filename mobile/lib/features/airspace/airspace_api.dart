import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../core/network/api_failure.dart';
import '../auth/session.dart';

/// Một điểm trên bản đồ. Backend gửi theo thứ tự [kinh độ, vĩ độ].
typedef GeoPoint = ({double lng, double lat});

GeoPoint _point(Object? raw) {
  final p = raw as List<dynamic>;
  return (lng: (p[0] as num).toDouble(), lat: (p[1] as num).toDouble());
}

/// `GET /v1/airspace/route`: đường bay né vùng cấm. [allowed] = false khi không có đường.
class FlightRoute {
  const FlightRoute(
      {required this.allowed,
      required this.waypoints,
      required this.detour,
      this.reason});
  final bool allowed, detour;
  final String? reason;
  final List<GeoPoint> waypoints;

  factory FlightRoute.fromJson(Map<String, dynamic> json) => FlightRoute(
      allowed: json['allowed'] == true,
      detour: json['detour'] == true,
      reason: json['reason'] as String?,
      waypoints: [
        for (final p in json['waypoints'] as List<dynamic>? ?? const [])
          _point(p)
      ]);
}

/// Vòng biên (ngoài và lỗ) của các phường/xã đang cấm bay.
List<List<GeoPoint>> noFlyRings(List<dynamic> zones) => [
      for (final z in zones)
        for (final polygon
            in (z as Map<String, dynamic>)['polygons'] as List<dynamic>)
          for (final ring in polygon as List<dynamic>)
            [for (final p in ring as List<dynamic>) _point(p)]
    ];

/// Một phường/xã trên trang quản lý vùng cấm bay.
class Ward {
  const Ward(
      {required this.code,
      required this.name,
      required this.noFly,
      this.note,
      this.stations = const []});
  final String code, name;
  final bool noFly;
  final String? note;
  final List<String> stations;

  factory Ward.fromJson(Map<String, dynamic> json) => Ward(
      code: json['code'] as String,
      name: json['name'] as String? ?? '',
      noFly: json['noFly'] == true,
      note: json['note'] as String?,
      stations: [
        for (final s in json['stations'] as List<dynamic>? ?? const [])
          s as String
      ]);
}

class AirspaceApi {
  const AirspaceApi(this._dio);
  final Dio _dio;

  Future<FlightRoute> route(GeoPoint from, GeoPoint to) => guardApi(() async {
        final res = await _dio
            .get<Map<String, dynamic>>('/v1/airspace/route', queryParameters: {
          'fromLat': from.lat,
          'fromLng': from.lng,
          'toLat': to.lat,
          'toLng': to.lng,
        });
        return FlightRoute.fromJson(res.data!);
      });

  Future<List<List<GeoPoint>>> noFlyZones() => guardApi(() async {
        final res = await _dio.get<List<dynamic>>('/v1/airspace/no-fly-zones');
        return noFlyRings(res.data!);
      });

  /// Chỉ quản lý hậu cần và quản trị (backend chặn vai trò khác).
  Future<List<Ward>> wards() => guardApi(() async {
        final res = await _dio.get<List<dynamic>>('/v1/airspace/wards');
        return [
          for (final w in res.data!) Ward.fromJson(w as Map<String, dynamic>)
        ];
      });

  Future<void> setWard(String code, {required bool noFly, String? note}) =>
      guardApi(() => _dio.put<void>('/v1/airspace/wards/$code',
          data: {'noFly': noFly, 'note': note}));
}

final airspaceApiProvider = Provider<AirspaceApi>(
    (ref) => AirspaceApi(ref.read(sessionProvider).api));

/// Đường bay giữa hai tọa độ; lỗi thì bản đồ vẽ đường thẳng.
final flightRouteProvider = FutureProvider.autoDispose
    .family<FlightRoute, ({GeoPoint from, GeoPoint to})>(
        (ref, key) => ref.read(airspaceApiProvider).route(key.from, key.to));

final noFlyZonesProvider = FutureProvider.autoDispose<List<List<GeoPoint>>>(
    (ref) => ref.read(airspaceApiProvider).noFlyZones());

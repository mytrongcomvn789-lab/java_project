import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:latlong2/latlong.dart';
import '../../core/network/api_failure.dart';
import '../../core/realtime/realtime_client.dart';
import '../../core/realtime/realtime_provider.dart';
import '../../core/theme/app_theme.dart';
import '../../core/ui/app_widgets.dart';
import '../../core/ui/async_state_view.dart';
import '../../core/ui/demo_badge.dart';
import '../ai/ai_panels.dart';
import '../ai/ai_task_controller.dart';
import '../airspace/airspace_api.dart';
import '../flight/flight_api.dart';
import 'customer_orders_api.dart';
import 'delivery_evidence.dart';
import 'order_models.dart';
import 'order_screens.dart';
import 'pickup_code.dart';
import 'report_issue_card.dart';
import 'tracking_controller.dart';
import 'tracking_state.dart';

/// Theo dõi đơn theo thời gian thực (màn 4). Dữ liệu thật: trạng thái, timeline, hai trạm và toạ độ,
/// vị trí SUY RA từ trạng thái (backend chưa có GPS), ETA công thức, tóm tắt, mã nhận hàng, hủy đơn.
/// Dữ liệu mẫu có nhãn "Demo": tốc độ, độ cao, pin drone (backend chưa có API số đo).
class OrderTrackingScreen extends ConsumerWidget {
  const OrderTrackingScreen({super.key, required this.orderId});
  final String orderId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final s = ref.watch(trackingProvider(orderId));
    final connected =
        ref.watch(realtimeStatusProvider).valueOrNull == RealtimeStatus.connected;
    final controller = ref.read(trackingProvider(orderId).notifier);
    final canCancel = s.loaded && s.allowedActions.contains('CANCEL');
    return Scaffold(
        appBar: AppBar(
            title: Text('Đơn ${orderId.substring(0, 8).toUpperCase()}'),
            leading: IconButton(
                tooltip: 'Quay lại',
                icon: const Icon(Icons.arrow_back),
                onPressed: () => context.go('/customer')),
            actions: [
              IconButton(
                  tooltip: 'Chi tiết đơn',
                  key: const Key('open-detail'),
                  onPressed: () => context.go('/customer/orders/$orderId/detail'),
                  icon: const Icon(Icons.receipt_long_outlined)),
              IconButton(
                  tooltip: 'Tải lại',
                  onPressed: controller.reload,
                  icon: const Icon(Icons.refresh))
            ]),
        body: Column(children: [
          const ConnectionBanner(),
          if (s.error != null && s.loaded)
            MessageBanner(
                key: const Key('tracking-stale'),
                text: 'Chưa cập nhật được: ${s.error}',
                color: StatusPalette.failed.background,
                onClose: () {}),
          Expanded(
              child: AsyncStateView(
                  loading: !s.loaded && s.error == null,
                  error: !s.loaded && s.error != null
                      ? ApiFailure(FailureKind.unknown, s.error!)
                      : null,
                  onRetry: controller.reload,
                  child: RefreshIndicator(
                      onRefresh: controller.reload,
                      child: _Content(orderId: orderId, state: s, live: connected)))),
        ]),
        bottomNavigationBar: s.loaded
            ? _ActionBar(orderId: orderId, state: s, canCancel: canCancel)
            : null);
  }
}

class _Content extends ConsumerWidget {
  const _Content({required this.orderId, required this.state, required this.live});
  final String orderId;
  final TrackingState state;
  final bool live;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final s = state;
    final key = AiOrderKey(orderId, s.status, s.version);
    return ListView(
        physics: const AlwaysScrollableScrollPhysics(),
        padding: const EdgeInsets.fromLTRB(16, 12, 16, 24),
        children: [
          _LiveRouteMap(state: s),
          const SizedBox(height: 14),
          Row(children: [
            KeyedSubtree(
                key: const Key('current-status'),
                child: StatusChip(s.status, s.statusLabel)),
            const SizedBox(width: 8),
            if (live && s.live && !s.denied)
              Container(
                  key: const Key('live-chip'),
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                  decoration: BoxDecoration(
                      color: StatusPalette.done.background,
                      borderRadius: BorderRadius.circular(AppRadii.pill)),
                  child: Row(mainAxisSize: MainAxisSize.min, children: [
                    Icon(Icons.circle, size: 8, color: StatusPalette.done.foreground),
                    const SizedBox(width: 6),
                    Text('Trực tuyến',
                        style: TextStyle(
                            color: StatusPalette.done.foreground,
                            fontSize: 12,
                            fontWeight: FontWeight.w700)),
                  ])),
          ]),
          if (s.denied)
            const Padding(
                padding: EdgeInsets.only(top: 8),
                child: Text('Không có quyền nhận cập nhật trực tuyến cho đơn này.')),
          const SizedBox(height: 14),
          if (s.status == 'DELIVERED') ...[
            DeliveryEvidenceCard(orderId: orderId),
            const SizedBox(height: 14),
          ],
          if (s.status == 'AWAITING_PICKUP') ...[
            PickupCodeCard(orderId: orderId),
            const SizedBox(height: 14),
            ReportIssueCard(
                orderId: orderId,
                version: s.version,
                onReported:
                    ref.read(trackingProvider(orderId).notifier).reload),
          ],
          if (s.status == 'IN_TRANSIT') ...[
            _Telemetry(orderId: orderId),
            const SizedBox(height: 14),
          ],
          AiEtaPanel(key),
          AiSummaryPanel(key),
          const SizedBox(height: 4),
          InfoCard('Tiến trình', [
            for (var i = s.timeline.length - 1; i >= 0; i--)
              TimelineTile(
                  entry: s.timeline[i],
                  isLatest: i == s.timeline.length - 1,
                  isFirst: i == 0),
          ]),
          if (realtimeDiag) DiagText(orderId: orderId, state: s),
        ]);
  }
}

/// Bản đồ kèm đường bay né vùng cấm và các vùng cấm. Chưa tải được thì vẽ đường thẳng.
class _LiveRouteMap extends ConsumerWidget {
  const _LiveRouteMap({required this.state});
  final TrackingState state;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final a = state.pickup, b = state.dropoff;
    FlightRoute? route;
    var zones = const <List<GeoPoint>>[];
    if (a != null && b != null && a.hasCoordinates && b.hasCoordinates) {
      route = ref
          .watch(flightRouteProvider((
            from: (lng: a.longitude!, lat: a.latitude!),
            to: (lng: b.longitude!, lat: b.latitude!)
          )))
          .valueOrNull;
      zones = ref.watch(noFlyZonesProvider).valueOrNull ?? zones;
    }
    return RouteMap(
        key: const Key('route-map'),
        pickup: a,
        dropoff: b,
        phase: state.position?.phase,
        simulated: state.position?.simulated ?? false,
        route: route,
        zones: zones);
  }
}

class _ActionBar extends ConsumerWidget {
  const _ActionBar({required this.orderId, required this.state, required this.canCancel});
  final String orderId;
  final TrackingState state;
  final bool canCancel;

  Future<void> _cancel(BuildContext context, WidgetRef ref) async {
    final ok = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
                title: const Text('Hủy đơn hàng?'),
                content: const Text(
                    'Đơn sẽ bị hủy và không thể khôi phục. Bạn có chắc chắn không?'),
                actions: [
                  TextButton(
                      key: const Key('cancel-dismiss'),
                      onPressed: () => Navigator.of(ctx).pop(false),
                      child: const Text('Giữ đơn')),
                  FilledButton(
                      key: const Key('cancel-confirm'),
                      onPressed: () => Navigator.of(ctx).pop(true),
                      child: const Text('Hủy đơn')),
                ]));
    if (ok != true || !context.mounted) return;
    final messenger = ScaffoldMessenger.of(context);
    try {
      // If-Match = phiên bản đang xem: server từ chối (412/409) nếu đơn đã đổi.
      await ref.read(customerOrdersApiProvider).cancelOrder(orderId, state.version);
      messenger.showSnackBar(const SnackBar(content: Text('Đã hủy đơn.')));
    } on ApiFailure catch (f) {
      messenger.showSnackBar(SnackBar(content: Text(f.message)));
    }
    await ref.read(trackingProvider(orderId).notifier).reload();
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) => BottomActionBar(child: Row(children: [
        Expanded(
            child: Tooltip(
                message: 'Sắp có',
                child: OutlinedButton.icon(
                    key: const Key('contact-support'),
                    // Backend chưa có kênh hỗ trợ: nút bị tắt, không giả vờ hoạt động.
                    onPressed: null,
                    icon: const Icon(Icons.support_agent_outlined),
                    label: const Text('Hỗ trợ (sắp có)')))),
        if (canCancel) ...[
          const SizedBox(width: 12),
          Expanded(
              child: FilledButton.icon(
                  key: const Key('cancel-order'),
                  style: FilledButton.styleFrom(backgroundColor: AppColors.danger),
                  onPressed: () => _cancel(context, ref),
                  icon: const Icon(Icons.cancel_outlined),
                  label: const Text('Hủy đơn'))),
        ],
      ]));
}

/// Số đo của drone: DEMO cho tới khi backend có `/v1/orders/{id}/flight`.
class _Telemetry extends ConsumerWidget {
  const _Telemetry({required this.orderId});
  final String orderId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final flight = ref.watch(flightProvider(orderId));
    return InfoCard('Số đo drone',
        key: const Key('telemetry'),
        trailing: flight.valueOrNull?.isDemo == true ? const DemoBadge() : null,
        [
          flight.when(
              loading: () => const SkeletonBox(height: 56, radius: 14),
              error: (_, __) => const Text('Chưa có số đo của drone.'),
              data: (f) => Row(children: [
                    _Metric(Icons.speed, 'Tốc độ', '${f.data.telemetry.speedKmh.round()} km/h'),
                    _Metric(Icons.height, 'Độ cao', '${f.data.telemetry.altitudeM.round()} m'),
                    _Metric(Icons.battery_5_bar_outlined, 'Pin',
                        '${f.data.telemetry.batteryPercent}%'),
                  ])),
        ]);
  }
}

class _Metric extends StatelessWidget {
  const _Metric(this.icon, this.label, this.value);
  final IconData icon;
  final String label, value;
  @override
  Widget build(BuildContext context) => Expanded(
      child: Column(children: [
        Icon(icon, color: AppColors.primary),
        const SizedBox(height: 4),
        Text(value, style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 16)),
        Text(label, style: const TextStyle(color: AppColors.textMuted, fontSize: 12)),
      ]));
}

/// Mã OTP nhận hàng (chỉ khi đơn chờ nhận). Mã chỉ ở bộ nhớ, rời màn là bỏ. Hết hạn thì cấp lại.
class PickupCodeCard extends ConsumerWidget {
  const PickupCodeCard({super.key, required this.orderId});
  final String orderId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final code = ref.watch(pickupCodeProvider(orderId));
    String two(int n) => n.toString().padLeft(2, '0');
    return InfoCard('Mã nhận hàng',
        key: const Key('pickup-code-card'),
        [
          code.when(
              loading: () => const SkeletonBox(height: 64, radius: 14),
              error: (e, _) => Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                    Text(e is ApiFailure ? e.message : 'Không lấy được mã nhận hàng.',
                        key: const Key('pickup-code-error')),
                    TextButton(
                        key: const Key('pickup-code-retry'),
                        onPressed: () => ref.invalidate(pickupCodeProvider(orderId)),
                        child: const Text('Thử lại')),
                  ]),
              data: (c) {
                final exp = c.expiresAt;
                return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                  Center(
                      child: Semantics(
                          label: 'Mã OTP ${c.otp.split('').join(' ')}',
                          excludeSemantics: true,
                          child: Text(c.otpSpaced,
                              key: const Key('pickup-otp'),
                              style: const TextStyle(
                                  fontSize: 36,
                                  letterSpacing: 4,
                                  fontWeight: FontWeight.w800,
                                  color: AppColors.dark)))),
                  const SizedBox(height: 6),
                  Text('Đưa mã này cho nhân viên trạm. Có hiệu lực đến '
                      '${two(exp.hour)}:${two(exp.minute)}. Không chia sẻ cho người khác.',
                      style: const TextStyle(color: AppColors.textMuted, height: 1.3)),
                  Align(
                      alignment: Alignment.centerLeft,
                      child: TextButton.icon(
                          key: const Key('pickup-code-refresh'),
                          onPressed: () => ref.invalidate(pickupCodeProvider(orderId)),
                          icon: const Icon(Icons.refresh, size: 18),
                          label: const Text('Làm mới mã'))),
                ]);
              }),
        ]);
  }
}

/// Mốc trên timeline: chấm và đường nối, mốc mới nhất nổi bật.
class TimelineTile extends StatelessWidget {
  const TimelineTile(
      {super.key, required this.entry, required this.isLatest, required this.isFirst});
  final TimelineEntry entry;
  final bool isLatest, isFirst;
  @override
  Widget build(BuildContext context) {
    final color = isLatest ? statusColor(context, entry.toStatus) : AppColors.border;
    return IntrinsicHeight(
        child: Row(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      SizedBox(
          width: 28,
          child: Column(children: [
            Icon(isLatest ? Icons.radio_button_checked : Icons.circle,
                size: isLatest ? 20 : 12, color: color),
            if (!isFirst) Expanded(child: Container(width: 2, color: AppColors.border)),
          ])),
      Expanded(
          child: Padding(
              padding: const EdgeInsets.only(bottom: 16, left: 8),
              child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                Text(entry.label,
                    key: Key('timeline-v${entry.version}'),
                    style: TextStyle(
                        fontWeight: isLatest ? FontWeight.w800 : FontWeight.w500)),
                Text(formatTime(entry.occurredAt),
                    style: const TextStyle(color: AppColors.textMuted, fontSize: 12)),
              ]))),
    ]));
  }
}

class DiagText extends ConsumerWidget {
  const DiagText({super.key, required this.orderId, required this.state});
  final String orderId;
  final TrackingState state;
  @override
  Widget build(BuildContext context, WidgetRef ref) => Padding(
      padding: const EdgeInsets.only(top: 16),
      child: Text(
          'v=${state.version} dup=${state.duplicates} stale=${state.stale} gap=${state.gaps} catchup=${state.catchUps}',
          key: const Key('tracking-diag'),
          style: const TextStyle(fontSize: 11, color: Colors.grey)));
}

/// Bản đồ OpenStreetMap (cùng nguồn với web): hai trạm theo toạ độ thật, đường bay, vùng cấm và vị trí
/// drone SUY RA từ trạng thái. Khi đang bay, điểm giữa tuyến chỉ là minh hoạ và được ghi rõ
/// "Vị trí mô phỏng" (chưa có GPS).
class RouteMap extends StatelessWidget {
  const RouteMap(
      {super.key,
      this.pickup,
      this.dropoff,
      this.phase,
      this.simulated = false,
      this.route,
      this.zones = const []});
  final StationPoint? pickup, dropoff;

  /// Đường bay từ server; chỉ dùng các điểm giữa khi phải bay vòng.
  final FlightRoute? route;
  final List<List<GeoPoint>> zones;

  /// NOT_STARTED, AT_PICKUP, IN_FLIGHT, AT_DROPOFF hoặc UNKNOWN (null = chưa biết).
  final String? phase;
  final bool simulated;

  /// Tiến độ minh hoạ trên tuyến 0..1; null = không vẽ drone.
  static double? progressOf(String? phase) => switch (phase) {
        'NOT_STARTED' || 'AT_PICKUP' => 0,
        'IN_FLIGHT' => 0.5,
        'AT_DROPOFF' => 1,
        _ => null,
      };

  /// Điểm ở tỉ lệ [t] (0..1) tính theo độ dài đường gấp khúc.
  static Offset along(List<Offset> path, double t) {
    var left = 0.0;
    for (var i = 1; i < path.length; i++) {
      left += (path[i] - path[i - 1]).distance;
    }
    left *= t;
    for (var i = 1; i < path.length; i++) {
      final length = (path[i] - path[i - 1]).distance;
      if (left <= length && length > 0) {
        return Offset.lerp(path[i - 1], path[i], left / length)!;
      }
      left -= length;
    }
    return path.last;
  }

  @override
  Widget build(BuildContext context) {
    final a = pickup, b = dropoff;
    final ready = a != null && b != null && a.hasCoordinates && b.hasCoordinates;
    return Semantics(
        label: ready
            ? 'Bản đồ tuyến bay từ ${a.name} đến ${b.name}'
            : 'Chưa có toạ độ trạm để vẽ bản đồ',
        child: ClipRRect(
            borderRadius: BorderRadius.circular(AppRadii.card),
            child: Container(
                height: 260,
                color: AppColors.dark,
                child: !ready ? _empty() : _map(a, b))));
  }

  Widget _empty() => const Center(
      child: Padding(
          padding: EdgeInsets.all(20),
          child: Text('Chưa có toạ độ trạm nên chưa vẽ được bản đồ.',
              key: Key('map-no-coordinates'),
              textAlign: TextAlign.center,
              style: TextStyle(color: Colors.white70))));

  static LatLng _latLng(GeoPoint p) => LatLng(p.lat, p.lng);

  Widget _map(StationPoint a, StationPoint b) {
    final r = route;
    final detour = r != null && r.allowed && r.detour && r.waypoints.length > 2;
    final path = <GeoPoint>[
      (lng: a.longitude!, lat: a.latitude!),
      if (detour) ...r.waypoints.sublist(1, r.waypoints.length - 1),
      (lng: b.longitude!, lat: b.latitude!),
    ];
    final points = [for (final p in path) _latLng(p)];
    final t = progressOf(phase);
    final at = t == null
        ? null
        : along([for (final p in path) Offset(p.lng, p.lat)], t);
    final note = r != null && !r.allowed
        ? (r.reason ?? 'Không có đường bay né vùng cấm.')
        : detour
            ? 'Đường bay vòng tránh vùng cấm'
            : null;
    return Stack(children: [
      Positioned.fill(
          child: FlutterMap(
              // initialCameraFit chỉ áp dụng lúc dựng: đường bay đổi thì dựng lại để căn khung.
              key: ValueKey(path.join()),
              options: MapOptions(
                  initialCameraFit: CameraFit.coordinates(
                      coordinates: points,
                      padding: const EdgeInsets.fromLTRB(56, 56, 56, 64),
                      maxZoom: 15),
                  minZoom: 8,
                  // Không kéo bằng một ngón: bản đồ nằm trong danh sách cuộn.
                  interactionOptions: const InteractionOptions(
                      flags: InteractiveFlag.pinchZoom |
                          InteractiveFlag.pinchMove |
                          InteractiveFlag.doubleTapZoom)),
              children: [
            TileLayer(
                urlTemplate: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
                userAgentPackageName: 'com.example.smartdrone_mobile'),
            // ponytail: mỗi vòng biên vẽ thành một đa giác, vòng lỗ (hiếm) cũng bị tô. Cần đúng lỗ thì
            // giữ cấu trúc đa giác từ API và dùng holePointsList.
            PolygonLayer(polygons: [
              for (final ring in zones)
                Polygon(
                    points: [for (final p in ring) _latLng(p)],
                    color: const Color(0x2ed92d20),
                    borderColor: const Color(0x99d92d20),
                    borderStrokeWidth: 1)
            ]),
            PolylineLayer(polylines: [
              Polyline(
                  points: points,
                  strokeWidth: 4,
                  color: AppColors.dark,
                  borderStrokeWidth: 2,
                  borderColor: Colors.white,
                  pattern: StrokePattern.dashed(segments: const [8, 6]))
            ]),
            MarkerLayer(markers: [
              _station(points.first, a.name),
              _station(points.last, b.name),
              if (at != null)
                Marker(
                    point: LatLng(at.dy, at.dx),
                    width: 32,
                    height: 32,
                    child: Container(
                        key: const Key('map-drone'),
                        decoration: const BoxDecoration(
                            color: AppColors.amber, shape: BoxShape.circle),
                        child: const Icon(Icons.flight, size: 18, color: AppColors.dark))),
            ]),
          ])),
      // OSM yêu cầu ghi nguồn.
      const Positioned(
          right: 14,
          bottom: 0,
          child: ColoredBox(
              color: Color(0xccffffff),
              child: Padding(
                  padding: EdgeInsets.symmetric(horizontal: 4),
                  child: Text('© OpenStreetMap',
                      style: TextStyle(fontSize: 9, color: Colors.black87))))),
      if (note != null)
        Positioned(
            left: 12,
            right: 12,
            bottom: 24,
            child: Center(child: _MapNote(key: const Key('map-route-note'), text: note))),
      if (phase == 'IN_FLIGHT' && simulated)
        const Positioned(
            left: 12,
            top: 12,
            child: _MapNote(key: Key('map-simulated'), text: 'Vị trí mô phỏng, chưa có GPS drone')),
    ]);
  }

  /// Chấm trạm nằm đúng toạ độ, tên trạm ngay bên dưới.
  Marker _station(LatLng point, String name) => Marker(
      point: point,
      width: 120,
      height: 84,
      child: Stack(children: [
        Center(
            child: Container(
                width: 14,
                height: 14,
                decoration: BoxDecoration(
                    color: AppColors.tealBright,
                    shape: BoxShape.circle,
                    border: Border.all(color: Colors.white, width: 2)))),
        Positioned(
            left: 0,
            right: 0,
            top: 56,
            child: Center(child: _MapNote(text: name))),
      ]));
}

class _MapNote extends StatelessWidget {
  const _MapNote({super.key, required this.text});
  final String text;
  @override
  Widget build(BuildContext context) => Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
          color: AppColors.dark.withValues(alpha: 0.85),
          borderRadius: BorderRadius.circular(AppRadii.pill)),
      child: Text(text,
          maxLines: 2,
          overflow: TextOverflow.ellipsis,
          textAlign: TextAlign.center,
          style: const TextStyle(color: Colors.white, fontSize: 11)));
}

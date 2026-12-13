import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:latlong2/latlong.dart';
import '../../core/network/api_failure.dart';
import '../../core/theme/app_theme.dart';
import '../../core/ui/app_widgets.dart';
import '../../core/ui/async_state_view.dart';
import '../ai/ai_api.dart' show aiReceiveTimeout;
import '../auth/session.dart';
import '../dispatcher/dispatcher_api.dart';
import '../../features/orders/order_screens.dart';

/// Các màn vận hành dùng chung (đồng bộ với web): giám sát trạm, quản lý trạm, đơn hàng toàn hệ thống,
/// phương án điều phối và đổi trạm. Quyền do backend quyết định.
typedef Json = Map<String, dynamic>;

Dio _dio(WidgetRef ref) => ref.read(sessionProvider).api;

const stationStatusNames = {
  'ACTIVE': 'Hoạt động',
  'MAINTENANCE': 'Bảo trì',
  'INACTIVE': 'Ngừng hoạt động',
};

void _snack(BuildContext context, String text) => ScaffoldMessenger.of(context)
  ..hideCurrentSnackBar()
  ..showSnackBar(SnackBar(content: Text(text)));

final _monitoringProvider = FutureProvider.autoDispose<List<Json>>((ref) => guardApi(() async =>
    ((await ref.read(sessionProvider).api.get<List<dynamic>>('/v1/stations/monitoring')).data!)
        .cast<Json>()));

final _stationsAdminProvider = FutureProvider.autoDispose<List<Json>>((ref) => guardApi(() async =>
    ((await ref.read(sessionProvider).api.get<List<dynamic>>('/v1/stations')).data!).cast<Json>()));

Widget _list(AsyncValue<List<Json>> value, VoidCallback retry, Widget Function(List<Json>) data) =>
    value.when(
        skipLoadingOnRefresh: true,
        loading: () => const AsyncStateView(loading: true, child: SizedBox.shrink()),
        error: (e, _) =>
            AsyncStateView(error: toApiFailure(e), onRetry: retry, child: const SizedBox.shrink()),
        data: data);

/// Giám sát trạm: trạng thái, chỗ trong khung giờ, số kiện. Quản lý đổi được trạng thái trạm.
class MonitoringScreen extends ConsumerWidget {
  const MonitoringScreen({super.key});

  Future<void> _setStatus(BuildContext context, WidgetRef ref, Json s, String status) async {
    try {
      await guardApi(
          () => _dio(ref).patch<void>('/v1/stations/${s['id']}/status', data: {'status': status}));
      ref.invalidate(_monitoringProvider);
      if (context.mounted) _snack(context, '${s['name']}: ${stationStatusNames[status]}.');
    } on ApiFailure catch (f) {
      if (context.mounted) _snack(context, f.message);
    }
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final manager = ref.watch(sessionProvider).user?.role == 'LOGISTICS_MANAGER';
    void reload() => ref.invalidate(_monitoringProvider);
    return Scaffold(
        appBar: AppBar(
            title: const Text('Giám sát trạm'),
            actions: [IconButton(tooltip: 'Tải lại', onPressed: reload, icon: const Icon(Icons.refresh))]),
        body: _list(
            ref.watch(_monitoringProvider),
            reload,
            (items) => ListView.builder(
                padding: const EdgeInsets.all(16),
                itemCount: items.length,
                itemBuilder: (context, i) {
                  final s = items[i];
                  final slot = s['slot'] as Json? ?? const {};
                  final p = s['packages'] as Json? ?? const {};
                  return Card(
                      child: ListTile(
                          title: Text(s['name'] as String),
                          subtitle: Text('${stationStatusNames[s['status']] ?? s['status']} · '
                              'khung giờ này: ${slot['used'] ?? 0} giữ / ${slot['free'] ?? 0} trống\n'
                              'Đã lên lịch ${p['scheduled'] ?? 0} · Đang chuẩn bị ${p['preparing'] ?? 0} · '
                              'Đang đến ${p['inbound'] ?? 0} · Chờ nhận ${p['waitingPickup'] ?? 0}'),
                          isThreeLine: true,
                          trailing: manager
                              ? PopupMenuButton<String>(
                                  tooltip: 'Đổi trạng thái',
                                  onSelected: (v) => _setStatus(context, ref, s, v),
                                  itemBuilder: (_) => [
                                        for (final e in stationStatusNames.entries)
                                          PopupMenuItem(value: e.key, child: Text(e.value))
                                      ])
                              : null));
                })));
  }
}

/// Quản lý trạm (quản lý hậu cần): thêm, sửa, chọn vị trí trên bản đồ.
class StationAdminScreen extends ConsumerStatefulWidget {
  const StationAdminScreen({super.key});
  @override
  ConsumerState<StationAdminScreen> createState() => _StationAdminScreenState();
}

class _StationAdminScreenState extends ConsumerState<StationAdminScreen> {
  String _query = '';

  Future<void> _edit([Json? station]) async {
    final saved = await Navigator.of(context)
        .push<bool>(MaterialPageRoute(builder: (_) => _StationForm(station)));
    if (saved == true) ref.invalidate(_stationsAdminProvider);
  }

  @override
  Widget build(BuildContext context) => Scaffold(
      appBar: AppBar(title: const Text('Quản lý trạm')),
      floatingActionButton: FloatingActionButton(
          key: const Key('station-add'),
          tooltip: 'Thêm trạm',
          onPressed: _edit,
          child: const Icon(Icons.add)),
      body: Column(children: [
        Padding(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
            child: TextField(
                decoration:
                    const InputDecoration(hintText: 'Tìm trạm', prefixIcon: Icon(Icons.search)),
                onChanged: (v) => setState(() => _query = v.toLowerCase()))),
        Expanded(
            child: _list(ref.watch(_stationsAdminProvider),
                () => ref.invalidate(_stationsAdminProvider), (all) {
          final items = [
            for (final s in all)
              if ((s['name'] as String).toLowerCase().contains(_query)) s
          ];
          return ListView.builder(
              padding: const EdgeInsets.all(16),
              itemCount: items.length,
              itemBuilder: (context, i) {
                final s = items[i];
                return Card(
                    child: ListTile(
                        title: Text(s['name'] as String),
                        subtitle: Text(
                            '${s['address']}\n${stationStatusNames[s['status']] ?? s['status']} · sức chứa ${s['capacity']}'
                            '${s['inNoFlyZone'] == true ? ' · TRONG VÙNG CẤM' : ''}'),
                        isThreeLine: true,
                        trailing: const Icon(Icons.edit_outlined),
                        onTap: () => _edit(s)));
              });
        })),
      ]));
}

class _StationForm extends ConsumerStatefulWidget {
  const _StationForm(this.station);
  final Json? station;
  @override
  ConsumerState<_StationForm> createState() => _StationFormState();
}

class _StationFormState extends ConsumerState<_StationForm> {
  late final _name = TextEditingController(text: widget.station?['name'] as String?);
  late final _address = TextEditingController(text: widget.station?['address'] as String?);
  late final _capacity =
      TextEditingController(text: '${widget.station?['capacity'] ?? ''}');
  late LatLng? _at = widget.station == null
      ? null
      : LatLng((widget.station!['latitude'] as num).toDouble(),
          (widget.station!['longitude'] as num).toDouble());
  bool _busy = false;

  @override
  void dispose() {
    _name.dispose();
    _address.dispose();
    _capacity.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    setState(() => _busy = true);
    final data = {
      'name': _name.text.trim(),
      'address': _address.text.trim(),
      'capacity': int.tryParse(_capacity.text),
      'latitude': _at?.latitude,
      'longitude': _at?.longitude,
    };
    try {
      await guardApi(() => widget.station == null
          ? _dio(ref).post<void>('/v1/stations', data: data)
          : _dio(ref).put<void>('/v1/stations/${widget.station!['id']}', data: data));
      if (mounted) Navigator.pop(context, true);
    } on ApiFailure catch (f) {
      if (mounted) {
        setState(() => _busy = false);
        _snack(context, f.message);
      }
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
      appBar: AppBar(title: Text(widget.station == null ? 'Thêm trạm' : 'Sửa trạm')),
      body: ListView(padding: const EdgeInsets.all(16), children: [
        TextField(controller: _name, decoration: const InputDecoration(labelText: 'Tên trạm')),
        const SizedBox(height: 8),
        TextField(controller: _address, decoration: const InputDecoration(labelText: 'Địa chỉ')),
        const SizedBox(height: 8),
        TextField(
            controller: _capacity,
            keyboardType: TextInputType.number,
            decoration: const InputDecoration(labelText: 'Sức chứa')),
        const SizedBox(height: 12),
        const Text('Chạm lên bản đồ để chọn vị trí trạm.',
            style: TextStyle(color: AppColors.textMuted)),
        const SizedBox(height: 6),
        SizedBox(
            height: 260,
            child: FlutterMap(
                options: MapOptions(
                    initialCenter: _at ?? const LatLng(10.7769, 106.7009),
                    initialZoom: 13,
                    onTap: (_, point) => setState(() => _at = point),
                    interactionOptions: const InteractionOptions(
                        flags: InteractiveFlag.drag |
                            InteractiveFlag.pinchZoom |
                            InteractiveFlag.pinchMove |
                            InteractiveFlag.doubleTapZoom)),
                children: [
                  TileLayer(
                      urlTemplate: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
                      userAgentPackageName: 'com.example.smartdrone_mobile'),
                  if (_at != null)
                    MarkerLayer(markers: [
                      Marker(
                          point: _at!,
                          width: 40,
                          height: 40,
                          alignment: Alignment.topCenter,
                          child: const Icon(Icons.location_on, size: 40, color: AppColors.danger))
                    ]),
                ])),
        const Text('© OpenStreetMap', style: TextStyle(fontSize: 10, color: AppColors.textMuted)),
        const SizedBox(height: 12),
        FilledButton(
            key: const Key('station-save'),
            onPressed: _busy ? null : _save,
            child: Text(_busy ? 'Đang lưu…' : 'Lưu trạm')),
      ]));
}

/// Đơn hàng toàn hệ thống cho quản lý: chỉ xem, lọc theo trạng thái.
class OrdersOverviewScreen extends ConsumerStatefulWidget {
  const OrdersOverviewScreen({super.key});
  @override
  ConsumerState<OrdersOverviewScreen> createState() => _OrdersOverviewScreenState();
}

class _OrdersOverviewScreenState extends ConsumerState<OrdersOverviewScreen> {
  static const _filters = [
    ('', 'Tất cả'),
    ('PENDING', 'Chờ duyệt'),
    ('SCHEDULED', 'Đã lên lịch'),
    ('IN_TRANSIT', 'Đang giao'),
    ('DELIVERED', 'Đã giao'),
    ('FAILED', 'Thất bại'),
  ];
  String _status = '';
  int _page = 1;
  late Future<dynamic> _future = _load();

  Future<dynamic> _load() =>
      ref.read(dispatcherApiProvider).list(status: _status, page: _page);

  void _go(String status, int page) => setState(() {
        _status = status;
        _page = page;
        _future = _load();
      });

  @override
  Widget build(BuildContext context) => Scaffold(
      appBar: AppBar(title: const Text('Đơn hàng')),
      body: Column(children: [
        SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            padding: const EdgeInsets.all(12),
            child: Row(children: [
              for (final (value, label) in _filters)
                Padding(
                    padding: const EdgeInsets.only(right: 8),
                    child: ChoiceChip(
                        label: Text(label),
                        selected: _status == value,
                        onSelected: (_) => _go(value, 1)))
            ])),
        Expanded(
            child: FutureBuilder<dynamic>(
                future: _future,
                builder: (context, snap) {
                  if (snap.hasError) {
                    return AsyncStateView(
                        error: toApiFailure(snap.error!),
                        onRetry: () => _go(_status, _page),
                        child: const SizedBox.shrink());
                  }
                  if (snap.connectionState != ConnectionState.done) {
                    return const AsyncStateView(loading: true, child: SizedBox.shrink());
                  }
                  final page = snap.data!;
                  return ListView(padding: const EdgeInsets.all(16), children: [
                    Text('${page.total} đơn', style: const TextStyle(color: AppColors.textMuted)),
                    for (final o in page.items)
                      Card(
                          child: ListTile(
                              title: Text(
                                  'Đơn ${o.id.substring(0, 8).toUpperCase()} · ${o.recipientName}'),
                              subtitle: Text(
                                  '${o.packageDescription ?? ''}\n${o.recipientAddressLine}'),
                              isThreeLine: true,
                              trailing: StatusChip(o.status, o.statusLabel))),
                    Row(mainAxisAlignment: MainAxisAlignment.center, children: [
                      TextButton(
                          onPressed: _page > 1 ? () => _go(_status, _page - 1) : null,
                          child: const Text('Trang trước')),
                      Text('$_page'),
                      TextButton(
                          onPressed: page.hasMore ? () => _go(_status, _page + 1) : null,
                          child: const Text('Trang sau')),
                    ]),
                  ]);
                })),
      ]));
}

/// Đơn chờ duyệt: bảng phương án cặp trạm và ý kiến AI (không đổi đơn).
class DispatchOptionsSheet extends ConsumerStatefulWidget {
  const DispatchOptionsSheet({super.key, required this.orderId});
  final String orderId;
  @override
  ConsumerState<DispatchOptionsSheet> createState() => _DispatchOptionsSheetState();
}

class _DispatchOptionsSheetState extends ConsumerState<DispatchOptionsSheet> {
  Json? _data, _advice;
  String? _error;
  bool _asking = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      final res = await guardApi(
          () => _dio(ref).get<Json>('/v1/orders/${widget.orderId}/dispatch-options'));
      if (mounted) setState(() => _data = res.data);
    } on ApiFailure catch (f) {
      if (mounted) setState(() => _error = f.message);
    }
  }

  Future<void> _ask() async {
    setState(() {
      _asking = true;
      _error = null;
    });
    try {
      final res = await guardApi(() => _dio(ref).post<Json>(
          '/v1/ai/orders/${widget.orderId}/dispatch-advice',
          options: Options(receiveTimeout: aiReceiveTimeout)));
      final result = res.data!['result'] as Json;
      if (mounted) {
        setState(() {
          _advice = result;
          _data = result['dispatch'] as Json? ?? _data;
        });
      }
    } on ApiFailure catch (f) {
      if (mounted) setState(() => _error = f.message);
    }
    if (mounted) setState(() => _asking = false);
  }

  String _when(Object? raw) {
    final t = DateTime.tryParse('$raw')?.toLocal();
    if (t == null) return '—';
    String two(int n) => n.toString().padLeft(2, '0');
    return '${two(t.hour)}:${two(t.minute)} ${two(t.day)}/${two(t.month)}';
  }

  @override
  Widget build(BuildContext context) {
    final options = (_data?['options'] as List?)?.cast<Json>() ?? const <Json>[];
    final advice = _advice;
    return SafeArea(
        child: ListView(padding: const EdgeInsets.all(16), children: [
      const Text('Phương án điều phối',
          style: TextStyle(fontSize: 18, fontWeight: FontWeight.w800)),
      if (_error != null)
        Text(_error!, style: const TextStyle(color: AppColors.danger)),
      if (_data == null && _error == null)
        const Padding(padding: EdgeInsets.all(24), child: Center(child: CircularProgressIndicator())),
      if (_data != null && options.isEmpty) const Text('Không có cặp trạm nào dùng được.'),
      for (final o in options)
        Card(
            child: ListTile(
                title: Text('${o['label']}. ${o['pickupStationName']} → ${o['dropoffStationName']}'),
                subtitle: Text('Giao dự kiến ${_when(o['estimatedDeliveryAt'])}'
                    '${o['price'] == null ? '' : ' · ${o['price']} đ'}'))),
      FilledButton.icon(
          key: const Key('ask-advice'),
          onPressed: _asking || options.isEmpty ? null : _ask,
          icon: const Icon(Icons.auto_awesome),
          label: Text(_asking ? 'Đang hỏi AI…' : 'Hỏi ý kiến AI')),
      if (advice != null)
        InfoCard(advice['mode'] == 'AI_VERIFIED' ? 'Ý kiến AI' : 'Giải thích (không dùng AI)', [
          Text('Đề xuất: ${advice['preferred'] ?? advice['recommended'] ?? '—'}',
              style: const TextStyle(fontWeight: FontWeight.w700)),
          for (final r in advice['reasons'] as List? ?? const []) Text('• $r'),
          for (final r in advice['tradeoffs'] as List? ?? const []) Text('Cân nhắc: $r'),
        ]),
    ]));
  }
}

/// Đổi trạm cho đơn đã duyệt, đã lên lịch hoặc giao thất bại. Phí đã chốt giữ nguyên.
class ChangeStationsDialog extends ConsumerStatefulWidget {
  const ChangeStationsDialog(
      {super.key,
      required this.orderId,
      required this.version,
      required this.pickupStationId,
      required this.dropoffStationId});
  final String orderId;
  final int version;
  final String? pickupStationId, dropoffStationId;
  @override
  ConsumerState<ChangeStationsDialog> createState() => _ChangeStationsDialogState();
}

class _ChangeStationsDialogState extends ConsumerState<ChangeStationsDialog> {
  late String? _pickup = widget.pickupStationId, _dropoff = widget.dropoffStationId;
  String? _error;
  bool _busy = false;

  Future<void> _save() async {
    setState(() => _busy = true);
    try {
      await guardApi(() => _dio(ref).post<void>('/v1/orders/${widget.orderId}/stations',
          data: {'pickupStationId': _pickup, 'dropoffStationId': _dropoff},
          options: Options(headers: {'If-Match': '"${widget.version}"'})));
      if (mounted) Navigator.pop(context, true);
    } on ApiFailure catch (f) {
      if (mounted) {
        setState(() {
          _busy = false;
          _error = f.message;
        });
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final stations = ref.watch(_stationsAdminProvider).valueOrNull;
    Widget picker(String label, String? value, void Function(String?) set) {
      final usable = [
        for (final s in stations!)
          if (s['id'] == value || (s['status'] == 'ACTIVE' && s['inNoFlyZone'] != true)) s
      ];
      return DropdownButtonFormField<String>(
          isExpanded: true,
          initialValue: usable.any((s) => s['id'] == value) ? value : null,
          decoration: InputDecoration(labelText: label),
          items: [
            for (final s in usable)
              DropdownMenuItem(value: s['id'] as String, child: Text(s['name'] as String))
          ],
          onChanged: set);
    }

    return AlertDialog(
        title: const Text('Đổi trạm cho đơn'),
        content: stations == null
            ? const SizedBox(height: 60, child: Center(child: CircularProgressIndicator()))
            : Column(mainAxisSize: MainAxisSize.min, children: [
                picker('Trạm gửi', _pickup, (v) => _pickup = v),
                picker('Trạm nhận', _dropoff, (v) => _dropoff = v),
                if (_error != null)
                  Text(_error!, style: const TextStyle(color: AppColors.danger)),
              ]),
        actions: [
          TextButton(onPressed: () => Navigator.pop(context), child: const Text('Hủy')),
          FilledButton(
              key: const Key('change-stations-save'),
              onPressed: _busy || stations == null ? null : _save,
              child: Text(_busy ? 'Đang lưu…' : 'Đổi trạm')),
        ]);
  }
}

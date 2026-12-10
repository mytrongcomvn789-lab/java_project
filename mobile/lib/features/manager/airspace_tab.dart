import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../core/network/api_failure.dart';
import '../../core/theme/app_theme.dart';
import '../../core/ui/async_state_view.dart';
import '../airspace/airspace_api.dart';

final _wardsProvider = FutureProvider.autoDispose<List<Ward>>(
    (ref) => ref.read(airspaceApiProvider).wards());

/// Bỏ dấu tiếng Việt để tìm "ben thanh" ra "Bến Thành".
String foldVietnamese(String input) {
  const groups = {
    'a': 'àáạảãâầấậẩẫăằắặẳẵ',
    'e': 'èéẹẻẽêềếệểễ',
    'i': 'ìíịỉĩ',
    'o': 'òóọỏõôồốộổỗơờớợởỡ',
    'u': 'ùúụủũưừứựửữ',
    'y': 'ỳýỵỷỹ',
    'd': 'đ',
  };
  var s = input.toLowerCase();
  for (final e in groups.entries) {
    s = s.replaceAll(RegExp('[${e.value}]'), e.key);
  }
  return s;
}

/// Vùng cấm bay theo phường/xã: tìm, lọc, bật/tắt kèm ghi chú. Bản đồ ranh giới và thử đường bay
/// dùng bản web.
class AirspaceTab extends ConsumerStatefulWidget {
  const AirspaceTab({super.key});
  @override
  ConsumerState<AirspaceTab> createState() => _AirspaceTabState();
}

class _AirspaceTabState extends ConsumerState<AirspaceTab> {
  String _query = '';
  bool _onlyNoFly = false;
  String? _busyCode;

  Future<void> _toggle(Ward ward, bool noFly) async {
    final note = await showDialog<String>(
        context: context,
        builder: (_) => _ConfirmDialog(ward: ward, noFly: noFly));
    if (note == null || !mounted) return;
    setState(() => _busyCode = ward.code);
    final messenger = ScaffoldMessenger.of(context);
    try {
      await ref.read(airspaceApiProvider).setWard(ward.code,
          noFly: noFly, note: note.trim().isEmpty ? null : note.trim());
      if (!mounted) return;
      ref.invalidate(_wardsProvider);
      messenger.showSnackBar(SnackBar(
          content: Text(noFly
              ? 'Đã cấm bay ${ward.name}.'
              : 'Đã cho phép bay ${ward.name}.')));
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(toApiFailure(e).message)));
    } finally {
      if (mounted) setState(() => _busyCode = null);
    }
  }

  @override
  Widget build(BuildContext context) {
    final wards = ref.watch(_wardsProvider);
    return wards.when(
        skipLoadingOnRefresh: true,
        loading: () =>
            const AsyncStateView(loading: true, child: SizedBox.shrink()),
        error: (e, _) => AsyncStateView(
            error: toApiFailure(e),
            onRetry: () => ref.invalidate(_wardsProvider),
            child: const SizedBox.shrink()),
        data: (all) {
          final q = foldVietnamese(_query.trim());
          final list = [
            for (final w in all)
              if ((!_onlyNoFly || w.noFly) &&
                  (q.isEmpty || foldVietnamese(w.name).contains(q)))
                w
          ];
          final banned = all.where((w) => w.noFly).length;
          return Column(children: [
            Padding(
                padding: const EdgeInsets.fromLTRB(16, 12, 16, 0),
                child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      TextField(
                          key: const Key('ward-search'),
                          decoration: const InputDecoration(
                              hintText: 'Tìm phường, xã',
                              prefixIcon: Icon(Icons.search)),
                          onChanged: (v) => setState(() => _query = v)),
                      const SizedBox(height: 8),
                      Wrap(spacing: 8, children: [
                        ChoiceChip(
                            key: const Key('wards-all'),
                            label: Text('Tất cả (${all.length})'),
                            selected: !_onlyNoFly,
                            onSelected: (_) =>
                                setState(() => _onlyNoFly = false)),
                        ChoiceChip(
                            key: const Key('wards-banned'),
                            label: Text('Đang cấm bay ($banned)'),
                            selected: _onlyNoFly,
                            onSelected: (_) =>
                                setState(() => _onlyNoFly = true)),
                      ]),
                    ])),
            Expanded(
                child: RefreshIndicator(
                    onRefresh: () async {
                      ref.invalidate(_wardsProvider);
                      try {
                        await ref.read(_wardsProvider.future);
                      } catch (_) {}
                    },
                    child: ListView.builder(
                        physics: const AlwaysScrollableScrollPhysics(),
                        padding: const EdgeInsets.fromLTRB(16, 8, 16, 24),
                        itemCount: list.length,
                        itemBuilder: (context, i) {
                          final w = list[i];
                          return Card(
                              margin: const EdgeInsets.only(bottom: 8),
                              child: SwitchListTile(
                                  key: Key('ward-${w.code}'),
                                  title: Text(w.name,
                                      style: const TextStyle(
                                          fontWeight: FontWeight.w700)),
                                  subtitle: Text([
                                    w.noFly ? 'Cấm bay' : 'Được phép bay',
                                    if ((w.note ?? '').isNotEmpty) w.note!,
                                    if (w.stations.isNotEmpty)
                                      'Trạm: ${w.stations.join(', ')}',
                                  ].join('\n')),
                                  activeTrackColor: AppColors.danger,
                                  value: w.noFly,
                                  onChanged: _busyCode == null
                                      ? (v) => _toggle(w, v)
                                      : null));
                        }))),
          ]);
        });
  }
}

class _ConfirmDialog extends StatefulWidget {
  const _ConfirmDialog({required this.ward, required this.noFly});
  final Ward ward;
  final bool noFly;
  @override
  State<_ConfirmDialog> createState() => _ConfirmDialogState();
}

class _ConfirmDialogState extends State<_ConfirmDialog> {
  late final _note = TextEditingController(text: widget.ward.note);

  @override
  void dispose() {
    _note.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
          title: Text(widget.noFly
              ? 'Cấm bay ${widget.ward.name}?'
              : 'Cho phép bay ${widget.ward.name}?'),
          content: TextField(
              key: const Key('ward-note'),
              controller: _note,
              maxLength: 300,
              maxLines: 2,
              decoration: const InputDecoration(
                  labelText: 'Ghi chú (lý do, số văn bản)')),
          actions: [
            TextButton(
                onPressed: () => Navigator.pop(context),
                child: const Text('Quay lại')),
            FilledButton(
                key: const Key('ward-confirm'),
                onPressed: () => Navigator.pop(context, _note.text),
                child: const Text('Xác nhận')),
          ]);
}

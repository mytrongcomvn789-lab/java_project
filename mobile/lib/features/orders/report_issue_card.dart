import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../core/network/api_failure.dart';
import '../../core/theme/app_theme.dart';
import '../../core/ui/app_widgets.dart' show InfoCard;
import 'customer_orders_api.dart';

/// Loại sự cố, giống web.
const issueKinds = [
  'Người nhận chưa thể đến lấy',
  'Sai thông tin người nhận',
  'Người nhận báo hàng hỏng, thiếu',
  'Khác',
];

/// Kiện đã tới trạm nhận: người gửi chỉ theo dõi, nhân viên trạm trao kiện và xác nhận. Có vấn đề thì
/// báo sự cố để điều phối xử lý. Server kiểm tra lại quyền, trạng thái và phiên bản (If-Match).
class ReportIssueCard extends ConsumerStatefulWidget {
  const ReportIssueCard(
      {super.key,
      required this.orderId,
      required this.version,
      required this.onReported});
  final String orderId;
  final int version;

  /// Gọi sau khi gửi (thành công hoặc đơn đã đổi) để màn cha tải lại đơn.
  final Future<void> Function() onReported;

  @override
  ConsumerState<ReportIssueCard> createState() => _ReportIssueCardState();
}

class _ReportIssueCardState extends ConsumerState<ReportIssueCard> {
  final _detail = TextEditingController();
  bool _open = false, _busy = false;
  String _kind = issueKinds.first;
  String? _error;

  @override
  void dispose() {
    _detail.dispose();
    super.dispose();
  }

  Future<void> _send() async {
    if (_busy) return;
    final detail = _detail.text.trim();
    if (_kind == 'Khác' && detail.isEmpty) {
      setState(() => _error = 'Hãy mô tả sự cố.');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    final messenger = ScaffoldMessenger.of(context);
    try {
      await ref.read(customerOrdersApiProvider).reportIssue(widget.orderId,
          widget.version, detail.isEmpty ? _kind : '$_kind. $detail');
      messenger.showSnackBar(const SnackBar(
          content: Text(
              'Đã gửi sự cố. Điều phối viên sẽ liên hệ để giao lại hoặc hoàn hàng.')));
      await widget.onReported();
    } catch (e) {
      final failure = toApiFailure(e);
      if (!mounted) return;
      setState(() => _error = failure.message);
      if (failure.kind == FailureKind.versionConflict ||
          failure.kind == FailureKind.stateConflict) {
        await widget.onReported();
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) =>
      InfoCard('Chờ người nhận tới lấy', key: const Key('report-issue-card'), [
        const Text(
            'Kiện đã tới trạm nhận. Nhân viên trạm sẽ xác nhận khi trao kiện, đơn tự chuyển sang Đã giao.',
            style: TextStyle(color: AppColors.textMuted, height: 1.3)),
        if (_error != null)
          Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text(_error!,
                  key: const Key('issue-error'),
                  style: const TextStyle(color: AppColors.danger))),
        const SizedBox(height: 10),
        if (!_open)
          OutlinedButton.icon(
              key: const Key('issue-open'),
              onPressed: () => setState(() => _open = true),
              icon: const Icon(Icons.report_problem_outlined),
              label: const Text('Báo sự cố'))
        else ...[
          Wrap(spacing: 8, runSpacing: 4, children: [
            for (final k in issueKinds)
              ChoiceChip(
                  label: Text(k),
                  selected: _kind == k,
                  onSelected: _busy ? null : (_) => setState(() => _kind = k)),
          ]),
          const SizedBox(height: 8),
          TextField(
              key: const Key('issue-detail'),
              controller: _detail,
              enabled: !_busy,
              maxLength: 400,
              maxLines: 3,
              decoration: InputDecoration(
                  labelText: _kind == 'Khác'
                      ? 'Mô tả sự cố (bắt buộc)'
                      : 'Mô tả thêm (không bắt buộc)')),
          FilledButton(
              key: const Key('issue-send'),
              style: FilledButton.styleFrom(backgroundColor: AppColors.danger),
              onPressed: _busy ? null : _send,
              child: Text(_busy ? 'Đang gửi…' : 'Gửi báo sự cố')),
          TextButton(
              onPressed: _busy ? null : () => setState(() => _open = false),
              child: const Text('Quay lại')),
        ],
      ]);
}

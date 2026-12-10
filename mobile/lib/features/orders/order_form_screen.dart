import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import '../../core/network/api_failure.dart';
import '../../core/theme/app_theme.dart';
import '../../core/ui/app_widgets.dart';
import '../addresses/address_controller.dart';
import 'customer_order_models.dart';
import 'customer_orders_api.dart';
import 'order_detail_controller.dart' show stationsProvider;
import 'order_form_controller.dart';
import 'photo_picker.dart';

/// Tạo đơn mới. Route `/customer/new-order`. Chọn hai địa chỉ từ dữ liệu
/// thật của server; mọi kiểm tra nghiệp vụ do server quyết định.
class OrderFormScreen extends ConsumerStatefulWidget {
  /// [orderId] khác null: SỬA đơn đang chờ duyệt (điền sẵn dữ liệu, gửi `PUT`), không phải tạo mới.
  const OrderFormScreen({super.key, this.orderId});
  final String? orderId;
  @override
  ConsumerState<OrderFormScreen> createState() => _OrderFormScreenState();
}

class _OrderFormScreenState extends ConsumerState<OrderFormScreen> {
  final _form = GlobalKey<FormState>();
  final _desc = TextEditingController();
  final _weight = TextEditingController();
  final _length = TextEditingController();
  final _width = TextEditingController();
  final _height = TextEditingController();
  final _recipientName = TextEditingController();
  final _recipientPhone = TextEditingController();
  final _recipientAddress = TextEditingController();

  /// false: chọn người nhận từ sổ địa chỉ; true: nhập trực tiếp.
  bool _direct = false;

  ApiFailure? _loadError;
  bool _loading = false;

  @override
  void initState() {
    super.initState();
    if (widget.orderId != null) {
      _loading = true;
      Future.microtask(_loadForEdit);
    }
  }
  /// Tải đơn cần sửa rồi điền sẵn. Chỉ đơn còn "Chờ duyệt" mới sửa được (server vẫn kiểm tra lại khi gửi).
  Future<void> _loadForEdit() async {
    try {
      final order =
          await ref.read(customerOrdersApiProvider).getOrder(widget.orderId!);
      if (!mounted) return;
      if (!order.canCancel) {
        setState(() {
          _loading = false;
          _loadError = const ApiFailure(FailureKind.stateConflict,
              'Đơn này không còn ở trạng thái chờ duyệt nên không sửa được.');
        });
        return;
      }
      ref.read(orderFormProvider.notifier).startEdit(order);
      _desc.text = order.package.description;
      _weight.text = _fmtNum(order.package.weightGrams / 1000);
      _length.text = _fmtNum(order.package.lengthCm);
      _width.text = _fmtNum(order.package.widthCm);
      _height.text = _fmtNum(order.package.heightCm);
      setState(() => _loading = false);
    } catch (e) {
      if (mounted) {
        setState(() {
          _loading = false;
          _loadError = toApiFailure(e);
        });
      }
    }
  }

  static String _fmtNum(double v) =>
      v == v.roundToDouble() ? '${v.toInt()}' : '$v';

  @override
  void dispose() {
    for (final c in [
      _desc,
      _weight,
      _length,
      _width,
      _height,
      _recipientName,
      _recipientPhone,
      _recipientAddress
    ]) {
      c.dispose();
    }
    super.dispose();
  }

  double _num(TextEditingController c) =>
      double.parse(c.text.trim().replaceAll(',', '.'));

  Future<void> _submit() async {
    final controller = ref.read(orderFormProvider.notifier);
    if (ref.read(orderFormProvider).submitting) return;
    if (!_form.currentState!.validate()) return;
    final values = OrderFormValues(
        description: _desc.text,
        weightGrams: (_num(_weight) * 1000).round(),
        lengthCm: _num(_length),
        widthCm: _num(_width),
        heightCm: _num(_height),
        recipient: _direct
            ? DirectRecipient(
                name: _recipientName.text.trim(),
                phone: _recipientPhone.text.trim(),
                addressLine: _recipientAddress.text.trim())
            : null);
    final formState = ref.read(orderFormProvider);
    if (formState.pickupAddress == null ||
        (!_direct && formState.address == null) ||
        formState.uploading ||
        formState.hasFailedPhoto) {
      await controller.submit(values);
      return;
    }
    PriceQuote quote;
    try {
      quote = await controller.previewPrice(values);
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(toApiFailure(e).message)));
      }
      return;
    }
    if (!mounted) return;
    final confirmed = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
              title: const Text('Xác nhận giá cước'),
              content: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    if (quote.pickupStationName != null && quote.dropoffStationName != null)
                      Text('Trạm dự kiến: ${quote.pickupStationName} → ${quote.dropoffStationName}'),
                    Text('Loại kiện: ${quote.tierLabel}'),
                    Text('Giữa trạm gửi và trạm nhận: ${quote.distanceKm} km'),
                    Text('Phí cơ bản: ${quote.baseFee} đ'),
                    Text('Phụ phí loại kiện: ${quote.categoryFee} đ'),
                    Text('Phí quãng đường: ${quote.distanceFee} đ'),
                    const SizedBox(height: 8),
                    Text('Tổng dự kiến: ${quote.totalLabel}',
                        style: const TextStyle(fontWeight: FontWeight.bold)),
                    const Text('Đơn giá mỗi km giảm sau mốc 5 và 15 km; tổng cước vẫn tăng theo quãng đường.'),
                  ]),
              actions: [
                TextButton(
                    onPressed: () => Navigator.pop(ctx, false),
                    child: const Text('Sửa lại')),
                FilledButton(
                    onPressed: () => Navigator.pop(ctx, true),
                    child: const Text('Đồng ý gửi đơn')),
              ],
            ));
    if (confirmed != true || !mounted) return;
    final ok = await controller.submit(values);
    if (!ok || !mounted) return;
    final created = ref.read(orderFormProvider).created;
    if (created == null) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(
        content: Text(widget.orderId != null
            ? 'Đã cập nhật đơn.'
            : created.replayed
                ? 'Đơn này đã được tạo trước đó.'
                : 'Đã tạo đơn thành công.')));
    context.go('/customer/orders/${created.order.id}/detail');
  }

  Future<void> _pickAddress({required bool pickup}) async {
    final state = ref.read(orderFormProvider);
    final selected = (pickup ? state.pickupAddress : state.address)?.id;
    final picked = await context.push<Address>(
        '/customer/addresses?pick=1${selected == null ? '' : '&selected=$selected'}');
    if (picked != null) {
      final form = ref.read(orderFormProvider.notifier);
      if (pickup) {
        form.setPickupAddress(picked);
      } else {
        form.setAddress(picked);
      }
    }
  }

  void _photoSheet() => showModalBottomSheet<void>(
      context: context,
      builder: (ctx) => SafeArea(
              child: Column(mainAxisSize: MainAxisSize.min, children: [
            ListTile(
                key: const Key('photo-gallery'),
                leading: const Icon(Icons.photo_library_outlined),
                title: const Text('Chọn từ thư viện'),
                onTap: () {
                  Navigator.of(ctx).pop();
                  ref
                      .read(orderFormProvider.notifier)
                      .addPhoto(PhotoSource.gallery);
                }),
            ListTile(
                key: const Key('photo-camera'),
                leading: const Icon(Icons.photo_camera_outlined),
                title: const Text('Chụp ảnh'),
                onTap: () {
                  Navigator.of(ctx).pop();
                  ref
                      .read(orderFormProvider.notifier)
                      .addPhoto(PhotoSource.camera);
                }),
          ])));

  @override
  Widget build(BuildContext context) {
    final state = ref.watch(orderFormProvider);
    final controller = ref.read(orderFormProvider.notifier);
    final theme = Theme.of(context);
    final busy = state.submitting;
    return Scaffold(
        appBar: AppBar(
            title: Text(widget.orderId != null ? 'Sửa đơn' : 'Tạo đơn mới'),
            leading: widget.orderId == null
                ? null
                : IconButton(
                    tooltip: 'Quay lại',
                    icon: const Icon(Icons.arrow_back),
                    onPressed: () => context
                        .go('/customer/orders/${widget.orderId}/detail'))),
        body: _loading
            ? const Center(
                key: Key('edit-loading'), child: CircularProgressIndicator())
            : _loadError != null
                ? Center(
                    child: Padding(
                        padding: const EdgeInsets.all(24),
                        child:
                            Column(mainAxisSize: MainAxisSize.min, children: [
                          Text(_loadError!.message,
                              key: const Key('edit-load-error'),
                              textAlign: TextAlign.center),
                          const SizedBox(height: 12),
                          FilledButton(
                              key: const Key('edit-back'),
                              onPressed: () => context.go(
                                  '/customer/orders/${widget.orderId}/detail'),
                              child: const Text('Về chi tiết đơn')),
                        ])))
                : AbsorbPointer(
                    absorbing: busy,
                    child: Form(
                        key: _form,
                        child: ListView(
                            padding: const EdgeInsets.all(16),
                            children: [
                              if (state.error != null) _ErrorBox(state.error!),
                              InfoCard('Cách gửi kiện', [
                                for (final m in pickupMethods.entries)
                                  _MethodTile(
                                      key: Key('method-${m.key}'),
                                      icon: m.key == 'HOME_PICKUP'
                                          ? Icons.home_outlined
                                          : Icons.storefront_outlined,
                                      title: m.value,
                                      hint: m.key == 'HOME_PICKUP'
                                          ? 'Nhân viên trạm tới địa chỉ người gửi để nhận kiện.'
                                          : 'Bạn mang kiện tới trạm đã chọn trước khung giờ giao.',
                                      selected: state.pickupMethod == m.key,
                                      onTap: () =>
                                          controller.setPickupMethod(m.key)),
                              ]),
                              InfoCard('Địa chỉ lấy hàng', [
                                ListTile(
                                    key: const Key('pick-pickup-address'),
                                    contentPadding: EdgeInsets.zero,
                                    leading: const Icon(
                                        Icons.location_on_outlined,
                                        color: AppColors.primary),
                                    title: Text(state.pickupAddress == null
                                        ? 'Chọn địa chỉ lấy hàng'
                                        : '${state.pickupAddress!.label} · ${state.pickupAddress!.recipientName}'),
                                    subtitle: state.pickupAddress == null
                                        ? null
                                        : Text(
                                            '${state.pickupAddress!.phone}\n${state.pickupAddress!.addressLine}'),
                                    isThreeLine: state.pickupAddress != null,
                                    trailing: const Icon(Icons.chevron_right),
                                    onTap: () => _pickAddress(pickup: true)),
                                if (state.pickupMethod == 'DROP_OFF')
                                  _stationPicker(state, controller),
                              ]),
                              InfoCard('Thông tin người nhận', [
                                SegmentedButton<bool>(
                                    key: const Key('recipient-mode'),
                                    showSelectedIcon: false,
                                    segments: const [
                                      ButtonSegment(
                                          value: false,
                                          label: Text('Từ sổ địa chỉ')),
                                      ButtonSegment(
                                          value: true,
                                          label: Text('Nhập trực tiếp')),
                                    ],
                                    selected: {_direct},
                                    onSelectionChanged: (s) =>
                                        setState(() => _direct = s.first)),
                                const SizedBox(height: 8),
                                if (_direct) ..._recipientFields() else
                                ListTile(
                                    key: const Key('pick-address'),
                                    contentPadding: EdgeInsets.zero,
                                    leading: const Icon(
                                        Icons.location_on_outlined,
                                        color: AppColors.primary),
                                    title: Text(state.address == null
                                        ? 'Chọn địa chỉ người nhận'
                                        : '${state.address!.label} · ${state.address!.recipientName}'),
                                    subtitle: state.address == null
                                        ? null
                                        : Text(
                                            '${state.address!.phone}\n${state.address!.addressLine}'),
                                    isThreeLine: state.address != null,
                                    trailing: const Icon(Icons.chevron_right),
                                    onTap: () => _pickAddress(pickup: false)),
                              ]),
                              InfoCard('Gói hàng', [
                                TextFormField(
                                    key: const Key('package-description'),
                                    controller: _desc,
                                    maxLength: 500,
                                    decoration: const InputDecoration(
                                        labelText: 'Mô tả gói hàng'),
                                    validator: (v) =>
                                        AddressValidation.required(v,
                                            name: 'Mô tả gói hàng')),
                                const SizedBox(height: 4),
                                _numberField(_weight, 'Khối lượng (kg)',
                                    'package-weight',
                                    max: maxWeightKg),
                                const SizedBox(height: 10),
                                Wrap(spacing: 8, runSpacing: 4, children: [
                                  for (final s in packageSizes)
                                    ChoiceChip(
                                        key: Key('size-${s.code}'),
                                        label: Text(
                                            '${s.label} · ${s.length}×${s.width}×${s.height}'),
                                        selected: _length.text == '${s.length}' &&
                                            _width.text == '${s.width}' &&
                                            _height.text == '${s.height}',
                                        onSelected: (_) => setState(() {
                                              _length.text = '${s.length}';
                                              _width.text = '${s.width}';
                                              _height.text = '${s.height}';
                                            })),
                                ]),
                                Row(children: [
                                  Expanded(
                                      child: _numberField(_length, 'Dài (cm)',
                                          'package-length')),
                                  const SizedBox(width: 8),
                                  Expanded(
                                      child: _numberField(_width, 'Rộng (cm)',
                                          'package-width')),
                                  const SizedBox(width: 8),
                                  Expanded(
                                      child: _numberField(_height, 'Cao (cm)',
                                          'package-height')),
                                ]),
                              ]),
                              InfoCard('Ảnh gói hàng', [
                                Text('Tùy chọn, tối đa $maxPackagePhotos ảnh.',
                                    style: const TextStyle(
                                        color: AppColors.textMuted,
                                        fontSize: 13)),
                                const SizedBox(height: 10),
                                if (state.keptPhotoIds.isNotEmpty)
                                  Padding(
                                      padding:
                                          const EdgeInsets.only(bottom: 10),
                                      child: Wrap(
                                          spacing: 8,
                                          runSpacing: 4,
                                          children: [
                                            for (var i = 0;
                                                i < state.keptPhotoIds.length;
                                                i++)
                                              InputChip(
                                                  key: Key(
                                                      'kept-photo-${state.keptPhotoIds[i]}'),
                                                  avatar: const Icon(
                                                      Icons.image_outlined,
                                                      size: 18),
                                                  label: Text(
                                                      'Ảnh hiện có ${i + 1}'),
                                                  onDeleted: () => controller
                                                      .removeKeptPhoto(state
                                                          .keptPhotoIds[i])),
                                          ])),
                                _photos(state, controller),
                                if (state.photoError != null)
                                  Padding(
                                      padding: const EdgeInsets.only(top: 8),
                                      child: Text(state.photoError!,
                                          key: const Key('photo-error'),
                                          style: TextStyle(
                                              color: theme.colorScheme.error))),
                              ]),
                              InfoCard('Giá cước', [
                                const Text(
                                    'Hệ thống sẽ tính giá theo loại kiện và quãng đường. Bạn xem và xác nhận giá trước khi gửi đơn.'),
                              ]),
                            ]))),
        bottomNavigationBar: (_loading || _loadError != null)
            ? null
            : BottomActionBar(
                child: FilledButton(
                    key: const Key('submit-order'),
                    // Vô hiệu hóa khi đang gửi hoặc ảnh đang tải: chặn bấm đúp.
                    onPressed: busy || state.uploading ? null : _submit,
                    child: busy
                        ? const SizedBox(
                            width: 20,
                            height: 20,
                            child: CircularProgressIndicator(strokeWidth: 2))
                        : Text(state.error?.outcomeUnknown == true ||
                                state.error?.kind == FailureKind.offline
                            ? 'Gửi lại'
                            : widget.orderId != null
                                ? 'Lưu thay đổi'
                                : 'Tạo đơn'))));
  }

  Widget _stationPicker(
      OrderFormState state, OrderFormController controller) {
    final pickup = state.pickupAddress;
    if (pickup == null) {
      return const Text('Chọn địa chỉ lấy hàng để xem các trạm gần bạn.',
          style: TextStyle(color: AppColors.textMuted, fontSize: 13));
    }
    final stations = ref.watch(stationsProvider).valueOrNull;
    if (stations == null) {
      return const Text('Đang tải danh sách trạm…',
          style: TextStyle(color: AppColors.textMuted, fontSize: 13));
    }
    final near = stationsNear(stations, pickup.latitude, pickup.longitude);
    if (near.isEmpty) return const SizedBox.shrink();
    final selected = near.any((n) => n.station.id == state.dropOffStationId)
        ? state.dropOffStationId!
        : near.first.station.id;
    return Padding(
        padding: const EdgeInsets.only(top: 8),
        child: DropdownButtonFormField<String>(
            key: Key('dropoff-station-$selected'),
            initialValue: selected,
            isExpanded: true,
            decoration:
                const InputDecoration(labelText: 'Trạm bạn mang kiện đến'),
            items: [
              for (final (i, n) in near.indexed)
                DropdownMenuItem(
                    value: n.station.id,
                    child: Text(
                        '${n.station.name} · ${n.km.toStringAsFixed(1)} km${i == 0 ? ' (gần nhất)' : ''}',
                        overflow: TextOverflow.ellipsis)),
            ],
            onChanged: (id) {
              if (id != null) controller.setDropOffStation(id);
            }));
  }

  List<Widget> _recipientFields() => [
        TextFormField(
            key: const Key('recipient-name'),
            controller: _recipientName,
            maxLength: 500,
            decoration: const InputDecoration(
                labelText: 'Tên người nhận', counterText: ''),
            validator: (v) =>
                AddressValidation.required(v, name: 'Tên người nhận')),
        const SizedBox(height: 8),
        TextFormField(
            key: const Key('recipient-phone'),
            controller: _recipientPhone,
            keyboardType: TextInputType.phone,
            decoration: const InputDecoration(labelText: 'Số điện thoại'),
            validator: (v) =>
                RegExp(r'^\+?[0-9]{9,15}$').hasMatch(v?.trim() ?? '')
                    ? null
                    : 'Số điện thoại gồm 9–15 chữ số.'),
        const SizedBox(height: 8),
        TextFormField(
            key: const Key('recipient-address'),
            controller: _recipientAddress,
            maxLength: 500,
            decoration: const InputDecoration(
                labelText: 'Địa chỉ giao hàng',
                helperText: 'Số nhà, đường, phường, TP.HCM',
                counterText: ''),
            validator: (v) =>
                AddressValidation.required(v, name: 'Địa chỉ giao hàng')),
      ];

  Widget _numberField(TextEditingController c, String label, String key,
          {double? max}) =>
      Padding(
          padding: const EdgeInsets.only(top: 8),
          child: TextFormField(
              key: Key(key),
              controller: c,
              keyboardType:
                  const TextInputType.numberWithOptions(decimal: true),
              inputFormatters: [
                FilteringTextInputFormatter.allow(RegExp(r'[0-9.,]'))
              ],
              decoration: InputDecoration(labelText: label),
              validator: (v) {
                final t = v?.trim().replaceAll(',', '.') ?? '';
                if (t.isEmpty) return 'Cần nhập.';
                final n = double.tryParse(t);
                if (n == null || n.isNaN || n.isInfinite || n <= 0) {
                  return 'Phải lớn hơn 0.';
                }
                if (max != null && n > max) {
                  return 'Tối đa ${_fmtNum(max)} kg.';
                }
                return null;
              }));

  Widget _photos(OrderFormState state, OrderFormController controller) =>
      Wrap(spacing: 8, runSpacing: 8, children: [
        for (final p in state.photos)
          _PhotoTile(
              photo: p,
              onRemove: () => controller.removePhoto(p.id),
              onRetry: () => controller.retryPhoto(p.id)),
        if (state.photos.length + state.keptPhotoIds.length < maxPackagePhotos)
          InkWell(
              key: const Key('add-photo'),
              borderRadius: BorderRadius.circular(16),
              onTap: _photoSheet,
              child: Container(
                  width: 88,
                  height: 88,
                  decoration: BoxDecoration(
                      color: StatusPalette.active.background
                          .withValues(alpha: 0.5),
                      border: Border.all(
                          color: AppColors.primary.withValues(alpha: 0.5)),
                      borderRadius: BorderRadius.circular(16)),
                  child: const Icon(Icons.add_a_photo_outlined,
                      color: AppColors.primary))),
      ]);
}

class _MethodTile extends StatelessWidget {
  const _MethodTile(
      {super.key,
      required this.icon,
      required this.title,
      required this.hint,
      required this.selected,
      required this.onTap});
  final IconData icon;
  final String title, hint;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => Semantics(
      selected: selected,
      child: ListTile(
          contentPadding: EdgeInsets.zero,
          leading: Icon(icon,
              color: selected ? AppColors.primary : AppColors.textMuted),
          title: Text(title,
              style: const TextStyle(fontWeight: FontWeight.w700)),
          subtitle: Text(hint),
          trailing: Icon(
              selected
                  ? Icons.radio_button_checked
                  : Icons.radio_button_unchecked,
              color: selected ? AppColors.primary : AppColors.textMuted),
          onTap: onTap));
}

class _PhotoTile extends StatelessWidget {
  const _PhotoTile(
      {required this.photo, required this.onRemove, required this.onRetry});
  final PhotoAttachment photo;
  final VoidCallback onRemove, onRetry;

  @override
  Widget build(BuildContext context) => SizedBox(
      width: 88,
      height: 88,
      child: Stack(fit: StackFit.expand, children: [
        ClipRRect(
            borderRadius: BorderRadius.circular(8),
            child: Image.memory(photo.bytes,
                fit: BoxFit.cover,
                errorBuilder: (_, __, ___) => const ColoredBox(
                    color: Colors.black12, child: Icon(Icons.broken_image)))),
        if (photo.status == PhotoStatus.uploading)
          const ColoredBox(
              color: Colors.black38,
              child: Center(
                  child: SizedBox(
                      width: 24,
                      height: 24,
                      child: CircularProgressIndicator(strokeWidth: 2)))),
        if (photo.status == PhotoStatus.failed)
          ColoredBox(
              color: Colors.black54,
              child: Tooltip(
                  message: photo.failure?.message ?? 'Tải ảnh không thành công',
                  child: IconButton(
                      key: Key('retry-photo-${photo.id}'),
                      onPressed: onRetry,
                      color: Colors.white,
                      icon: const Icon(Icons.refresh)))),
        Positioned(
            top: 0,
            right: 0,
            child: InkWell(
                key: Key('remove-photo-${photo.id}'),
                onTap: onRemove,
                child: const CircleAvatar(
                    radius: 11,
                    backgroundColor: Colors.black54,
                    child: Icon(Icons.close, size: 14, color: Colors.white)))),
      ]));
}

class _ErrorBox extends StatelessWidget {
  const _ErrorBox(this.failure);
  final ApiFailure failure;
  @override
  Widget build(BuildContext context) {
    final hint = switch (failure.kind) {
      FailureKind.offline =>
        'Đơn CHƯA được tạo. Kiểm tra mạng rồi bấm "Gửi lại".',
      FailureKind.timeout =>
        'Có thể đơn đã được tạo. Bấm "Gửi lại" là an toàn (không tạo trùng) hoặc kiểm tra danh sách đơn.',
      _ => null,
    };
    return Container(
        key: const Key('form-error'),
        margin: const EdgeInsets.only(bottom: 12),
        padding: const EdgeInsets.all(12),
        decoration: BoxDecoration(
            color: StatusPalette.failed.background,
            borderRadius: BorderRadius.circular(AppRadii.button)),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(failure.message),
          if (hint != null) ...[const SizedBox(height: 4), Text(hint)],
        ]));
  }
}

import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import '../../core/network/api_failure.dart';
import '../../core/theme/app_theme.dart';
import '../../core/ui/app_widgets.dart';
import '../../core/ui/async_state_view.dart';
import '../auth/screens.dart' show signOut;
import '../auth/session.dart';
import '../manager/airspace_tab.dart';
import '../manager/manager_screens.dart' show AuditTab;

/// Màn hình quản trị viên (đồng bộ với web): tài khoản, vai trò và quyền, cấu hình, vùng cấm bay, nhật ký.
/// Quyền và quy tắc đều do backend kiểm tra; app chỉ hiện đúng thông báo server trả về.
const roleNames = {
  'CUSTOMER': 'Khách hàng',
  'DISPATCHER': 'Điều phối viên',
  'STATION_OPERATOR': 'Nhân viên trạm',
  'LOGISTICS_MANAGER': 'Quản lý hậu cần',
  'SYSTEM_ADMIN': 'Quản trị viên',
};

Dio _dio(Ref ref) => ref.read(sessionProvider).api;

typedef Json = Map<String, dynamic>;

final accountSearchProvider = StateProvider.autoDispose<String>((ref) => '');
final accountPageProvider = StateProvider.autoDispose<int>((ref) => 1);

final accountsProvider = FutureProvider.autoDispose<Json>((ref) {
  final search = ref.watch(accountSearchProvider);
  final page = ref.watch(accountPageProvider);
  return guardApi(() async => (await _dio(ref).get<Json>('/v1/admin/accounts',
          queryParameters: {'page': page, 'pageSize': 20, if (search.isNotEmpty) 'search': search}))
      .data!);
});

final rolesProvider = FutureProvider.autoDispose<Json>(
    (ref) => guardApi(() async => (await _dio(ref).get<Json>('/v1/admin/roles')).data!));

final settingsProvider = FutureProvider.autoDispose<List<Json>>((ref) => guardApi(() async =>
    ((await _dio(ref).get<Json>('/v1/admin/settings')).data!['settings'] as List).cast<Json>()));

void _snack(BuildContext context, String text) => ScaffoldMessenger.of(context)
  ..hideCurrentSnackBar()
  ..showSnackBar(SnackBar(content: Text(text)));

Widget _async<T>(AsyncValue<T> value, VoidCallback retry, Widget Function(T) data) => value.when(
    skipLoadingOnRefresh: true,
    loading: () => const AsyncStateView(loading: true, child: SizedBox.shrink()),
    error: (e, _) => AsyncStateView(error: toApiFailure(e), onRetry: retry, child: const SizedBox.shrink()),
    data: data);

class AdminHomeScreen extends ConsumerStatefulWidget {
  const AdminHomeScreen({super.key});
  @override
  ConsumerState<AdminHomeScreen> createState() => _AdminHomeScreenState();
}

class _AdminHomeScreenState extends ConsumerState<AdminHomeScreen> {
  int _tab = 0;

  @override
  Widget build(BuildContext context) {
    const titles = ['Tài khoản', 'Vai trò & quyền', 'Cấu hình', 'Vùng cấm bay', 'Nhật ký'];
    return Scaffold(
        backgroundColor: AppColors.background,
        appBar: AppBar(title: Text(titles[_tab], key: const Key('admin-title')), actions: [
          IconButton(
              key: const Key('admin-profile'),
              tooltip: 'Hồ sơ',
              onPressed: () => context.go('/profile'),
              icon: const Icon(Icons.person_outline)),
          IconButton(
              key: const Key('logout'),
              tooltip: 'Đăng xuất',
              onPressed: () => signOut(ref),
              icon: const Icon(Icons.logout)),
        ]),
        body: switch (_tab) {
          0 => const _AccountsTab(),
          1 => const _RolesTab(),
          2 => const _SettingsTab(),
          3 => const AirspaceTab(),
          _ => const AuditTab(),
        },
        bottomNavigationBar: AppBottomNav(
            selectedIndex: _tab,
            items: const [
              NavItem(Icons.group_outlined, 'Tài khoản', key: Key('nav-accounts')),
              NavItem(Icons.verified_user_outlined, 'Vai trò', key: Key('nav-roles')),
              NavItem(Icons.settings_outlined, 'Cấu hình', key: Key('nav-settings')),
              NavItem(Icons.not_listed_location_outlined, 'Cấm bay', key: Key('nav-airspace')),
              NavItem(Icons.fact_check_outlined, 'Nhật ký', key: Key('nav-audit')),
            ],
            onTap: (i) => setState(() => _tab = i)));
  }
}

class _AccountsTab extends ConsumerWidget {
  const _AccountsTab();

  Future<void> _edit(BuildContext context, WidgetRef ref, [Json? account]) async {
    final saved = await showDialog<bool>(context: context, builder: (_) => _AccountDialog(account));
    if (saved == true) ref.invalidate(accountsProvider);
  }

  Future<void> _toggle(BuildContext context, WidgetRef ref, Json a) async {
    final enabled = a['enabled'] == true;
    final ok = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
                title: Text(enabled ? 'Khóa tài khoản?' : 'Mở khóa tài khoản?'),
                content: Text('${a['fullName']} · ${a['email']}'),
                actions: [
                  TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Thôi')),
                  FilledButton(
                      key: const Key('account-toggle-confirm'),
                      onPressed: () => Navigator.pop(ctx, true),
                      child: Text(enabled ? 'Khóa' : 'Mở khóa')),
                ]));
    if (ok != true || !context.mounted) return;
    try {
      await guardApi(() => ref
          .read(sessionProvider)
          .api
          .patch<void>('/v1/admin/accounts/${a['id']}/status', data: {'enabled': !enabled}));
      ref.invalidate(accountsProvider);
    } on ApiFailure catch (f) {
      if (context.mounted) _snack(context, f.message);
    }
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final page = ref.watch(accountPageProvider);
    return Column(children: [
      Padding(
          padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
          child: Row(children: [
            Expanded(
                child: TextField(
                    key: const Key('account-search'),
                    textInputAction: TextInputAction.search,
                    decoration: const InputDecoration(
                        hintText: 'Tìm tên, email, số điện thoại', prefixIcon: Icon(Icons.search)),
                    onSubmitted: (v) {
                      ref.read(accountPageProvider.notifier).state = 1;
                      ref.read(accountSearchProvider.notifier).state = v.trim();
                    })),
            const SizedBox(width: 8),
            IconButton.filled(
                key: const Key('account-add'),
                tooltip: 'Thêm tài khoản',
                onPressed: () => _edit(context, ref),
                icon: const Icon(Icons.person_add_alt)),
          ])),
      Expanded(
          child: _async(ref.watch(accountsProvider), () => ref.invalidate(accountsProvider), (data) {
        final items = (data['items'] as List).cast<Json>();
        final total = data['total'] as int;
        return ListView(padding: const EdgeInsets.all(16), children: [
          Text('$total tài khoản', style: const TextStyle(color: AppColors.textMuted)),
          for (final a in items)
            Card(
                child: ListTile(
                    key: Key('account-${a['email']}'),
                    title: Text(a['fullName'] as String? ?? ''),
                    subtitle: Text(
                        '${a['email']}\n${roleNames[a['role']] ?? a['role']}${a['enabled'] == true ? '' : ' · ĐÃ KHÓA'}'),
                    isThreeLine: true,
                    onTap: () => _edit(context, ref, a),
                    trailing: IconButton(
                        tooltip: a['enabled'] == true ? 'Khóa' : 'Mở khóa',
                        icon: Icon(a['enabled'] == true ? Icons.lock_open : Icons.lock,
                            color: a['enabled'] == true ? AppColors.primary : AppColors.danger),
                        onPressed: () => _toggle(context, ref, a)))),
          if (total > 20)
            Row(mainAxisAlignment: MainAxisAlignment.center, children: [
              TextButton(
                  onPressed: page > 1 ? () => ref.read(accountPageProvider.notifier).state-- : null,
                  child: const Text('Trang trước')),
              Text('$page'),
              TextButton(
                  onPressed: page * 20 < total ? () => ref.read(accountPageProvider.notifier).state++ : null,
                  child: const Text('Trang sau')),
            ]),
        ]);
      })),
    ]);
  }
}

class _AccountDialog extends ConsumerStatefulWidget {
  const _AccountDialog(this.account);
  final Json? account;
  @override
  ConsumerState<_AccountDialog> createState() => _AccountDialogState();
}

class _AccountDialogState extends ConsumerState<_AccountDialog> {
  late final _name = TextEditingController(text: widget.account?['fullName'] as String?);
  late final _email = TextEditingController(text: widget.account?['email'] as String?);
  late final _phone = TextEditingController(text: widget.account?['phone'] as String?);
  final _password = TextEditingController();
  late String _role = widget.account?['role'] as String? ?? 'CUSTOMER';
  String? _error;
  bool _busy = false;

  @override
  void dispose() {
    for (final c in [_name, _email, _phone, _password]) {
      c.dispose();
    }
    super.dispose();
  }

  Future<void> _save() async {
    setState(() {
      _busy = true;
      _error = null;
    });
    final api = ref.read(sessionProvider).api;
    final body = {'fullName': _name.text.trim(), 'phone': _phone.text.trim(), 'role': _role};
    try {
      await guardApi(() => widget.account == null
          ? api.post<void>('/v1/admin/accounts',
              data: {...body, 'email': _email.text.trim(), 'password': _password.text})
          : api.put<void>('/v1/admin/accounts/${widget.account!['id']}', data: body));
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
    final creating = widget.account == null;
    return AlertDialog(
        title: Text(creating ? 'Thêm tài khoản' : 'Sửa tài khoản'),
        content: SingleChildScrollView(
            child: Column(mainAxisSize: MainAxisSize.min, children: [
          TextField(
              key: const Key('account-name'),
              controller: _name,
              decoration: const InputDecoration(labelText: 'Họ tên')),
          if (creating)
            TextField(
                key: const Key('account-email'),
                controller: _email,
                keyboardType: TextInputType.emailAddress,
                decoration: const InputDecoration(labelText: 'Email')),
          TextField(
              key: const Key('account-phone'),
              controller: _phone,
              keyboardType: TextInputType.phone,
              decoration: const InputDecoration(labelText: 'Số điện thoại')),
          DropdownButtonFormField<String>(
              initialValue: _role,
              decoration: const InputDecoration(labelText: 'Vai trò'),
              items: [
                for (final e in roleNames.entries) DropdownMenuItem(value: e.key, child: Text(e.value))
              ],
              onChanged: (v) => _role = v!),
          if (creating)
            TextField(
                key: const Key('account-password'),
                controller: _password,
                obscureText: true,
                decoration: const InputDecoration(labelText: 'Mật khẩu')),
          if (_error != null)
            Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Text(_error!, style: const TextStyle(color: AppColors.danger))),
        ])),
        actions: [
          TextButton(onPressed: _busy ? null : () => Navigator.pop(context), child: const Text('Hủy')),
          FilledButton(
              key: const Key('account-save'),
              onPressed: _busy ? null : _save,
              child: Text(_busy ? 'Đang lưu…' : 'Lưu')),
        ]);
  }
}

class _RolesTab extends ConsumerWidget {
  const _RolesTab();

  Future<void> _set(BuildContext context, WidgetRef ref, Json role, Set<String> permissions) async {
    try {
      await guardApi(() => ref.read(sessionProvider).api.put<void>(
          '/v1/admin/roles/${role['role']}/permissions',
          data: {'permissions': permissions.toList()}));
    } on ApiFailure catch (f) {
      if (context.mounted) _snack(context, f.message);
    }
    ref.invalidate(rolesProvider);
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) =>
      _async(ref.watch(rolesProvider), () => ref.invalidate(rolesProvider), (data) {
        final all = (data['permissions'] as List).cast<Json>();
        return ListView(padding: const EdgeInsets.all(16), children: [
          for (final r in (data['roles'] as List).cast<Json>())
            Card(
                child: ExpansionTile(
                    key: Key('role-${r['role']}'),
                    title: Text(r['displayName'] as String? ?? '${r['role']}'),
                    subtitle: Text(
                        '${r['userCount']} người · ${(r['permissions'] as List).length} quyền${r['locked'] == true ? ' · khóa' : ''}'),
                    children: [
                  for (final p in all)
                    CheckboxListTile(
                        dense: true,
                        title: Text(p['label'] as String? ?? '${p['code']}'),
                        subtitle: Text(p['group'] as String? ?? ''),
                        value: (r['permissions'] as List).contains(p['code']),
                        onChanged: r['locked'] == true
                            ? null
                            : (on) {
                                final next = (r['permissions'] as List).cast<String>().toSet();
                                on == true ? next.add(p['code'] as String) : next.remove(p['code']);
                                _set(context, ref, r, next);
                              }),
                ])),
        ]);
      });
}

class _SettingsTab extends ConsumerStatefulWidget {
  const _SettingsTab();
  @override
  ConsumerState<_SettingsTab> createState() => _SettingsTabState();
}

class _SettingsTabState extends ConsumerState<_SettingsTab> {
  final _changed = <String, String>{};
  bool _busy = false;

  Future<void> _save() async {
    setState(() => _busy = true);
    try {
      await guardApi(() =>
          ref.read(sessionProvider).api.put<void>('/v1/admin/settings', data: {'values': _changed}));
      _changed.clear();
      ref.invalidate(settingsProvider);
      if (mounted) _snack(context, 'Đã lưu cấu hình.');
    } on ApiFailure catch (f) {
      if (mounted) _snack(context, f.message);
    }
    if (mounted) setState(() => _busy = false);
  }

  @override
  Widget build(BuildContext context) =>
      _async(ref.watch(settingsProvider), () => ref.invalidate(settingsProvider), (items) {
        return ListView(padding: const EdgeInsets.all(16), children: [
          for (final s in items)
            Padding(
                padding: const EdgeInsets.only(bottom: 12),
                child: s['type'] == 'BOOLEAN'
                    ? SwitchListTile(
                        title: Text(s['label'] as String),
                        subtitle: Text(s['description'] as String? ?? ''),
                        value: (_changed[s['key']] ?? s['value']) == 'true',
                        onChanged: (v) => setState(() => _changed[s['key'] as String] = '$v'))
                    : TextFormField(
                        key: Key('setting-${s['key']}'),
                        initialValue: _changed[s['key']] ?? s['value'] as String?,
                        keyboardType: s['type'] == 'INT' ? TextInputType.number : TextInputType.text,
                        decoration: InputDecoration(
                            labelText: s['label'] as String,
                            helperText: s['description'] as String?,
                            helperMaxLines: 3),
                        onChanged: (v) => setState(() => _changed[s['key'] as String] = v))),
          FilledButton(
              key: const Key('settings-save'),
              onPressed: _busy || _changed.isEmpty ? null : _save,
              child: Text(_busy ? 'Đang lưu…' : 'Lưu cấu hình')),
        ]);
      });
}

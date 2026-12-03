// iOS 应用 UI：底部 5 个入口 + 设备详情、白名单、规则、记录、发现与设置。
library;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:webview_flutter/webview_flutter.dart';

import '../data/csv_codec.dart';
import '../data/database.dart';
import '../data/net/vz_http_client.dart';
import '../data/net/vz_private_whitelist_client.dart';
import '../data/protocol/parsers.dart';
import '../data/secure_credential_store.dart';
import '../domain/models.dart';
import '../domain/validation.dart';

class LprApp extends StatelessWidget {
  final AppDatabase database;
  final SecureCredentialStore credentials;

  const LprApp({super.key, required this.database, required this.credentials});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: '车牌识别配置助手',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: const Color(0xFF0B6E99)),
        useMaterial3: true,
      ),
      home: LprShell(database: database, credentials: credentials),
    );
  }
}

class LprShell extends StatefulWidget {
  final AppDatabase database;
  final SecureCredentialStore credentials;

  const LprShell({super.key, required this.database, required this.credentials});

  @override
  State<LprShell> createState() => _LprShellState();
}

class _LprShellState extends State<LprShell> {
  int _index = 0;

  @override
  Widget build(BuildContext context) {
    final pages = <Widget>[
      DevicesScreen(database: widget.database, credentials: widget.credentials),
      WhitelistScreen(
        database: widget.database,
        credentials: widget.credentials,
      ),
      RulesScreen(database: widget.database),
      RecordsScreen(database: widget.database),
      MoreScreen(database: widget.database, credentials: widget.credentials),
    ];
    return Scaffold(
      body: pages[_index],
      bottomNavigationBar: NavigationBar(
        selectedIndex: _index,
        onDestinationSelected: (value) => setState(() => _index = value),
        destinations: const [
          NavigationDestination(
            icon: Icon(Icons.router_outlined),
            label: '设备',
          ),
          NavigationDestination(
            icon: Icon(Icons.format_list_bulleted_outlined),
            label: '白名单',
          ),
          NavigationDestination(
            icon: Icon(Icons.rule_folder_outlined),
            label: '规则',
          ),
          NavigationDestination(
            icon: Icon(Icons.history_outlined),
            label: '记录',
          ),
          NavigationDestination(icon: Icon(Icons.more_horiz), label: '更多'),
        ],
      ),
    );
  }
}

void _showMessage(BuildContext context, String message) {
  ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
}

Future<void> _showErrorDialog(BuildContext context, String title, String body) {
  return showDialog<void>(
    context: context,
    builder: (context) => AlertDialog(
      title: Text(title),
      content: SingleChildScrollView(child: Text(body)),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(context),
          child: const Text('知道了'),
        ),
      ],
    ),
  );
}

String _formatTime(DateTime? value) {
  if (value == null) return '—';
  return value.toLocal().toString().substring(0, 19).replaceFirst('T', ' ');
}

// ---------------------------------------------------------------------------
// 设备
// ---------------------------------------------------------------------------

class DevicesScreen extends StatefulWidget {
  final AppDatabase database;
  final SecureCredentialStore credentials;

  const DevicesScreen({
    super.key,
    required this.database,
    required this.credentials,
  });

  @override
  State<DevicesScreen> createState() => _DevicesScreenState();
}

class _DevicesScreenState extends State<DevicesScreen> {
  List<Device> _devices = [];
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    _reload();
  }

  Future<void> _reload() async {
    final devices = await widget.database.listDevices();
    if (!mounted) return;
    setState(() {
      _devices = devices;
      _loading = false;
    });
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('一体机设备')),
      floatingActionButton: FloatingActionButton(
        onPressed: () async {
          final saved = await showDialog<bool>(
            context: context,
            builder: (context) => DeviceEditorDialog(
              database: widget.database,
              credentials: widget.credentials,
            ),
          );
          if (saved == true) _reload();
        },
        child: const Icon(Icons.add),
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : _devices.isEmpty
          ? const Center(child: Text('还没有设备，点右下角添加吧'))
          : ListView.separated(
              itemCount: _devices.length,
              separatorBuilder: (_, __) => const Divider(height: 1),
              itemBuilder: (context, index) {
                final device = _devices[index];
                return ListTile(
                  leading: Icon(
                    device.status == DeviceStatus.online
                        ? Icons.router
                        : Icons.router_outlined,
                    color: device.status == DeviceStatus.online
                        ? Colors.green
                        : null,
                  ),
                  title: Text(device.name.isEmpty ? device.host : device.name),
                  subtitle: Text(
                    '${device.host}:${device.httpPort} · ${device.status.name}',
                  ),
                  trailing: const Icon(Icons.chevron_right),
                  onTap: () async {
                    await Navigator.of(context).push(
                      MaterialPageRoute<void>(
                        builder: (context) => DeviceDetailScreen(
                          device: device,
                          database: widget.database,
                          credentials: widget.credentials,
                        ),
                      ),
                    );
                    _reload();
                  },
                );
              },
            ),
    );
  }
}

class DeviceEditorDialog extends StatefulWidget {
  final AppDatabase database;
  final SecureCredentialStore credentials;
  final Device? device;

  const DeviceEditorDialog({
    super.key,
    required this.database,
    required this.credentials,
    this.device,
  });

  @override
  State<DeviceEditorDialog> createState() => _DeviceEditorDialogState();
}

class _DeviceEditorDialogState extends State<DeviceEditorDialog> {
  late final TextEditingController _name;
  late final TextEditingController _host;
  late final TextEditingController _port;
  late final TextEditingController _username;
  late final TextEditingController _password;
  String? _error;

  @override
  void initState() {
    super.initState();
    final device = widget.device;
    _name = TextEditingController(text: device?.name ?? '');
    _host = TextEditingController(text: device?.host ?? '');
    _port = TextEditingController(text: '${device?.httpPort ?? 80}');
    _username = TextEditingController(text: device?.username ?? 'admin');
    _password = TextEditingController();
  }

  Future<void> _save() async {
    final host = _host.text.trim();
    final port = int.tryParse(_port.text.trim()) ?? 0;
    final name = _name.text.trim();
    if (name.isEmpty || name.length > 64) {
      setState(() => _error = '设备名称需为 1–64 个字符');
      return;
    }
    if (!isStrictIpv4(host)) {
      setState(() => _error = '主机必须是严格 IPv4 地址');
      return;
    }
    if (!CredentialHostGuard.allows(host)) {
      setState(() => _error = '只允许配置内网地址');
      return;
    }
    if (port < 1 || port > 65535) {
      setState(() => _error = 'HTTP 端口需在 1..65535');
      return;
    }
    final now = DateTime.now();
    final device = widget.device;
    final target = Device(
      id: device?.id ?? widget.database.newId(),
      name: _name.text.trim(),
      host: host,
      httpPort: port,
      username: _username.text.trim(),
      createdAt: device?.createdAt ?? now,
      updatedAt: now,
      status: device?.status ?? DeviceStatus.unknown,
      capabilities: device?.capabilities ?? const CapabilitySet(),
    );
    await widget.database.saveDevice(target);
    await widget.credentials.save(target, _password.text);
    if (mounted) Navigator.of(context).pop(true);
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: Text(widget.device == null ? '添加设备' : '编辑设备'),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            TextField(
              controller: _name,
              decoration: const InputDecoration(labelText: '设备名称'),
            ),
            TextField(
              controller: _host,
              decoration: const InputDecoration(labelText: 'IP 地址'),
              keyboardType: TextInputType.number,
            ),
            TextField(
              controller: _port,
              decoration: const InputDecoration(labelText: 'HTTP 端口'),
              keyboardType: TextInputType.number,
            ),
            TextField(
              controller: _username,
              decoration: const InputDecoration(labelText: '用户名'),
            ),
            TextField(
              controller: _password,
              decoration: const InputDecoration(labelText: '密码（存 Keychain）'),
              obscureText: true,
            ),
            if (_error != null)
              Padding(
                padding: const EdgeInsets.only(top: 12),
                child: Text(_error!, style: const TextStyle(color: Colors.red)),
              ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(context, false),
          child: const Text('取消'),
        ),
        FilledButton(onPressed: _save, child: const Text('保存')),
      ],
    );
  }
}

class DeviceDetailScreen extends StatefulWidget {
  final Device device;
  final AppDatabase database;
  final SecureCredentialStore credentials;

  const DeviceDetailScreen({
    super.key,
    required this.device,
    required this.database,
    required this.credentials,
  });

  @override
  State<DeviceDetailScreen> createState() => _DeviceDetailScreenState();
}

class _DeviceDetailScreenState extends State<DeviceDetailScreen> {
  late Device _device;
  bool _busy = false;
  String _status = '';

  @override
  void initState() {
    super.initState();
    _device = widget.device;
    widget.credentials.unlock(_device);
  }

  Future<void> _run(Future<void> Function() action) async {
    setState(() {
      _busy = true;
      _status = '正在处理…';
    });
    try {
      await action();
    } catch (error) {
      _status = '失败：$error';
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _probe() => _run(() async {
    final client = VzHttpClient();
    try {
      final result = await client.probe(_device);
      if (result case VzSuccess<ProbeResult>(:final value)) {
        final updated = _device.copyWith(
          status: DeviceStatus.online,
          lastSeenAt: DateTime.now(),
          firmwareVersion: value.firmware?.text,
        );
        await widget.database.saveDevice(updated);
        setState(() {
          _device = updated;
          _status = '在线，固件 ${value.firmware?.text ?? "未知"}';
        });
      } else {
        _status = '探测失败：${(result as VzFailure).message}';
      }
    } finally {
      client.close();
    }
  });

  Future<void> _readNetwork() => _run(() async {
    final client = VzHttpClient();
    try {
      final result = await client.readNetwork(_device);
      if (result case VzSuccess<NetworkConfig>(:final value)) {
        if (!mounted) return;
        await showDialog<void>(
          context: context,
          builder: (context) => AlertDialog(
            title: const Text('当前网络配置'),
            content: SingleChildScrollView(
              child: Text(
                'IP：${value.ip}\n掩码：${value.netmask}\n网关：${value.gateway}\nDNS：${value.dns}\nHTTP 端口：${value.httpPort}',
              ),
            ),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(context),
                child: const Text('关闭'),
              ),
            ],
          ),
        );
        _status = '读取成功';
      } else {
        _status = '读取失败：${(result as VzFailure).message}';
      }
    } finally {
      client.close();
    }
  });

  Future<void> _restart() => _run(() async {
    final client = VzHttpClient();
    try {
      final result = await client.restart(_device);
      _status = result.isSuccess
          ? '重启指令已发送'
          : '失败：${(result as VzFailure).message}';
    } finally {
      client.close();
    }
  });

  void _openWeb() {
    final url = 'http://${_device.host}:${_device.httpPort}/';
    Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (context) => Scaffold(
          appBar: AppBar(title: Text(url)),
          body: WebViewWidget(controller: WebViewController()..loadRequest(Uri.parse(url))),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: Text(_device.name.isEmpty ? _device.host : _device.name)),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('${_device.host}:${_device.httpPort}'),
                  const SizedBox(height: 6),
                  Text('状态：${_device.status.name} · 固件：${_device.firmwareVersion ?? "未知"}'),
                  Text('最后在线：${_formatTime(_device.lastSeenAt)}'),
                  Text('已确认能力：${_device.capabilities.toNames().join("、")}'),
                ],
              ),
            ),
          ),
          if (_busy) const LinearProgressIndicator(),
          if (_status.isNotEmpty) Padding(
            padding: const EdgeInsets.symmetric(vertical: 8),
            child: Text(_status),
          ),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              FilledButton(onPressed: _busy ? null : _probe, child: const Text('探测')),
              OutlinedButton(onPressed: _busy ? null : _readNetwork, child: const Text('读取网络')),
              OutlinedButton(onPressed: _busy ? null : _restart, child: const Text('重启')),
              OutlinedButton(onPressed: _openWeb, child: const Text('打开设备网页')),
              OutlinedButton(
                onPressed: () async {
                  final saved = await showDialog<bool>(
                    context: context,
                    builder: (context) => DeviceEditorDialog(
                      database: widget.database,
                      credentials: widget.credentials,
                      device: _device,
                    ),
                  );
                  if (saved == true && mounted) Navigator.of(context).pop();
                },
                child: const Text('编辑'),
              ),
            ],
          ),
          const SizedBox(height: 24),
          const Text(
            '能力探测说明：只有设备实际响应过的操作才会标记为支持；未响应一律保持未知，不使用网页回退冒充原生支持。',
            style: TextStyle(color: Colors.grey),
          ),
        ],
      ),
    );
  }
}

// ---------------------------------------------------------------------------
// 白名单
// ---------------------------------------------------------------------------

class WhitelistScreen extends StatefulWidget {
  final AppDatabase database;
  final SecureCredentialStore credentials;

  const WhitelistScreen({
    super.key,
    required this.database,
    required this.credentials,
  });

  @override
  State<WhitelistScreen> createState() => _WhitelistScreenState();
}

class _WhitelistScreenState extends State<WhitelistScreen> {
  List<WhitelistEntry> _entries = [];
  List<Device> _devices = [];
  Device? _selectedDevice;

  @override
  void initState() {
    super.initState();
    _reload();
    _loadDevices();
  }

  Future<void> _loadDevices() async {
    final devices = await widget.database.listDevices();
    if (!mounted) return;
    setState(() {
      _devices = devices;
      if (_selectedDevice != null) {
        _selectedDevice = devices
            .where((d) => d.id == _selectedDevice!.id)
            .cast<Device?>()
            .firstOrNull;
      }
    });
  }

  Future<Device?> _pickDevice() async {
    if (_devices.isEmpty) {
      _showMessage(context, '请先在设备页添加设备');
      return null;
    }
    final picked = await showDialog<Device>(
      context: context,
      builder: (context) => SimpleDialog(
        title: const Text('选择目标设备'),
        children: [
          for (final device in _devices)
            SimpleDialogOption(
              onPressed: () => Navigator.pop(context, device),
              child: Text('${device.name} · ${device.host}'),
            ),
        ],
      ),
    );
    if (picked == null) return null;
    if (!mounted) return null;
    setState(() => _selectedDevice = picked);
    return picked;
  }

  Future<VzPrivateWhitelistClient?> _clientFor(Device device) async {
    if (!await widget.credentials.unlock(device)) {
      if (mounted) {
        _showMessage(context, '该设备未保存密码，请先在设备页解锁并保存凭据');
      }
      return null;
    }
    return VzPrivateWhitelistClient();
  }

  Future<void> _refreshDevices() async {
    await _loadDevices();
    if (!mounted) return;
    _showMessage(context, '设备列表已刷新');
  }

  Future<void> _pullFromDevice() async {
    final device = await _pickDevice();
    if (device == null) return;
    final client = await _clientFor(device);
    if (client == null) return;
    try {
      final result = await client.readAll(device);
      if (!mounted) return;
      if (result is VzFailure<List<CameraWhitelistRecord>>) {
        _showErrorDialog(context, '读取相机白名单失败', result.message);
        return;
      }
      final records = (result as VzSuccess<List<CameraWhitelistRecord>>).value;
      final entries = [
        for (final record in records)
          WhitelistEntry.fromCameraRecord(record, widget.database.newId()),
      ];
      await widget.database.saveWhitelistAll(entries);
      await _reload();
      if (!mounted) return;
      _showMessage(context, '已从相机读取 ${records.length} 条白名单');
    } finally {
      client.close();
    }
  }

  Future<void> _pushToDevice() async {
    final device = await _pickDevice();
    if (device == null) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('替换相机白名单'),
        content: Text(
          '将本机 ${_entries.length} 条白名单完整写入 ${device.name}，'
          '相机侧原有白名单会被替换。确认继续？',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('确认写入'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    final client = await _clientFor(device);
    if (client == null) return;
    try {
      final records = _entries.map((e) => e.toCameraRecord()).toList();
      final result = await client.replaceAll(device, records);
      if (!mounted) return;
      if (result is VzFailure<void>) {
        _showErrorDialog(context, '写入相机白名单失败', result.message);
        return;
      }
      await widget.database.saveWhitelistAll(
        _entries.map(
          (e) => e.copyWith(
            syncState: WhitelistSyncState.synced,
            lastSyncedAt: DateTime.now(),
          ),
        ),
      );
      await _reload();
      if (!mounted) return;
      _showMessage(context, '已写入并回读确认 ${records.length} 条白名单');
    } finally {
      client.close();
    }
  }

  Future<void> _deleteFromDevice(WhitelistEntry entry) async {
    final device = await _pickDevice();
    if (device == null) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('仅删除相机白名单'),
        content: Text('从 ${device.name} 删除车牌 ${entry.plate}？本机记录会保留并标为待写入相机。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('删除相机记录'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;
    final client = await _clientFor(device);
    if (client == null) return;
    try {
      final result = await client.deletePlates(device, [entry.plate]);
      if (!mounted) return;
      if (result is VzFailure<void>) {
        _showErrorDialog(context, '删除相机白名单失败', result.message);
        return;
      }
      await widget.database.saveWhitelist(
        entry.copyWith(syncState: WhitelistSyncState.pending),
      );
      await _reload();
      if (!mounted) return;
      _showMessage(context, '已从相机删除并回读确认，本机记录已保留');
    } finally {
      client.close();
    }
  }

  Future<void> _reload() async {
    final entries = await widget.database.listWhitelist();
    if (!mounted) return;
    setState(() => _entries = entries);
  }

  Future<void> _add() async {
    final plate = await showDialog<String>(
      context: context,
      builder: (context) {
        final controller = TextEditingController();
        return AlertDialog(
          title: const Text('添加白名单车牌'),
          content: TextField(
            controller: controller,
            autofocus: true,
            decoration: const InputDecoration(labelText: '车牌号码'),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, controller.text),
              child: const Text('添加'),
            ),
          ],
        );
      },
    );
    if (plate == null) return;
    final validation = Validators.plate(plate);
    if (!validation.isValid) {
      _showMessage(context, validation.issues.map((e) => e.message).join('；'));
      return;
    }
    await widget.database.saveWhitelist(
      WhitelistEntry(
        id: widget.database.newId(),
        plate: Validators.normalizePlate(plate),
      ),
    );
    _reload();
  }

  Future<void> _importCsv() async {
    final raw = await showDialog<String>(
      context: context,
      builder: (context) {
        final controller = TextEditingController();
        return AlertDialog(
          title: const Text('粘贴白名单 CSV'),
          content: SizedBox(
            width: double.maxFinite,
            child: TextField(
              controller: controller,
              maxLines: 12,
              decoration: const InputDecoration(
                hintText: '表头需包含：车牌号码,是否启用,时间段,报警,车辆代码,车牌备注',
              ),
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('取消'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, controller.text),
              child: const Text('导入'),
            ),
          ],
        );
      },
    );
    if (raw == null || raw.trim().isEmpty) return;
    final result = CsvCodec.parseWhitelist(raw);
    await widget.database.saveWhitelistAll(result.entries);
    await _reload();
    if (!mounted) return;
    _showMessage(
      context,
      '成功 ${result.entries.length} 条，错误 ${result.errors.length} 条',
    );
  }

  Future<void> _exportCsv() async {
    final csv = CsvCodec.whitelistToCsv(_entries);
    await showDialog<void>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('白名单 CSV'),
        content: SizedBox(
          width: double.maxFinite,
          height: 320,
          child: SelectableText(csv),
        ),
        actions: [
          TextButton(
            onPressed: () {
              Clipboard.setData(ClipboardData(text: csv));
              _showMessage(context, '已复制到剪贴板');
            },
            child: const Text('复制'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('关闭'),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: Text(
          _selectedDevice == null ? '白名单' : '白名单 · ${_selectedDevice!.name}',
        ),
        actions: [
          PopupMenuButton<String>(
            onSelected: (value) {
              if (value == 'pull') _pullFromDevice();
              if (value == 'push') _pushToDevice();
            },
            itemBuilder: (context) => const [
              PopupMenuItem(value: 'pull', child: Text('从相机读取')),
              PopupMenuItem(value: 'push', child: Text('完整写入相机')),
            ],
          ),
          IconButton(
            onPressed: _refreshDevices,
            tooltip: '刷新设备列表',
            icon: const Icon(Icons.refresh_outlined),
          ),
          IconButton(
            onPressed: _importCsv,
            tooltip: '导入 CSV',
            icon: const Icon(Icons.file_upload_outlined),
          ),
          IconButton(
            onPressed: _exportCsv,
            tooltip: '导出 CSV',
            icon: const Icon(Icons.file_download_outlined),
          ),
        ],
      ),
      floatingActionButton: FloatingActionButton(
        onPressed: _add,
        child: const Icon(Icons.add),
      ),
      body: _entries.isEmpty
          ? const Center(child: Text('白名单为空'))
          : ListView.separated(
              itemCount: _entries.length,
              separatorBuilder: (_, __) => const Divider(height: 1),
              itemBuilder: (context, index) {
                final entry = _entries[index];
                return ListTile(
                  title: Text(entry.plate),
                  subtitle: Text(
                    '${entry.enabled ? "启用" : "禁用"} · ${entry.syncState.name}'
                    '${entry.remark.isEmpty ? "" : " · ${entry.remark}"}',
                  ),
                  trailing: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      IconButton(
                        icon: const Icon(Icons.cloud_off_outlined),
                        tooltip: '仅删除相机白名单',
                        onPressed: () => _deleteFromDevice(entry),
                      ),
                      IconButton(
                        icon: const Icon(Icons.delete_outline),
                        tooltip: '删除本机记录',
                        onPressed: () async {
                          await widget.database.deleteWhitelist(entry.id);
                          _reload();
                        },
                      ),
                    ],
                  ),
                );
              },
            ),
    );
  }
}

// ---------------------------------------------------------------------------
// 规则与记录
// ---------------------------------------------------------------------------

class RulesScreen extends StatefulWidget {
  final AppDatabase database;

  const RulesScreen({super.key, required this.database});

  @override
  State<RulesScreen> createState() => _RulesScreenState();
}

class _RulesScreenState extends State<RulesScreen> {
  List<RuleDraft> _rules = [];

  @override
  void initState() {
    super.initState();
    _reload();
  }

  Future<void> _reload() async {
    final rules = await widget.database.listRules();
    if (!mounted) return;
    setState(() => _rules = rules);
  }

  Future<void> _add() async {
    final nameController = TextEditingController();
    final minController = TextEditingController(text: '80');
    final maxController = TextEditingController(text: '160');
    final ok = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('新增抓拍规则草稿'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            TextField(
              controller: nameController,
              decoration: const InputDecoration(labelText: '规则名称'),
            ),
            TextField(
              controller: minController,
              decoration: const InputDecoration(labelText: '最小车牌宽度'),
              keyboardType: TextInputType.number,
            ),
            TextField(
              controller: maxController,
              decoration: const InputDecoration(labelText: '最大车牌宽度'),
              keyboardType: TextInputType.number,
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('保存'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    final min = int.tryParse(minController.text) ?? 0;
    final max = int.tryParse(maxController.text) ?? 0;
    final validation = Validators.rule(
      name: nameController.text,
      minPlateWidth: min,
      maxPlateWidth: max,
      triggerGap: 0,
    );
    if (!validation.isValid) {
      _showMessage(context, validation.issues.map((e) => e.message).join('；'));
      return;
    }
    await widget.database.saveRule(
      RuleDraft(
        id: widget.database.newId(),
        name: nameController.text.trim(),
        minPlateWidth: min,
        maxPlateWidth: max,
      ),
    );
    _reload();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('抓拍规则')),
      floatingActionButton: FloatingActionButton(
        onPressed: _add,
        child: const Icon(Icons.add),
      ),
      body: _rules.isEmpty
          ? const Center(child: Text('暂无规则草稿'))
          : ListView.separated(
              itemCount: _rules.length,
              separatorBuilder: (_, __) => const Divider(height: 1),
              itemBuilder: (context, index) {
                final rule = _rules[index];
                return ListTile(
                  title: Text(rule.name),
                  subtitle: Text(
                    '${rule.enabled ? "启用" : "禁用"} · ${rule.direction.name} · '
                    '宽度 ${rule.minPlateWidth}–${rule.maxPlateWidth}',
                  ),
                  trailing: IconButton(
                    icon: const Icon(Icons.delete_outline),
                    onPressed: () async {
                      await widget.database.deleteRule(rule.id);
                      _reload();
                    },
                  ),
                );
              },
            ),
    );
  }
}

class RecordsScreen extends StatefulWidget {
  final AppDatabase database;

  const RecordsScreen({super.key, required this.database});

  @override
  State<RecordsScreen> createState() => _RecordsScreenState();
}

class _RecordsScreenState extends State<RecordsScreen> {
  List<PlateRecord> _records = [];

  @override
  void initState() {
    super.initState();
    _reload();
  }

  Future<void> _reload() async {
    final records = await widget.database.listPlateRecords();
    if (!mounted) return;
    setState(() => _records = records);
  }

  Future<void> _add() async {
    final plateController = TextEditingController();
    final ok = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('新增本地识别记录'),
        content: TextField(
          controller: plateController,
          autofocus: true,
          decoration: const InputDecoration(labelText: '车牌号码'),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('保存'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    final validation = Validators.plate(plateController.text);
    if (!validation.isValid) {
      _showMessage(context, validation.issues.map((e) => e.message).join('；'));
      return;
    }
    await widget.database.savePlateRecord(
      PlateRecord(
        id: widget.database.newId(),
        plate: Validators.normalizePlate(plateController.text),
        capturedAt: DateTime.now(),
      ),
    );
    _reload();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('识别记录（本地）')),
      floatingActionButton: FloatingActionButton(
        onPressed: _add,
        child: const Icon(Icons.add),
      ),
      body: Column(
        children: [
          const Padding(
            padding: EdgeInsets.all(12),
            child: Text(
              '远程记录查询协议未被证实，本页只展示本地录入记录；设备历史请打开设备网页查看。',
              style: TextStyle(color: Colors.grey),
            ),
          ),
          Expanded(
            child: _records.isEmpty
                ? const Center(child: Text('暂无记录'))
                : ListView.separated(
                    itemCount: _records.length,
                    separatorBuilder: (_, __) => const Divider(height: 1),
                    itemBuilder: (context, index) {
                      final record = _records[index];
                      return ListTile(
                        title: Text(record.plate),
                        subtitle: Text(_formatTime(record.capturedAt)),
                        trailing: IconButton(
                          icon: const Icon(Icons.delete_outline),
                          onPressed: () async {
                            await widget.database.deletePlateRecord(record.id);
                            _reload();
                          },
                        ),
                      );
                    },
                  ),
          ),
        ],
      ),
    );
  }
}

// ---------------------------------------------------------------------------
// 更多：发现 / 关于 / 清空
// ---------------------------------------------------------------------------

class MoreScreen extends StatelessWidget {
  final AppDatabase database;
  final SecureCredentialStore credentials;

  const MoreScreen({
    super.key,
    required this.database,
    required this.credentials,
  });

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('更多')),
      body: ListView(
        children: [
          ListTile(
            leading: const Icon(Icons.wifi_find_outlined),
            title: const Text('内网设备发现'),
            subtitle: const Text('扫描 /24 网段，按 gethwinfo 指纹识别一体机'),
            onTap: () async {
              await Navigator.of(context).push(
                MaterialPageRoute<void>(
                  builder: (context) => DiscoveryScreen(
                    database: database,
                    credentials: credentials,
                  ),
                ),
              );
            },
          ),
          ListTile(
            leading: const Icon(Icons.info_outline),
            title: const Text('关于'),
            subtitle: const Text('版本 1.1.4 (6) · Flutter iOS 移植版'),
            onTap: () => _showErrorDialog(
              context,
              '关于',
              '本项目由 Android 工程移植而来。未签名 IPA 只能用于验证构建，不能安装；'
              'Ad Hoc 分发需要 Apple Developer Program、证书、描述文件与设备 UDID。',
            ),
          ),
          ListTile(
            leading: const Icon(Icons.delete_forever_outlined),
            title: const Text('清空本地数据'),
            onTap: () async {
              final confirmed = await showDialog<bool>(
                context: context,
                builder: (context) => AlertDialog(
                  title: const Text('确认清空？'),
                  content: const Text('将删除设备、白名单、规则与记录（Keychain 密码不受影响）。'),
                  actions: [
                    TextButton(
                      onPressed: () => Navigator.pop(context, false),
                      child: const Text('取消'),
                    ),
                    FilledButton(
                      onPressed: () => Navigator.pop(context, true),
                      child: const Text('清空'),
                    ),
                  ],
                ),
              );
              if (confirmed == true) {
                await database.clearAll();
                _showMessage(context, '本地数据已清空');
              }
            },
          ),
        ],
      ),
    );
  }
}

class DiscoveryScreen extends StatefulWidget {
  final AppDatabase database;
  final SecureCredentialStore credentials;

  const DiscoveryScreen({
    super.key,
    required this.database,
    required this.credentials,
  });

  @override
  State<DiscoveryScreen> createState() => _DiscoveryScreenState();
}

class _DiscoveryScreenState extends State<DiscoveryScreen> {
  final TextEditingController _network = TextEditingController(text: '192.168.1.1');
  final List<String> _found = [];
  bool _scanning = false;
  String _message = '';

  Future<void> _scan() async {
    final ip = _network.text.trim();
    if (!isStrictIpv4(ip)) {
      setState(() => _message = '请输入严格 IPv4 地址');
      return;
    }
    setState(() {
      _scanning = true;
      _found.clear();
      _message = '正在扫描 ${ip.split('.').take(3).join('.')}.1–254 …';
    });
    final targets = discoveryTargets(ip, const []);
    final client = VzHttpClient();
    try {
      for (var i = 0; i < targets.length; i += 16) {
        final batch = targets.skip(i).take(16).toList();
        final results = await Future.wait(
          batch.map(
            (host) => client.probe(
              Device(
                id: host,
                name: host,
                host: host,
                createdAt: DateTime.now(),
                updatedAt: DateTime.now(),
              ),
            ),
          ),
        );
        for (var j = 0; j < results.length; j++) {
          if (results[j].isSuccess) _found.add(batch[j]);
        }
        if (!mounted) return;
        setState(() => _message = '已发现 ${_found.length} 台设备');
      }
    } finally {
      client.close();
      if (mounted) setState(() => _scanning = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('内网设备发现')),
      body: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            TextField(
              controller: _network,
              decoration: const InputDecoration(
                labelText: '本网段任一 IP',
                helperText: '扫描该 /24 的 1–254；仅允许内网地址',
              ),
              keyboardType: TextInputType.number,
            ),
            const SizedBox(height: 12),
            FilledButton(
              onPressed: _scanning ? null : _scan,
              child: Text(_scanning ? '扫描中…' : '开始扫描'),
            ),
            if (_scanning) const LinearProgressIndicator(),
            const SizedBox(height: 12),
            Text(_message),
            const SizedBox(height: 8),
            Expanded(
              child: ListView.separated(
                itemCount: _found.length,
                separatorBuilder: (_, __) => const Divider(height: 1),
                itemBuilder: (context, index) {
                  final host = _found[index];
                  return ListTile(
                    title: Text(host),
                    trailing: TextButton(
                      onPressed: () async {
                        final now = DateTime.now();
                        final device = Device(
                          id: widget.database.newId(),
                          name: host,
                          host: host,
                          createdAt: now,
                          updatedAt: now,
                          status: DeviceStatus.online,
                        );
                        await widget.database.saveDevice(device);
                        await widget.credentials.save(device, 'admin');
                        if (mounted) Navigator.of(context).pop();
                      },
                      child: const Text('添加'),
                    ),
                  );
                },
              ),
            ),
          ],
        ),
      ),
    );
  }
}

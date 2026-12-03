// 设备 HTTP 客户端：只访问显式配置的内网地址，带 cookie 会话与主机守卫。
library;

import 'dart:convert';
import 'package:http/http.dart' as http;

import '../../domain/models.dart';
import '../protocol/parsers.dart';
import '../protocol/vz_login_encoder.dart';

sealed class VzResult<T> {
  const VzResult();

  bool get isSuccess => this is VzSuccess<T>;

  static VzResult<T> failure<T>(String message) => VzFailure<T>(message);
}

class VzSuccess<T> extends VzResult<T> {
  final T value;

  const VzSuccess(this.value);
}

class VzFailure<T> extends VzResult<T> {
  final String message;

  const VzFailure(this.message);
}

class CredentialHostGuard {
  const CredentialHostGuard._();

  static bool allows(String host) {
    final trimmed = host.trim().toLowerCase();
    if (trimmed == 'localhost' || trimmed == '127.0.0.1') return true;
    final regex = RegExp(
      r'^(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})$',
    );
    if (!regex.hasMatch(trimmed)) return false;
    final octets = trimmed.split('.').map(int.parse).toList();
    if (octets[0] == 10 || octets[0] == 127) return true;
    if (octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31) return true;
    if (octets[0] == 192 && octets[1] == 168) return true;
    if (octets[0] == 169 && octets[1] == 254) return true;
    return false;
  }
}

class VzHttpClient {
  final http.Client _client;
  final Map<String, String> _cookies = {};

  VzHttpClient({http.Client? client}) : _client = client ?? http.Client();

  String _base(Device device) => 'http://${device.host}:${device.httpPort}';

  Map<String, String> _headers(Device device) {
    final headers = <String, String>{
      'Accept': '*/*',
      'User-Agent': 'lpr-fieldconfig-ios/1.1.4',
    };
    if (_cookies.isNotEmpty) headers['Cookie'] = _cookies.entries.map((e) => '${e.key}=${e.value}').join('; ');
    if (device.username.isNotEmpty) {
      final credentials = base64.encode(
        utf8.encode('${device.username}:${_plainPassword(device)}'),
      );
      headers['Authorization'] = 'Basic $credentials';
    }
    return headers;
  }

  // 密码解密由 SecureCredentialStore 注入；此处仅接受已解密的临时值。
  String _plainPassword(Device device) =>
      RuntimeCredentials.passwordFor(device.id) ?? '';

  void _captureCookies(http.Response response) {
    final values = response.headers['set-cookie'];
    if (values == null) return;
    for (final raw in values.split(',')) {
      final pair = raw.split(';').first.trim();
      final index = pair.indexOf('=');
      if (index <= 0) continue;
      final name = pair.substring(0, index).trim();
      final value = pair.substring(index + 1).trim();
      if (value.isEmpty) {
        _cookies.remove(name);
      } else {
        _cookies[name] = value;
      }
    }
  }

  Future<VzResult<String>> _get(Device device, String path) async {
    if (!CredentialHostGuard.allows(device.host)) {
      return VzResult.failure('拒绝访问非内网地址：${device.host}');
    }
    try {
      final uri = Uri.parse('${_base(device)}$path');
      final response = await _client
          .get(uri, headers: _headers(device))
          .timeout(const Duration(seconds: 8));
      _captureCookies(response);
      if (response.statusCode != 200) {
        return VzResult.failure('HTTP ${response.statusCode}');
      }
      return VzSuccess(response.body);
    } catch (error) {
      return VzResult.failure('请求失败：$error');
    }
  }

  Future<VzResult<String>> _post(
    Device device,
    String path,
    String body, {
    String contentType = 'application/json',
  }) async {
    if (!CredentialHostGuard.allows(device.host)) {
      return VzResult.failure('拒绝访问非内网地址：${device.host}');
    }
    try {
      final uri = Uri.parse('${_base(device)}$path');
      final headers = _headers(device)..['Content-Type'] = contentType;
      final response = await _client
          .post(uri, headers: headers, body: body)
          .timeout(const Duration(seconds: 12));
      _captureCookies(response);
      if (response.statusCode != 200) {
        return VzResult.failure('HTTP ${response.statusCode}');
      }
      if (response.body.trim().isEmpty) {
        return const VzFailure('固件未返回结构化响应');
      }
      return VzSuccess(response.body);
    } catch (error) {
      return VzResult.failure('请求失败：$error');
    }
  }

  Future<VzResult<ProbeResult>> probe(Device device) async {
    final hardware = await _get(device, '/vb.htm?gethwinfo');
    if (hardware case VzSuccess<String>(:final value)) {
      if (!isHardwareInfoOk(value)) {
        return VzResult.failure('设备未返回可识别的硬件信息');
      }
    } else {
      return VzResult.failure((hardware as VzFailure).message);
    }
    final firmware = await readFirmware(device);
    return VzSuccess(
      ProbeResult(
        reachable: true,
        firmware: firmware is VzSuccess<FirmwareVersion> ? firmware.value : null,
        httpStatus: 200,
      ),
    );
  }

  Future<VzResult<FirmwareVersion>> readFirmware(Device device) async {
    final result = await _get(device, '/vb.htm?paratest=softwareversion');
    if (result case VzFailure<String>(:final message)) {
      return VzResult.failure(message);
    }
    final body = (result as VzSuccess<String>).value;
    final parsed = parseDiscoveryFirmware(body);
    if (parsed == null) return VzResult.failure('未识别到固件版本号');
    return VzSuccess(parsed);
  }

  Future<VzResult<NetworkConfig>> readNetwork(Device device) async {
    const path = '/vb.htm?getnetip&getnetmask&getgateway&getdnsip';
    final result = await _get(device, path);
    if (result case VzFailure<String>(:final message)) {
      return VzResult.failure(message);
    }
    final config = parseNetworkConfig(
      (result as VzSuccess<String>).value,
      httpPort: device.httpPort,
    );
    if (config == null) return const VzFailure('未识别到网络配置响应');
    return VzSuccess(config);
  }

  Future<VzResult<NetworkConfig>> writeNetwork(
    Device device,
    NetworkConfig config,
  ) async {
    final query = Uri(queryParameters: {
      'netip': config.ip,
      'netmask': config.netmask,
      'gateway': config.gateway,
      'dnsip': config.dns,
      'httpport': config.httpPort.toString(),
    }).query;
    final result = await _get(device, '/vb.htm?$query');
    if (result case VzFailure<String>(:final message)) {
      return VzResult.failure(message);
    }
    final readback = await readNetwork(device);
    if (readback case VzSuccess<NetworkConfig>(:final value)) {
      if (value.ip == config.ip && value.gateway == config.gateway) {
        return VzSuccess(value);
      }
      return const VzFailure('写入后回读不一致');
    }
    return const VzFailure('写入后无法回读确认');
  }

  Future<VzResult<void>> restart(Device device) async {
    final result = await _get(device, '/vb.htm?ipcamrestartcmd');
    if (result case VzFailure<String>(:final message)) {
      return VzResult.failure(message);
    }
    return const VzSuccess(null);
  }

  Future<VzResult<Map<String, dynamic>>> avsJson(
    Device device, {
    required String type,
    Map<String, dynamic>? body,
    bool set = false,
  }) async {
    final payload = jsonEncode({
      'type': type,
      if (set) 'set': 1,
      'body': body ?? {},
    });
    final result = await _post(
      device,
      '/avsjson.php?channel=0',
      payload,
    );
    if (result case VzFailure<String>(:final message)) {
      return VzResult.failure(message);
    }
    try {
      final decoded = jsonDecode((result as VzSuccess<String>).value);
      if (decoded is! Map<String, dynamic>) {
        return const VzFailure('AVS 响应不是 JSON 对象');
      }
      return VzSuccess(decoded);
    } catch (_) {
      return const VzFailure('AVS 响应不是合法 JSON');
    }
  }

  Future<VzResult<bool>> login(Device device) async {
    await _get(device, '/vb.htm?gethwinfo');
    final now = DateTime.now();
    final token = encodeLoginNow(
      username: device.username,
      password: RuntimeCredentials.passwordFor(device.id) ?? '',
      now: now,
    );
    final result = await _post(
      device,
      '/login.php',
      token,
      contentType: 'application/x-www-form-urlencoded',
    );
    if (result case VzFailure<String>(:final message)) {
      return VzResult.failure(message);
    }
    final body = (result as VzSuccess<String>).value.trim();
    if (body != 'OK' || _cookies.isEmpty) {
      return const VzFailure('登录未成功（需 HTTP 200、body OK 与 Set-Cookie）');
    }
    return const VzSuccess(true);
  }

  void close() => _client.close();
}

/// 运行时临时凭据缓存：密码只以解密态短暂驻留内存，绝不写回数据库或日志。
class RuntimeCredentials {
  static final Map<String, String> _passwords = {};

  static void set(String deviceId, String password) =>
      _passwords[deviceId] = password;

  static String? passwordFor(String deviceId) => _passwords[deviceId];

  static void forget(String deviceId) => _passwords.remove(deviceId);
}

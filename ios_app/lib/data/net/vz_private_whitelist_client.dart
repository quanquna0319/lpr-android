// 移植自 Android 版 VzPrivateWhitelistClient.kt：私有 BUS 白名单客户端。
// 仅依赖 RuntimeCredentials 的运行时密码，任何凭据都不落盘。
library;

import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:crypto/crypto.dart';
import 'package:http/http.dart' as http;

import '../../domain/models.dart';
import '../protocol/parsers.dart';
import '../protocol/vz_hash.dart';
import '../protocol/vz_login_encoder.dart';
import 'vz_http_client.dart';

enum BusWhitelistSchema { auto, newSchema, legacy }

/// 可注入的 BUS 套接字抽象。测试可用假实现，生产默认包装 dart:io Socket。
abstract class BusSocketLike {
  Future<void> connect({required Duration timeout});
  Stream<List<int>> get input;
  void add(List<int> data);
  Future<void> close();
}

/// 与 Kotlin 的 `Socket(host, port)` 注入点语义一致，但返回可替换的抽象接口。
typedef BusSocketFactory = BusSocketLike Function(String host, int port);

class BusProtocolFailure implements Exception {
  const BusProtocolFailure(this.message);
  final String message;

  @override
  String toString() => 'BusProtocolFailure: $message';
}

/// NEW 模式下 state != 200：AUTO 在未写入前可回退 LEGACY。
class BusSchemaRejected extends BusProtocolFailure {
  const BusSchemaRejected(super.message);

  @override
  String toString() => 'BusSchemaRejected: $message';
}

class BusReadTimeoutException extends BusProtocolFailure {
  const BusReadTimeoutException(super.message);

  @override
  String toString() => 'BusReadTimeoutException: $message';
}

const int busWhitelistMaxPayload = 0x7D000;
const int busWhitelistPageSize = 100;
const String _whitelistModule = 'BUS_WHITE_LIST_REQUEST';
const String _whitelistOperation = 'white_list_operator';
const String _encryptKey = '123456789';

/// `56 5a 00 00` + u32be 长度 + UTF8 JSON。
Uint8List encodeBusFrame(List<int> payload) {
  if (payload.length > busWhitelistMaxPayload) {
    throw ArgumentError.value(
      payload.length,
      'payload',
      'BUS payload exceeds 0x7d000',
    );
  }
  final header = ByteData(8)
    ..setUint8(0, 0x56)
    ..setUint8(1, 0x5A)
    ..setUint8(2, 0)
    ..setUint8(3, 0)
    ..setUint32(4, payload.length, Endian.big);
  final builder = BytesBuilder(copy: true)
    ..add(header.buffer.asUint8List())
    ..add(payload);
  return builder.takeBytes();
}

int busFramePayloadLength(List<int> header) {
  if (header.length != 8) {
    throw const BusProtocolFailure('BUS header must be 8 bytes');
  }
  if (header[0] != 0x56 ||
      header[1] != 0x5A ||
      header[2] != 0 ||
      header[3] != 0) {
    throw const BusProtocolFailure('设备返回了无效的 BUS 帧头');
  }
  final length = (header[4] << 24) |
      (header[5] << 16) |
      (header[6] << 8) |
      header[7];
  if (length > busWhitelistMaxPayload) {
    throw const BusProtocolFailure('设备 BUS 帧超过协议上限');
  }
  return length;
}

String canonicalBusPlate(String plate) => plate.trim().toLowerCase();

String _minutePrecision(String value) {
  final text = value.trim();
  return text.length >= 19 && text[10] == ' ' ? text.substring(0, 16) : text;
}

/// 固件会把日期时间的秒位清零，故按分钟比较；时段字段仍按秒严格比较。
bool sameBusWhitelistRecord(CameraWhitelistRecord a, CameraWhitelistRecord b) {
  return _minutePrecision(a.enableTime) == _minutePrecision(b.enableTime) &&
      _minutePrecision(a.overdueTime) == _minutePrecision(b.overdueTime) &&
      a.enable == b.enable &&
      a.segTimeStart == b.segTimeStart &&
      a.segTimeEnd == b.segTimeEnd &&
      a.context == b.context &&
      canonicalBusPlate(a.plate) == canonicalBusPlate(b.plate) &&
      a.needAlarm == b.needAlarm;
}

void requireUniqueBusPlates(List<CameraWhitelistRecord> records) {
  final seen = <String>{};
  final duplicates = <String>{};
  for (final record in records) {
    final plate = canonicalBusPlate(record.plate);
    if (!seen.add(plate)) duplicates.add(record.plate.trim());
  }
  if (duplicates.isNotEmpty) {
    final list = duplicates.toList()..sort();
    throw BusProtocolFailure('白名单包含重复车牌：${list.join('、')}');
  }
}

Object? _fieldElement(Map<String, dynamic> object, String key) {
  if (object.containsKey(key)) return object[key];
  final body = object['body'];
  if (body is Map<String, dynamic> && body.containsKey(key)) {
    return body[key];
  }
  return null;
}

int? _fieldInt(Map<String, dynamic> object, String key) {
  final value = _fieldElement(object, key);
  if (value is! int) return null;
  return value;
}

String? _primitiveText(Object? value) {
  if (value is String && value.trim().isNotEmpty) return value;
  if (value is num) return value.toString();
  if (value is bool) return value.toString();
  return null;
}

int? _responseState(Map<String, dynamic> response) =>
    _fieldInt(response, 'state') ?? _fieldInt(response, 'state_code');

bool _matchesRequest(
  Map<String, dynamic> request,
  Map<String, dynamic> response,
) {
  final requestCmd = _primitiveText(request['cmd']);
  if (requestCmd != null) {
    if (_primitiveText(response['cmd']) != requestCmd) return false;
    final requestOperation = _primitiveText(request['operator_type']);
    final responseOperation = _primitiveText(response['operator_type']);
    return requestOperation == null ||
        responseOperation == null ||
        requestOperation == responseOperation;
  }
  final requestType = _primitiveText(request['type']);
  return requestType != null &&
      _primitiveText(response['type']) == requestType;
}

Object? _parseJsonLike(String text) {
  final dynamic first;
  try {
    first = jsonDecode(text);
  } on FormatException {
    throw const BusProtocolFailure('设备白名单响应包含无效 JSON 字符串');
  }
  if (first is String) {
    final inner = first.trimLeft();
    if (inner.startsWith('{') || inner.startsWith('[')) {
      try {
        return jsonDecode(first);
      } on FormatException {
        throw const BusProtocolFailure('设备白名单响应包含无效 JSON 字符串');
      }
    }
  }
  return first;
}

final RegExp _dateTimePattern = RegExp(
  r'^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$',
);
final RegExp _timePattern = RegExp(r'^\d{2}:\d{2}:\d{2}$');

bool _validDateTime(String value) {
  if (!_dateTimePattern.hasMatch(value)) return false;
  return DateTime.tryParse(value.replaceFirst(' ', 'T')) != null;
}

bool _validTime(String value) {
  if (!_timePattern.hasMatch(value)) return false;
  final parts = value.split(':').map(int.parse).toList();
  return parts[0] < 24 && parts[1] < 60 && parts[2] < 60;
}

CameraWhitelistRecord _recordFromMap(Map<String, dynamic> json) {
  String requiredString(String key) {
    final value = json[key];
    if (value is! String) {
      throw BusProtocolFailure('白名单字段类型错误：$key');
    }
    return value;
  }

  int requiredInt(String key) {
    final value = json[key];
    if (value is! int) {
      throw BusProtocolFailure('白名单字段不是整数：$key');
    }
    return value;
  }

  final enable = requiredInt('enable');
  final needAlarm = requiredInt('need_alarm');
  if (enable != 0 && enable != 1) {
    throw const BusProtocolFailure('enable must be 0 or 1');
  }
  if (needAlarm != 0 && needAlarm != 1) {
    throw const BusProtocolFailure('need_alarm must be 0 or 1');
  }
  final plate = requiredString('plate');
  if (plate.trim().isEmpty) {
    throw const BusProtocolFailure('plate must not be blank');
  }
  final enableTime = requiredString('enable_time');
  final overdueTime = requiredString('overdue_time');
  final segTimeStart = requiredString('seg_time_start');
  final segTimeEnd = requiredString('seg_time_end');
  if (!_validDateTime(enableTime) ||
      !_validDateTime(overdueTime) ||
      !_validTime(segTimeStart) ||
      !_validTime(segTimeEnd)) {
    throw const BusProtocolFailure('白名单时间格式无效');
  }
  return CameraWhitelistRecord(
    plate: plate,
    enable: enable == 1,
    enableTime: enableTime,
    overdueTime: overdueTime,
    segTimeStart: segTimeStart,
    segTimeEnd: segTimeEnd,
    context: requiredString('context'),
    needAlarm: needAlarm == 1,
    vehicleCode: json['vehicle_code']?.toString() ?? '',
  );
}

/// 接受数组、JSON 字符串数组与双重编码字符串；null/[] 在空列表时兼容。
List<CameraWhitelistRecord> parseBusWhitelistRecords(
  Map<String, dynamic> response, {
  bool requireRows = false,
}) {
  final element = _fieldElement(response, 'dldb_rec');
  if (element == null) {
    if (requireRows) {
      throw const BusProtocolFailure('设备白名单响应缺少 dldb_rec');
    }
    return <CameraWhitelistRecord>[];
  }
  final dynamic array;
  if (element is List) {
    array = element;
  } else if (element is String) {
    array = _parseJsonLike(element);
    if (array is! List) {
      throw const BusProtocolFailure('设备白名单列表格式错误');
    }
  } else {
    throw const BusProtocolFailure('设备白名单列表格式错误');
  }
  return array.map<CameraWhitelistRecord>((dynamic row) {
    if (row is Map<String, dynamic>) return _recordFromMap(row);
    if (row is String) {
      final decoded = _parseJsonLike(row);
      if (decoded is! Map<String, dynamic>) {
        throw const BusProtocolFailure('设备白名单记录格式错误');
      }
      return _recordFromMap(decoded);
    }
    throw const BusProtocolFailure('设备白名单记录格式错误');
  }).toList(growable: false);
}

void _validateWriteRecord(CameraWhitelistRecord record) {
  if (record.plate.trim().isEmpty) {
    throw ArgumentError.value(record.plate, 'plate', 'plate must not be blank');
  }
  if (!_validDateTime(record.enableTime) ||
      !_validDateTime(record.overdueTime) ||
      !_validTime(record.segTimeStart) ||
      !_validTime(record.segTimeEnd)) {
    throw ArgumentError.value(record, 'record', '白名单时间格式无效');
  }
}

class _IoBusSocket implements BusSocketLike {
  _IoBusSocket(this._host, this._port);

  final String _host;
  final int _port;
  Socket? _socket;

  @override
  Future<void> connect({required Duration timeout}) async {
    _socket = await Socket.connect(_host, _port, timeout: timeout);
  }

  @override
  Stream<List<int>> get input {
    final socket = _socket;
    if (socket == null) throw StateError('BUS socket is not connected');
    return socket;
  }

  @override
  void add(List<int> data) {
    final socket = _socket;
    if (socket == null) throw StateError('BUS socket is not connected');
    socket.add(data);
  }

  @override
  Future<void> close() async {
    final socket = _socket;
    _socket = null;
    if (socket != null) await socket.close();
  }
}

BusSocketLike _defaultBusSocketFactory(String host, int port) =>
    _IoBusSocket(host, port);

class _FrameReader {
  _FrameReader(Stream<List<int>> input) {
    _subscription = input.listen(
      (chunk) {
        if (_closed) return;
        if (chunk.isNotEmpty) _buffer.add(chunk);
        _notify();
      },
      onError: (Object error, StackTrace stack) => _fail(error, stack),
      onDone: () {
        _terminalError ??= const BusProtocolFailure('BUS 连接已关闭');
        _notify();
      },
      cancelOnError: true,
    );
  }

  final BytesBuilder _buffer = BytesBuilder(copy: true);
  StreamSubscription<List<int>>? _subscription;
  Completer<void>? _waiter;
  Object? _terminalError;
  bool _closed = false;

  void _notify() {
    final waiter = _waiter;
    if (waiter != null && !waiter.isCompleted && _buffer.isNotEmpty) {
      _waiter = null;
      waiter.complete();
    }
  }

  void _fail(Object error, StackTrace stack) {
    _terminalError = error;
    final waiter = _waiter;
    if (waiter != null && !waiter.isCompleted) {
      _waiter = null;
      waiter.completeError(error, stack);
    }
  }

  Future<List<int>> readExactly(int length, Duration timeout) async {
    while (_buffer.length < length) {
      final error = _terminalError;
      if (error != null) throw error;
      final waiter = Completer<void>();
      _waiter = waiter;
      await waiter.future.timeout(
        timeout,
        onTimeout: () => throw const BusReadTimeoutException(
          'BUS 读取超时（Read timed out）',
        ),
      );
    }
    final bytes = _buffer.takeBytes();
    final result = Uint8List.fromList(bytes.sublist(0, length));
    if (bytes.length > length) _buffer.add(bytes.sublist(length));
    return result;
  }

  Future<void> close() async {
    _closed = true;
    await _subscription?.cancel();
    final waiter = _waiter;
    if (waiter != null && !waiter.isCompleted) {
      _waiter = null;
      waiter.completeError(const BusProtocolFailure('BUS 连接已关闭'));
    }
  }
}

class _BusSession {
  _BusSession._(this._socket, this._readTimeout)
      : _reader = _FrameReader(_socket.input);

  final BusSocketLike _socket;
  final Duration _readTimeout;
  final _FrameReader _reader;

  static Future<_BusSession> connect({
    required String host,
    required int port,
    required BusSocketFactory factory,
    required Duration connectTimeout,
    required Duration readTimeout,
  }) async {
    final socket = factory(host, port);
    await socket.connect(timeout: connectTimeout);
    return _BusSession._(socket, readTimeout);
  }

  Future<Map<String, dynamic>> request(
    Map<String, dynamic> payload,
    String expectedId,
    BusWhitelistSchema schema, {
    required bool requireState,
  }) async {
    final bytes = utf8.encode(jsonEncode(payload));
    _socket.add(encodeBusFrame(bytes));
    for (var attempt = 0; attempt < 8; attempt++) {
      final response = await _readFrame();
      if (!_matchesRequest(payload, response)) continue;
      final state = _responseState(response);
      if (state != null && state != 200) {
        final observedId = _primitiveText(_fieldElement(response, 'id')) ?? '';
        final detail =
            '设备拒绝了白名单请求（state=$state，请求 id=$expectedId，响应 id=$observedId）';
        if (schema == BusWhitelistSchema.newSchema) {
          throw BusSchemaRejected(detail);
        }
        throw BusProtocolFailure(detail);
      }
      if (requireState && state == null) {
        throw const BusProtocolFailure('设备响应缺少状态码');
      }
      return response;
    }
    throw const BusProtocolFailure('设备未返回匹配的白名单响应');
  }

  Future<Map<String, dynamic>> _readFrame() async {
    final header = await _reader.readExactly(8, _readTimeout);
    final length = busFramePayloadLength(header);
    final payload = await _reader.readExactly(length, _readTimeout);
    final dynamic decoded;
    try {
      decoded = jsonDecode(utf8.decode(payload));
    } on FormatException {
      throw const BusProtocolFailure('设备 BUS 响应不是 JSON 对象');
    }
    if (decoded is! Map<String, dynamic>) {
      throw const BusProtocolFailure('设备 BUS 响应不是 JSON 对象');
    }
    return decoded;
  }

  Future<void> close() async {
    try {
      await _reader.close();
    } finally {
      try {
        await _socket.close();
      } catch (_) {
        // 关闭失败不得掩盖原始协议错误。
      }
    }
  }
}

class _BusAttempt {
  _BusAttempt(this.session, this.schema);

  final _BusSession session;
  final BusWhitelistSchema schema;
  bool writeAttempted = false;
}

class VzPrivateWhitelistClient {
  VzPrivateWhitelistClient({
    BusWhitelistSchema schema = BusWhitelistSchema.auto,
    int busConnectTimeoutMs = 10000,
    int busReadTimeoutMs = 12000,
    http.Client? httpClient,
    BusSocketFactory? socketFactory,
  })  : _busSchema = schema,
        _busConnectTimeoutMs = busConnectTimeoutMs,
        _busReadTimeoutMs = busReadTimeoutMs,
        _httpClient = httpClient ?? http.Client(),
        _ownsHttpClient = httpClient == null,
        _socketFactory = socketFactory ?? _defaultBusSocketFactory {
    if (busConnectTimeoutMs <= 0 || busReadTimeoutMs <= 0) {
      throw ArgumentError.value(
        busConnectTimeoutMs,
        'busConnectTimeoutMs',
        'BUS timeouts must be positive',
      );
    }
  }

  final BusWhitelistSchema _busSchema;
  final int _busConnectTimeoutMs;
  final int _busReadTimeoutMs;
  final http.Client _httpClient;
  final bool _ownsHttpClient;
  final BusSocketFactory _socketFactory;
  final Map<String, String> _cookies = <String, String>{};

  Future<VzResult<List<CameraWhitelistRecord>>> readAll(Device device) {
    return _withSession(device, block: _readAll);
  }

  Future<VzResult<void>> replaceAll(
    Device device,
    List<CameraWhitelistRecord> records,
  ) {
    return _withSession(
      device,
      destructive: true,
      block: (attempt) async {
        requireUniqueBusPlates(records);
        for (final record in records) {
          _validateWriteRecord(record);
        }
        final request = attempt.schema == BusWhitelistSchema.legacy
            ? <String, dynamic>{
                'type': 'replace_white_list',
                'id': 1321,
                'module': _whitelistModule,
                'body': <String, dynamic>{
                  'dldb_rec': records.map((r) => r.toWireJson()).toList(),
                },
              }
            : <String, dynamic>{
                'cmd': _whitelistOperation,
                'id': '1321',
                'operator_type': 'update_or_add',
                'dldb_rec': records.map((r) => r.toWireJson()).toList(),
              };
        attempt.writeAttempted = true;
        await attempt.session.request(
          request,
          '1321',
          attempt.schema,
          requireState: true,
        );
        final readback = await _readAll(attempt);
        if (!_sameRecords(records, readback)) {
          throw const BusProtocolFailure(
            '白名单已发送，但设备回读与提交内容不一致',
          );
        }
      },
    );
  }

  Future<VzResult<void>> deletePlates(
    Device device,
    List<String> plates,
  ) {
    return _withSession(
      device,
      destructive: true,
      block: (attempt) async {
        final seen = <String>{};
        final normalized = <String>[];
        for (final plate in plates) {
          final trimmed = plate.trim();
          if (trimmed.isEmpty) continue;
          if (seen.add(canonicalBusPlate(trimmed))) normalized.add(trimmed);
        }
        if (normalized.isEmpty) return;
        final requested = seen;
        final before = await _readAll(attempt);
        final deletedBefore = before
            .where((r) => requested.contains(canonicalBusPlate(r.plate)))
            .length;
        final request = attempt.schema == BusWhitelistSchema.legacy
            ? <String, dynamic>{
                'type': 'delete_white_list',
                'id': 1321,
                'module': _whitelistModule,
                'body': <String, dynamic>{'plates': normalized},
              }
            : <String, dynamic>{
                'cmd': _whitelistOperation,
                'id': '1321',
                'operator_type': 'delete',
                'plate': normalized,
              };
        attempt.writeAttempted = true;
        final response = await attempt.session.request(
          request,
          '1321',
          attempt.schema,
          requireState: attempt.schema == BusWhitelistSchema.legacy,
        );
        _validateDeletedCount(response, deletedBefore);
        final after = await _readAll(attempt);
        if (after.any((r) => requested.contains(canonicalBusPlate(r.plate)))) {
          throw const BusProtocolFailure(
            '删除请求已发送，但设备回读仍包含指定车牌',
          );
        }
        final expectedRemaining = before
            .where((r) => !requested.contains(canonicalBusPlate(r.plate)))
            .toList();
        if (!_sameRecords(expectedRemaining, after)) {
          throw const BusProtocolFailure(
            '删除请求已发送，但设备回读显示无关白名单记录发生变化',
          );
        }
      },
    );
  }

  void close() {
    if (_ownsHttpClient) _httpClient.close();
  }

  Future<VzResult<T>> _withSession<T>(
    Device device, {
    bool destructive = false,
    required Future<T> Function(_BusAttempt) block,
  }) async {
    final Uri base;
    final String host;
    try {
      base = _baseUrl(device);
      host = _validatedHost(base.host);
    } on BusProtocolFailure catch (error) {
      return VzResult.failure(error.message);
    }

    final modes = switch (_busSchema) {
      BusWhitelistSchema.auto => const <BusWhitelistSchema>[
        BusWhitelistSchema.newSchema,
        BusWhitelistSchema.legacy,
      ],
      BusWhitelistSchema.newSchema => const <BusWhitelistSchema>[
        BusWhitelistSchema.newSchema,
      ],
      BusWhitelistSchema.legacy => const <BusWhitelistSchema>[
        BusWhitelistSchema.legacy,
      ],
    };
    String? autoFailure;

    for (final mode in modes) {
      _BusAttempt? attempt;
      _BusSession? session;
      try {
        await _httpLogin(device, base);
        session = await _BusSession.connect(
          host: host,
          port: device.busPort,
          factory: _socketFactory,
          connectTimeout: Duration(milliseconds: _busConnectTimeoutMs),
          readTimeout: Duration(milliseconds: _busReadTimeoutMs),
        );
        attempt = _BusAttempt(session, mode);
        await _authenticate(attempt, device.username);
        return VzSuccess(await block(attempt));
      } on BusSchemaRejected catch (error) {
        final detail = error.message;
        if (_busSchema == BusWhitelistSchema.auto &&
            mode == BusWhitelistSchema.newSchema &&
            attempt?.writeAttempted != true) {
          autoFailure = detail;
          continue;
        }
        if (_busSchema == BusWhitelistSchema.auto &&
            mode == BusWhitelistSchema.newSchema) {
          return VzResult.failure(
            '新固件写入已被明确拒绝，停止 AUTO 回退以避免重复应用：$detail',
          );
        }
        return VzResult.failure(detail);
      } on BusReadTimeoutException catch (error) {
        final detail = error.message;
        if (_busSchema == BusWhitelistSchema.auto &&
            mode == BusWhitelistSchema.newSchema &&
            attempt?.writeAttempted != true) {
          autoFailure = detail;
          continue;
        }
        if (destructive && attempt?.writeAttempted == true) {
          return VzResult.failure(
            '写入后读取超时，已停止以避免重复应用：$detail',
          );
        }
        return VzResult.failure(detail);
      } on BusProtocolFailure catch (error) {
        return VzResult.failure(error.message);
      } on ArgumentError catch (error) {
        return VzResult.failure(
          '设备白名单数据格式无效：${error.message ?? error}',
        );
      } on FormatException catch (error) {
        return VzResult.failure('设备白名单响应格式无法识别：${error.message}');
      } on SocketException catch (error) {
        return VzResult.failure(
          '设备私有 BUS I/O 失败：SocketException: ${error.message}',
        );
      } catch (error) {
        return VzResult.failure('设备白名单响应格式无法识别：$error');
      } finally {
        try {
          await session?.close();
        } catch (_) {
          // 关闭失败不得影响已经得出的结果。
        }
      }
    }
    return VzResult.failure(
      '新固件白名单协议不可用：${autoFailure ?? '未知原因'}；旧协议尝试也未成功'
      '${destructive ? '（未确认写入，未重复发送）' : ''}',
    );
  }

  Uri _baseUrl(Device device) {
    final host = device.host.trim();
    if (host.isEmpty) throw const BusProtocolFailure('设备地址不能为空');
    final port = device.httpPort;
    if (port < 1 || port > 65535) {
      throw const BusProtocolFailure('设备地址或端口格式无效');
    }
    final candidate = host.contains('://') ? host : 'http://$host';
    final uri = Uri.tryParse(candidate);
    final scheme = uri?.scheme.toLowerCase() ?? '';
    if (uri == null ||
        uri.host.isEmpty ||
        uri.userInfo.isNotEmpty ||
        (scheme != 'http' && scheme != 'https')) {
      throw const BusProtocolFailure('设备地址格式无效');
    }
    return Uri(scheme: scheme, host: uri.host, port: port);
  }

  String _validatedHost(String host) {
    if (!CredentialHostGuard.allows(host)) {
      throw const BusProtocolFailure(
        '拒绝向公网 IPv4 地址发送设备凭据；请使用本地或私有网络地址',
      );
    }
    return host.toLowerCase();
  }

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

  Future<void> _httpLogin(Device device, Uri base) async {
    final hardware = await _httpClient
        .get(
          base.replace(path: '/vb.htm', query: 'gethwinfo'),
          headers: const <String, String>{'Accept': '*/*'},
        )
        .timeout(const Duration(seconds: 8));
    _captureCookies(hardware);
    if (hardware.statusCode != 200 || !isHardwareInfoOk(hardware.body)) {
      throw const BusProtocolFailure('设备硬件信息/会话初始化失败');
    }

    final username = device.username;
    final password = RuntimeCredentials.passwordFor(device.id) ?? '';
    final token = encodeLoginNow(username: username, password: password);
    final headers = <String, String>{
      'Accept': '*/*',
      'Content-Type': 'application/x-www-form-urlencoded',
      'Authorization':
          'Basic ${base64.encode(utf8.encode('$username:$password'))}',
    };
    if (_cookies.isNotEmpty) {
      headers['Cookie'] =
          _cookies.entries.map((e) => '${e.key}=${e.value}').join('; ');
    }
    final login = await _httpClient
        .post(
          base.replace(path: '/login.php', query: ''),
          headers: headers,
          body: token,
        )
        .timeout(const Duration(seconds: 12));
    _captureCookies(login);
    // 真机实测：成功只回 body "OK"，Set-Cookie 不可作为判据。
    if (login.statusCode != 200 || login.body.trim() != 'OK') {
      throw const BusProtocolFailure(
        '设备登录失败，请检查用户名、密码和设备时间',
      );
    }
  }

  Future<void> _authenticate(_BusAttempt attempt, String username) async {
    final legacy = attempt.schema == BusWhitelistSchema.legacy;
    final startRequest = <String, dynamic>{
      'cmd': 'start_login',
      'id': '12345',
      if (legacy) ...<String, dynamic>{
        'module': 'TCP_BUS_REQUEST',
        'block_flag': 1,
      },
    };
    final startResponse = await attempt.session.request(
      startRequest,
      '12345',
      attempt.schema,
      requireState: true,
    );
    var signature = _primitiveText(_fieldElement(startResponse, 'signature'));
    var signatureFromGetEms = false;

    if (signature == null && !legacy) {
      try {
        final emsResponse = await attempt.session.request(
          <String, dynamic>{'cmd': 'get_ems', 'id': '132157'},
          '132157',
          attempt.schema,
          requireState: true,
        );
        signature = _primitiveText(_fieldElement(emsResponse, 'signature'));
        signatureFromGetEms = signature != null;
      } on BusProtocolFailure {
        // 旧固件不实现 get_ems，继续走已有 challenge 的鉴权路径。
      }
    }
    if (signature == null) return;

    final newAuthentication = base64.encode(
      Hmac(sha1, utf8.encode(_encryptKey)).convert(utf8.encode(signature)).bytes,
    );
    final legacyAuthentication = loginAuth(username, signature);
    final newRequest = <String, dynamic>{
      'cmd': 'login_authentication',
      'id': '132156',
      if (legacy) ...<String, dynamic>{
        'module': 'TCP_BUS_REQUEST',
        'block_flag': 1,
        'authentication': legacyAuthentication,
        'encrypt_method': 12345,
      } else ...<String, dynamic>{
        'authentication': newAuthentication,
      },
    };
    try {
      await attempt.session.request(
        newRequest,
        '132156',
        attempt.schema,
        requireState: true,
      );
      return;
    } on BusSchemaRejected {
      if (legacy || signatureFromGetEms) rethrow;
    } on BusProtocolFailure catch (error) {
      if (legacy || signatureFromGetEms) {
        throw BusProtocolFailure('设备登录鉴权被拒绝：${error.message}');
      }
    }

    // 部分固件从 start_login 发布 signature，但仍期望旧 HMAC20 登录。
    try {
      await attempt.session.request(
        <String, dynamic>{
          'cmd': 'login_authentication',
          'id': '132156',
          'authentication': legacyAuthentication,
        },
        '132156',
        attempt.schema,
        requireState: true,
      );
    } on BusProtocolFailure catch (error) {
      throw BusProtocolFailure('设备登录鉴权被拒绝：${error.message}');
    }
  }

  Future<List<CameraWhitelistRecord>> _readAll(_BusAttempt attempt) {
    return attempt.schema == BusWhitelistSchema.legacy
        ? _readAllLegacy(attempt.session)
        : _readAllNew(attempt.session);
  }

  Future<List<CameraWhitelistRecord>> _readAllLegacy(
    _BusSession session,
  ) async {
    final countResponse = await session.request(
      <String, dynamic>{
        'type': 'get_white_list_count',
        'id': 999999,
        'module': _whitelistModule,
        'body': <String, dynamic>{'plate': ''},
      },
      '999999',
      BusWhitelistSchema.legacy,
      requireState: true,
    );
    final body = countResponse['body'];
    if (body is! Map<String, dynamic>) {
      throw const BusProtocolFailure('设备响应缺少对象：body');
    }
    final total = body['total_count'];
    if (total is! int) {
      throw const BusProtocolFailure('设备响应字段不是整数：total_count');
    }
    if (total < 0) throw const BusProtocolFailure('设备白名单数量无效');

    final records = <CameraWhitelistRecord>[];
    var start = 0;
    do {
      final pageSize =
          total == 0 ? busWhitelistPageSize : busWhitelistPageSize.clamp(0, total - start);
      final response = await session.request(
        <String, dynamic>{
          'type': 'select_white_list',
          'id': 1321,
          'module': _whitelistModule,
          'body': <String, dynamic>{
            'plate': '',
            'start_pos': start,
            'select_count': pageSize,
          },
        },
        '1321',
        BusWhitelistSchema.legacy,
        requireState: true,
      );
      final pageBody = response['body'];
      if (pageBody is! Map<String, dynamic>) {
        throw const BusProtocolFailure('设备响应缺少对象：body');
      }
      final pageTotal = pageBody['total_count'];
      if (pageTotal is! int || pageTotal != total) {
        throw const BusProtocolFailure('读取期间设备白名单数量发生变化，请重试');
      }
      final rows = pageBody['dldb_rec'];
      final List<dynamic> array;
      if (rows == null) {
        array = const <dynamic>[];
      } else if (rows is List) {
        array = rows;
      } else {
        throw const BusProtocolFailure('设备白名单列表格式错误');
      }
      if (array.length > pageSize) {
        throw const BusProtocolFailure('设备返回的白名单分页大小超出请求');
      }
      if (array.isEmpty) {
        if (total == 0) break;
        throw const BusProtocolFailure('设备白名单读取不完整');
      }
      for (final row in array) {
        if (row is! Map<String, dynamic>) {
          throw const BusProtocolFailure('设备白名单记录格式错误');
        }
        records.add(_recordFromMap(row));
      }
      start += array.length;
    } while (start < total);
    if (records.length != total) {
      throw const BusProtocolFailure('设备白名单读取不完整');
    }
    requireUniqueBusPlates(records);
    return records;
  }

  Future<List<CameraWhitelistRecord>> _readAllNew(_BusSession session) async {
    final countResponse = await session.request(
      <String, dynamic>{
        'cmd': _whitelistOperation,
        'id': '999999',
        'operator_type': 'select_count',
      },
      '999999',
      BusWhitelistSchema.newSchema,
      requireState: true,
    );
    final total = _fieldInt(countResponse, 'total_count');
    if (total == null) {
      throw const BusProtocolFailure('设备白名单数量字段无效');
    }
    if (total < 0) throw const BusProtocolFailure('设备白名单数量无效');

    final records = <CameraWhitelistRecord>[];
    var start = 0;
    do {
      final pageSize =
          total == 0 ? busWhitelistPageSize : busWhitelistPageSize.clamp(0, total - start);
      final response = await session.request(
        <String, dynamic>{
          'cmd': _whitelistOperation,
          'id': '1321',
          'operator_type': 'select_fuzzy',
          'plate': '',
          'start_pos': start,
          'select_count': pageSize,
        },
        '1321',
        BusWhitelistSchema.newSchema,
        requireState: true,
      );
      final pageTotal = _fieldInt(response, 'total_count');
      if (pageTotal != null && pageTotal != total) {
        throw const BusProtocolFailure('读取期间设备白名单数量发生变化，请重试');
      }
      final rows = parseBusWhitelistRecords(
        response,
        requireRows: total > 0,
      );
      if (rows.length > pageSize) {
        throw const BusProtocolFailure('设备返回的白名单分页大小超出请求');
      }
      if (rows.isEmpty && total > 0) {
        throw const BusProtocolFailure('设备白名单读取不完整');
      }
      records.addAll(rows);
      start += rows.length;
    } while (start < total);
    if (records.length != total) {
      throw const BusProtocolFailure('设备白名单读取不完整');
    }
    requireUniqueBusPlates(records);
    return records;
  }

  bool _sameRecords(
    List<CameraWhitelistRecord> expected,
    List<CameraWhitelistRecord> actual,
  ) {
    if (expected.length != actual.length) return false;
    final actualByPlate = <String, CameraWhitelistRecord>{
      for (final record in actual) canonicalBusPlate(record.plate): record,
    };
    return expected.every((record) {
      final observed = actualByPlate[canonicalBusPlate(record.plate)];
      return observed != null && sameBusWhitelistRecord(record, observed);
    });
  }

  void _validateDeletedCount(Map<String, dynamic> response, int expected) {
    final deleted = _fieldInt(response, 'deleted');
    if (deleted == null) return;
    if (deleted < 0) {
      throw const BusProtocolFailure('设备删除响应 deleted 字段无效');
    }
    if (deleted != expected) {
      throw const BusProtocolFailure('设备删除响应 deleted 数量与删除前快照不一致');
    }
  }
}

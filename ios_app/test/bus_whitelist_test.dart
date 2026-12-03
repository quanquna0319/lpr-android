import 'dart:async';
import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:lpr_fieldconfig/data/net/vz_http_client.dart';
import 'package:lpr_fieldconfig/data/net/vz_private_whitelist_client.dart';
import 'package:lpr_fieldconfig/domain/models.dart';

const String _deviceId = 'bus-whitelist-test-device';

Device _device({String host = '10.0.0.89'}) => Device(
      id: _deviceId,
      name: 'BUS test camera',
      host: host,
      httpPort: 80,
      busPort: 8131,
      username: 'admin',
      createdAt: DateTime(2026, 12, 4),
      updatedAt: DateTime(2026, 12, 4),
    );

http.Client _fakeHttpClient() => MockClient((request) async {
      if (request.method == 'GET' && request.url.path == '/vb.htm') {
        return http.Response(
          'OK gethwinfo=^00:11:22:33:44:55^12345678-abcdef90^CAM^^1.2.3.4^^BUILD7',
          200,
        );
      }
      if (request.method == 'POST' && request.url.path == '/login.php') {
        return http.Response('OK', 200);
      }
      return http.Response('unexpected ${request.method} ${request.url}', 404);
    });

Map<String, dynamic> _recordJson({
  String plate = '粤B12345',
  String enableTime = '2026-12-04 01:23:45',
  String overdueTime = '2026-12-05 01:23:45',
  String segTimeStart = '07:11:33',
  String segTimeEnd = '08:00:00',
}) =>
    <String, dynamic>{
      'enable_time': enableTime,
      'overdue_time': overdueTime,
      'enable': 1,
      'seg_time_start': segTimeStart,
      'seg_time_end': segTimeEnd,
      'context': 'gate-1',
      'plate': plate,
      'need_alarm': 0,
    };

CameraWhitelistRecord _record({
  String plate = '粤B12345',
  String enableTime = '2026-12-04 01:23:45',
  String overdueTime = '2026-12-05 01:23:45',
  String segTimeStart = '07:11:33',
  String segTimeEnd = '08:00:00',
}) =>
    CameraWhitelistRecord.fromWireJson(
      _recordJson(
        plate: plate,
        enableTime: enableTime,
        overdueTime: overdueTime,
        segTimeStart: segTimeStart,
        segTimeEnd: segTimeEnd,
      ),
    );

Map<String, dynamic> _success(
  Map<String, dynamic> request, [
  Map<String, dynamic> extra = const <String, dynamic>{},
]) =>
    <String, dynamic>{
      'cmd': request['cmd'],
      'type': request['type'],
      'id': request['id'],
      'state': 200,
      if (request.containsKey('operator_type'))
        'operator_type': request['operator_type'],
      ...extra,
    };

Map<String, dynamic> _rejected(Map<String, dynamic> request) =>
    <String, dynamic>{
      ..._success(request),
      'state': 400,
    };

List<Map<String, dynamic>> _newReadReplies(
  Map<String, dynamic> request,
  int index,
) {
  if (request['cmd'] == 'start_login') {
    return <Map<String, dynamic>>[
      _success(request),
    ];
  }
  if (request['cmd'] == 'white_list_operator') {
    if (request['operator_type'] == 'select_count') {
      return <Map<String, dynamic>>[
        _success(request, <String, dynamic>{'total_count': 1}),
      ];
    }
    if (request['operator_type'] == 'select_fuzzy') {
      return <Map<String, dynamic>>[
        _success(request, <String, dynamic>{
          'total_count': 1,
          'dldb_rec': <dynamic>[_recordJson()],
        }),
      ];
    }
  }
  return <Map<String, dynamic>>[];
}

List<Map<String, dynamic>> _legacyReadReplies(
  Map<String, dynamic> request,
  int index,
) {
  if (request['cmd'] == 'start_login') {
    return <Map<String, dynamic>>[
      _success(request),
    ];
  }
  if (request['type'] == 'get_white_list_count') {
    return <Map<String, dynamic>>[
      _success(request, <String, dynamic>{
        'body': <String, dynamic>{'total_count': 1},
      }),
    ];
  }
  if (request['type'] == 'select_white_list') {
    return <Map<String, dynamic>>[
      _success(request, <String, dynamic>{
        'body': <String, dynamic>{
          'total_count': 1,
          'dldb_rec': <dynamic>[_recordJson()],
        },
      }),
    ];
  }
  return <Map<String, dynamic>>[];
}

class _FakeBusSocket implements BusSocketLike {
  _FakeBusSocket(this._respond);

  final List<Map<String, dynamic>> Function(
    Map<String, dynamic> request,
    int index,
  ) _respond;
  final List<List<int>> _writes = <List<int>>[];
  final StreamController<List<int>> _controller = StreamController<List<int>>();
  bool didConnect = false;
  bool _closed = false;

  @override
  Future<void> connect({required Duration timeout}) async {
    didConnect = true;
  }

  @override
  Stream<List<int>> get input => _controller.stream;

  @override
  void add(List<int> data) {
    _writes.add(List<int>.from(data));
    final request = jsonDecode(utf8.decode(data.skip(8).toList()))
        as Map<String, dynamic>;
    for (final reply in _respond(request, _writes.length)) {
      _controller.add(encodeBusFrame(utf8.encode(jsonEncode(reply))));
    }
  }

  @override
  Future<void> close() async {
    if (_closed) return;
    _closed = true;
    await _controller.close();
  }

  List<Map<String, dynamic>> get requests => _writes
      .map(
        (frame) =>
            jsonDecode(utf8.decode(frame.skip(8).toList()))
                as Map<String, dynamic>,
      )
      .toList();
}

void main() {
  setUp(() => RuntimeCredentials.set(_deviceId, 'runtime-only-password'));
  tearDown(() => RuntimeCredentials.forget(_deviceId));

  test('BUS frame encode/length and oversize rejection', () {
    final payload = utf8.encode('{"a":1}');
    final frame = encodeBusFrame(payload);
    expect(
      frame.sublist(0, 8),
      <int>[0x56, 0x5A, 0, 0, 0, 0, 0, payload.length],
    );
    expect(frame.sublist(8), payload);
    expect(busFramePayloadLength(frame.sublist(0, 8)), payload.length);

    expect(
      () => encodeBusFrame(List<int>.filled(busWhitelistMaxPayload + 1, 0)),
      throwsArgumentError,
    );
    expect(
      () => busFramePayloadLength(<int>[0x56, 0x5A, 0, 0, 0, 0x7D, 0x00, 0x01]),
      throwsA(isA<BusProtocolFailure>()),
    );
    expect(
      () => busFramePayloadLength(<int>[0, 0, 0, 0, 0, 0, 0, 0]),
      throwsA(isA<BusProtocolFailure>()),
    );
  });

  test('parse stringified and double-encoded dldb_rec', () {
    final stringified = jsonEncode(_recordJson());
    final doubleEncoded = jsonEncode(stringified);
    final response = <String, dynamic>{
      'dldb_rec': jsonEncode(<dynamic>[stringified, doubleEncoded]),
    };

    final records = parseBusWhitelistRecords(response, requireRows: true);
    expect(records, hasLength(2));
    expect(records.first.plate, '粤B12345');
    expect(records.first.enable, isTrue);
    expect(records.first.needAlarm, isFalse);
    expect(records.last.segTimeStart, '07:11:33');

    expect(
      parseBusWhitelistRecords(<String, dynamic>{'dldb_rec': null}),
      isEmpty,
    );
    expect(
      parseBusWhitelistRecords(<String, dynamic>{
        'dldb_rec': <dynamic>[],
      }),
      isEmpty,
    );
    expect(
      () => parseBusWhitelistRecords(
        <String, dynamic>{'dldb_rec': null},
        requireRows: true,
      ),
      throwsA(isA<BusProtocolFailure>()),
    );
  });

  test('minute precision for datetime, seconds for time window', () {
    final submitted = _record();
    final normalized = _record(
      enableTime: '2026-12-04 01:23:00',
      overdueTime: '2026-12-05 01:23:00',
    );
    final secondsChanged = _record(segTimeStart: '07:11:34');

    expect(sameBusWhitelistRecord(submitted, normalized), isTrue);
    expect(sameBusWhitelistRecord(submitted, secondsChanged), isFalse);
  });

  test('duplicate plates are rejected before writing', () {
    expect(
      () => requireUniqueBusPlates(<CameraWhitelistRecord>[
        _record(plate: '粤B12345'),
        _record(plate: ' 粤b12345 '),
      ]),
      throwsA(
        isA<BusProtocolFailure>().having(
          (error) => error.message,
          'message',
          contains('重复车牌'),
        ),
      ),
    );
  });

  test('AUTO falls back to LEGACY when NEW rejects before write', () async {
    final newSocket = _FakeBusSocket((request, index) => [
          _rejected(request),
        ]);
    final legacySocket = _FakeBusSocket(_legacyReadReplies);
    final sockets = <_FakeBusSocket>[newSocket, legacySocket];
    final client = VzPrivateWhitelistClient(
      httpClient: _fakeHttpClient(),
      socketFactory: (host, port) {
        expect(host, '10.0.0.89');
        expect(port, 8131);
        return sockets.removeAt(0);
      },
    );

    final result = await client.readAll(_device());

    expect(result, isA<VzSuccess<List<CameraWhitelistRecord>>>());
    expect(
      (result as VzSuccess<List<CameraWhitelistRecord>>).value.single.plate,
      '粤B12345',
    );
    expect(newSocket.didConnect, isTrue);
    expect(legacySocket.didConnect, isTrue);
    expect(newSocket.requests, hasLength(1));
    expect(newSocket.requests.first['cmd'], 'start_login');
  });

  test('explicit NEW reads paged records', () async {
    final socket = _FakeBusSocket(_newReadReplies);
    final client = VzPrivateWhitelistClient(
      schema: BusWhitelistSchema.newSchema,
      httpClient: _fakeHttpClient(),
      socketFactory: (host, port) => socket,
    );

    final result = await client.readAll(_device());

    expect(result, isA<VzSuccess<List<CameraWhitelistRecord>>>());
    expect(
      (result as VzSuccess<List<CameraWhitelistRecord>>).value.single.plate,
      '粤B12345',
    );
    expect(
      socket.requests
          .where((r) => r['operator_type'] == 'select_fuzzy')
          .single['start_pos'],
      0,
    );
  });

  test('explicit LEGACY treats non-200 state as protocol failure', () async {
    final socket = _FakeBusSocket((request, index) => [
          _rejected(request),
        ]);
    final client = VzPrivateWhitelistClient(
      schema: BusWhitelistSchema.legacy,
      httpClient: _fakeHttpClient(),
      socketFactory: (host, port) => socket,
    );

    final result = await client.readAll(_device());

    expect(result, isA<VzFailure<List<CameraWhitelistRecord>>>());
    expect(
      (result as VzFailure<List<CameraWhitelistRecord>>).message,
      contains('state=400'),
    );
    expect(socket.requests, hasLength(1));
  });

  test('AUTO does not fall back after NEW write was attempted', () async {
    final socket = _FakeBusSocket((request, index) {
      if (request['cmd'] == 'start_login') {
        return <Map<String, dynamic>>[_success(request)];
      }
      if (request['operator_type'] == 'update_or_add') {
        return <Map<String, dynamic>>[_rejected(request)];
      }
      return <Map<String, dynamic>>[];
    });
    final sockets = <_FakeBusSocket>[socket];
    final client = VzPrivateWhitelistClient(
      httpClient: _fakeHttpClient(),
      socketFactory: (host, port) => sockets.removeAt(0),
    );

    final result = await client.replaceAll(_device(), <CameraWhitelistRecord>[
      _record(),
    ]);

    expect(result, isA<VzFailure<void>>());
    expect(
      (result as VzFailure<void>).message,
      contains('新固件写入已被明确拒绝，停止 AUTO 回退'),
    );
    expect(
      socket.requests.any((r) => r['operator_type'] == 'update_or_add'),
      isTrue,
    );
    expect(sockets, isEmpty);
  });

  test('replaceAll verifies readback before confirming', () async {
    final socket = _FakeBusSocket((request, index) {
      if (request['cmd'] == 'start_login' ||
          request['operator_type'] == 'update_or_add') {
        return <Map<String, dynamic>>[_success(request)];
      }
      if (request['operator_type'] == 'select_count') {
        return <Map<String, dynamic>>[
          _success(request, <String, dynamic>{'total_count': 0}),
        ];
      }
      if (request['operator_type'] == 'select_fuzzy') {
        return <Map<String, dynamic>>[
          _success(request, <String, dynamic>{
            'total_count': 0,
            'dldb_rec': null,
          }),
        ];
      }
      return <Map<String, dynamic>>[];
    });
    final client = VzPrivateWhitelistClient(
      schema: BusWhitelistSchema.newSchema,
      httpClient: _fakeHttpClient(),
      socketFactory: (host, port) => socket,
    );

    final result = await client.replaceAll(_device(), <CameraWhitelistRecord>[
      _record(),
    ]);

    expect(result, isA<VzFailure<void>>());
    expect(
      (result as VzFailure<void>).message,
      contains('回读与提交内容不一致'),
    );
    expect(
      socket.requests.any((r) => r['operator_type'] == 'select_fuzzy'),
      isTrue,
    );
  });
}

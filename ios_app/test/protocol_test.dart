import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:lpr_fieldconfig/data/protocol/vz_hash.dart';
import 'package:lpr_fieldconfig/data/protocol/vz_login_encoder.dart';
import 'package:lpr_fieldconfig/data/protocol/parsers.dart';

void main() {
  test('VZ login auth vector admin/test', () {
    expect(loginAuth('admin', 'test'), 'hO1KrrBNUZd/JLs0TnfP6ddT1Ic=');
  });

  test('HTTP login encoder vectors', () {
    expect(
      encodeLogin(
        username: 'admin',
        password: 'admin',
        second: 2,
        minute: 50,
      ),
      'AgAAADIAAAAkqKJZNC+e9+PS8w==',
    );
    expect(
      encodeLogin(
        username: 'admin',
        password: '123456',
        second: 33,
        minute: 49,
      ),
      'IQAAADEAAABqTh2MtGpXvvDIH24=',
    );
  });

  test('hardware info parser', () {
    const body = 'OK gethwinfo=^00:11:22:33:44:55^12345678-abcdef90^CAM^'
        '^1.2.3.4^BUILD7';
    final info = parseHardwareInfo(body);
    expect(info, isNotNull);
    expect(info!.mac, '00:11:22:33:44:55');
    expect(info.serial, '12345678-ABCDEF90');
    expect(info.firmware!.text, '1.2.3.4');
  });

  test('strict IPv4 rejects leading zeros and out-of-range', () {
    expect(isStrictIpv4('192.168.1.1'), isTrue);
    expect(isStrictIpv4('192.168.001.1'), isFalse);
    expect(isStrictIpv4('192.168.1.256'), isFalse);
    expect(isScannableIpv4('192.168.1.1'), isTrue);
    expect(isScannableIpv4('8.8.8.8'), isFalse);
  });

  test('hash20 stable length', () {
    expect(hash20(utf8.encode('abc')).length, 20);
  });
}

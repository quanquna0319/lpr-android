// 移植自 Android 版 data/net/VzLoginEncoder.kt。
// 固件 /login.php 使用的 AES-CTR 登录编码器。
library;

import 'dart:convert';
import 'dart:typed_data';

import 'package:encrypt/encrypt.dart' as enc;

final List<int> _k0 = <int>[
  0xE5, 0xA4, 0xA9, 0xE5, 0xA4, 0xA9, 0x00, 0x00,
  0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
];

final enc.Key _loginKey = () {
  final key = enc.Key(Uint8List.fromList(_k0));
  final encrypter = enc.Encrypter(
    enc.AES(key, mode: enc.AESMode.ecb, padding: null),
  );
  return enc.Key(encrypter.encryptBytes(_k0, iv: enc.IV.fromLength(16)).bytes);
}();

String encodeLogin({
  required String username,
  required String password,
  required int second,
  required int minute,
}) {
  final header = ByteData(8)
    ..setUint32(0, second, Endian.little)
    ..setUint32(4, minute, Endian.little);
  final headerBytes = header.buffer.asUint8List();
  final counter = Uint8List(16)
    ..setRange(0, 8, headerBytes)
    ..fillRange(8, 16, 0);

  final plaintext = utf8.encode('$username:$password');
  final encrypter = enc.Encrypter(
    enc.AES(_loginKey, mode: enc.AESMode.ctr, padding: null),
  );
  final cipher = encrypter.encryptBytes(plaintext, iv: enc.IV(counter));
  return base64.encode(Uint8List.fromList([...headerBytes, ...cipher.bytes]));
}

String encodeLoginNow({
  required String username,
  required String password,
  DateTime? now,
}) {
  final time = now ?? DateTime.now();
  return encodeLogin(
    username: username,
    password: password,
    second: time.second,
    minute: time.minute,
  );
}

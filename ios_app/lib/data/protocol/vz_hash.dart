// 移植自 Android 版 data/net/VzHash.kt。
// 自定义 20 字节摘要与 HMAC 封装，用于私有 BUS 登录认证。
library;

import 'dart:convert';
import 'dart:typed_data';

int _mask(int value) => value & 0xFFFFFFFF;

int _rol(int value, int n) =>
    _mask((value << n) | (value >> (32 - n)));

int _ror(int value, int n) =>
    _mask((value >> n) | (value << (32 - n)));

int _f(int x, int y, int z) => _mask(z ^ (x & (y ^ z)));

int _g(int x, int y, int z) => _mask((x & y) | (z & (x | y)));

int _roundFunction(int i, int x, int y, int z) {
  if (i <= 19) return _f(x, y, z);
  if (i <= 39) return _mask(x ^ y ^ z);
  if (i <= 59) return _g(x, y, z);
  return _mask(x ^ y ^ z);
}

int _roundConstant(int i) {
  if (i <= 19) return 0x5A827999;
  if (i <= 39) return 0x6ED9EBA1;
  if (i <= 59) return 0x8F1BBCDC;
  return 0xCA62C1D6;
}

const List<int> _initialState = <int>[
  0x67452301,
  0xEFCDAB89,
  0x98BADCFE,
  0x10325476,
  0xC3D2E1F0,
];

class Hmac20Result {
  final Uint8List outer;
  final Uint8List inner;

  const Hmac20Result(this.outer, this.inner);
}

Uint8List hash20(List<int> data) {
  final padded = BytesBuilder(copy: true)
    ..add(data)
    ..addByte(0x80);
  while (padded.length % 64 != 56) {
    padded.addByte(0);
  }
  final bitLength = data.length * 8;
  final lengthBytes = ByteData(8)..setUint64(0, bitLength, Endian.big);
  padded.add(lengthBytes.buffer.asUint8List());

  var state = List<int>.from(_initialState);
  final bytes = padded.takeBytes();
  for (var offset = 0; offset < bytes.length; offset += 64) {
    final block = Uint8List.sublistView(bytes, offset, offset + 64);
    state = _compress(state, block);
  }

  final output = ByteData(20);
  for (var i = 0; i < 5; i++) {
    output.setUint32(i * 4, state[i], Endian.big);
  }
  return output.buffer.asUint8List();
}

List<int> _compress(List<int> h, Uint8List block) {
  final w = List<int>.filled(80, 0);
  for (var i = 0; i < 16; i++) {
    w[i] = ByteData.sublistView(block, i * 4, i * 4 + 4).getUint32(0, Endian.big);
  }
  for (var i = 16; i < 80; i++) {
    w[i] = _rol(_mask(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]), 1);
  }

  final r = List<int>.filled(80, 0);
  // Kotlin: fun r(index: Int) = if (index >= 0) rounds[index] else h[-index - 1]
  int rAt(int index) => index >= 0 ? r[index] : h[-index - 1];
  r[0] = _mask(
    h[4] + _f(h[1], h[2], h[3]) + _rol(h[0], 5) + w[0] + _roundConstant(0),
  );
  r[1] = _mask(
    h[3] + _f(h[0], _ror(h[1], 2), h[2]) + _rol(r[0], 5) + w[1] + _roundConstant(1),
  );
  r[2] = _mask(
    h[2] +
        _f(r[0], _ror(h[0], 2), _ror(h[1], 2)) +
        _rol(r[1], 5) +
        w[2] +
        _roundConstant(2),
  );
  for (var i = 3; i < 80; i++) {
    r[i] = _mask(
      _ror(rAt(i - 5), 2) +
          _roundFunction(
            i,
            rAt(i - 2),
            _ror(rAt(i - 3), 2),
            _ror(rAt(i - 4), 2),
          ) +
          _rol(rAt(i - 1), 5) +
          w[i] +
          _roundConstant(i),
    );
  }

  return <int>[
    _mask(h[0] + r[79]),
    _mask(h[1] + r[78]),
    _mask(h[2] + _ror(r[77], 2)),
    _mask(h[3] + _ror(r[76], 2)),
    _mask(h[4] + _ror(r[75], 2)),
  ];
}

Hmac20Result hmac20(List<int> key, List<int> message) {
  var effectiveKey = key;
  if (effectiveKey.length > 64) effectiveKey = hash20(effectiveKey);

  final keyBlock = Uint8List(64);
  keyBlock.setRange(0, effectiveKey.length, effectiveKey);

  final innerPad = Uint8List(64);
  final outerPad = Uint8List(64);
  for (var i = 0; i < 64; i++) {
    innerPad[i] = keyBlock[i] ^ 0x36;
    outerPad[i] = keyBlock[i] ^ 0x5C;
  }

  final innerMessage = Uint8List.fromList([...innerPad, ...message]);
  final inner = hash20(innerMessage);
  final outerMessage = Uint8List.fromList([...outerPad, ...inner]);
  final outer = hash20(outerMessage);
  return Hmac20Result(outer, inner);
}

String loginAuth(String username, String signature) {
  final result = hmac20(
    utf8.encode(username),
    utf8.encode(signature),
  );
  return base64.encode(result.outer);
}

// 移植自 Android 版 HardwareInfoParser / LanDiscoveryAddressing / Vz response parsers。
library;

import 'dart:convert';
import 'dart:io';

import 'package:collection/collection.dart';

import '../../domain/models.dart';

final RegExp _hardwareInfoRegex = RegExp(r'^\s*OK\s+gethwinfo=([^\r\n]*)$', caseSensitive: false);
final RegExp _macRegex = RegExp(r'[0-9a-f]{2}(:[0-9a-f]{2}){5}', caseSensitive: false);
final RegExp _serialRegex = RegExp(r'[0-9a-f]{8}-[0-9a-f]{8}', caseSensitive: false);
final RegExp _firmwareRegex = RegExp(
  r'\^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})\^',
);
final RegExp _discoveryFirmwareRegex = RegExp(
  r'(?:softwareversion|software_version|firmware|version)\s*[:=]\s*(\d+)\.(\d+)\.(\d+)\.(\d+)',
  caseSensitive: false,
);

class HardwareInfo {
  final String mac;
  final String serial;
  final String name;
  final FirmwareVersion? firmware;
  final String build;

  const HardwareInfo({
    required this.mac,
    required this.serial,
    required this.name,
    this.firmware,
    this.build = '',
  });
}

HardwareInfo? parseHardwareInfo(String body) {
  final match = _hardwareInfoRegex.firstMatch(body);
  if (match == null) return null;
  final payload = match.group(1) ?? '';
  final parts = payload.split('^');
  final mac = _macRegex.firstMatch(payload)?.group(0) ?? '';
  final serialMatch = _serialRegex.firstMatch(payload);
  final serial = serialMatch?.group(0)?.toUpperCase() ?? '';
  final name = parts.length > 3 ? parts[3] : '';
  final firmwareMatch = _firmwareRegex.firstMatch(payload);
  FirmwareVersion? firmware;
  if (firmwareMatch != null) {
    firmware = FirmwareVersion(
      major: int.parse(firmwareMatch.group(1)!),
      minor: int.parse(firmwareMatch.group(2)!),
      patch: int.parse(firmwareMatch.group(3)!),
      build: int.parse(firmwareMatch.group(4)!),
    );
  }
  final build = parts.length > 6 ? parts[6] : '';
  return HardwareInfo(
    mac: mac,
    serial: serial,
    name: name,
    firmware: firmware,
    build: build,
  );
}

bool isHardwareInfoOk(String body) {
  final trimmed = body.trim().toLowerCase();
  return trimmed.startsWith('ok gethwinfo=') || trimmed.startsWith('ok=');
}

FirmwareVersion? parseDiscoveryFirmware(String body) {
  final match = _discoveryFirmwareRegex.firstMatch(body);
  if (match == null) return null;
  return FirmwareVersion(
    major: int.parse(match.group(1)!),
    minor: int.parse(match.group(2)!),
    patch: int.parse(match.group(3)!),
    build: int.parse(match.group(4)!),
  );
}

final RegExp _strictIpv4 = RegExp(
  r'^(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})$',
);

bool isStrictIpv4(String value) {
  if (!_strictIpv4.hasMatch(value.trim())) return false;
  return value.trim().split('.').every((part) {
    if (part.length > 1 && part.startsWith('0')) return false;
    final parsed = int.tryParse(part);
    return parsed != null && parsed >= 0 && parsed <= 255;
  });
}

bool isScannableIpv4(String value) {
  if (!isStrictIpv4(value)) return false;
  final octets = value.trim().split('.').map(int.parse).toList();
  if (octets[0] == 10 || octets[0] == 127) return true;
  if (octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31) return true;
  if (octets[0] == 192 && octets[1] == 168) return true;
  if (octets[0] == 169 && octets[1] == 254) return true;
  return false;
}

/// 枚举本 /24 的 1..254，再追加 seed 主机；保留首次出现顺序。
List<String> discoveryTargets(String networkIp, Iterable<String> seedHosts) {
  final result = <String>[];
  final seen = <String>{};
  void add(String address) {
    if (isStrictIpv4(address) && seen.add(address)) result.add(address);
  }

  if (isStrictIpv4(networkIp)) {
    final base = networkIp.trim().split('.').take(3).join('.');
    for (var host = 1; host <= 254; host++) {
      final candidate = '$base.$host';
      if (candidate != networkIp.trim()) add(candidate);
    }
  }
  for (final seed in seedHosts) {
    add(seed);
  }
  return result;
}

/// 本机的 /24  IP（尽力而为；iOS 无 NetworkInterface 等价 API 时由调用方传入）。
Future<String?> localNetworkIp() async {
  try {
    for (final interface in await NetworkInterface.list(
      includeLoopback: false,
      type: InternetAddressType.IPv4,
    )) {
      for (final address in interface.addresses) {
        if (isScannableIpv4(address.address)) return address.address;
      }
    }
  } catch (_) {
    // Flutter iOS 不暴露 dart:io NetworkInterface：由上层注入。
  }
  return null;
}

Map<String, String> parseKeyValueResponse(String body) {
  final result = <String, String>{};
  final trimmed = body.trim();
  if (trimmed.startsWith('{')) {
    try {
      final decoded = jsonDecode(trimmed);
      if (decoded is Map) {
        decoded.forEach((key, value) => result[key.toString()] = value.toString());
      }
    } catch (_) {}
    return result;
  }
  for (final line in trimmed.split(RegExp(r'[\r\n&]+'))) {
    final index = line.indexOf('=');
    if (index <= 0) continue;
    result[line.substring(0, index).trim()] =
        line.substring(index + 1).trim();
  }
  return result;
}

NetworkConfig? parseNetworkConfig(String body, {int httpPort = 80}) {
  final values = parseKeyValueResponse(body);
  String? pick(List<String> keys) {
    for (final key in keys) {
      final value = values.entries
          .where((entry) => entry.key.toLowerCase() == key.toLowerCase())
          .map((entry) => entry.value)
          .firstOrNull;
      if (value != null && value.isNotEmpty) return value;
    }
    return null;
  }

  final ip = pick(['netip', 'ip', 'ipaddress']);
  final mask = pick(['netmask', 'subnetmask']);
  final gateway = pick(['gateway', 'getegateway']);
  final dns = pick(['dnsip', 'dns']) ?? '';
  if (ip == null || mask == null) return null;
  return NetworkConfig(
    ip: ip,
    netmask: mask,
    gateway: gateway ?? '',
    dns: dns,
    httpPort: httpPort,
  );
}

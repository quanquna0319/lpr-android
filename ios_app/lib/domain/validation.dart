// 移植自 Android 版 domain/Validation.kt，规则逐条对应。
library;

import 'dart:convert';

enum ValidationField {
  ipv4,
  netmask,
  gateway,
  dns,
  port,
  plate,
  timeRange,
  bitrate,
  osd,
  ruleName,
  plateWidth,
  triggerGap,
  config,
  csv,
}

enum ValidationCode {
  required,
  malformed,
  outOfRange,
  leadingZero,
  notInSubnet,
  forbiddenCharacter,
  formulaInjection,
  startAfterEnd,
  minGreaterThanMax,
  unsupported,
}

class ValidationIssue {
  final ValidationField field;
  final ValidationCode code;
  final String message;

  const ValidationIssue(this.field, this.code, this.message);

  @override
  String toString() => '$field/$code: $message';
}

sealed class ValidationResult {
  const ValidationResult();

  bool get isValid => this is ValidationValid;

  List<ValidationIssue> get issues => switch (this) {
    ValidationValid() => const [],
    ValidationInvalid(:final issues) => issues,
  };

  static ValidationResult combine(Iterable<ValidationResult> results) {
    final issues = <ValidationIssue>[];
    for (final result in results) {
      issues.addAll(result.issues);
    }
    return issues.isEmpty
        ? const ValidationValid()
        : ValidationInvalid(issues);
  }
}

class ValidationValid extends ValidationResult {
  const ValidationValid();
}

class ValidationInvalid extends ValidationResult {
  @override
  final List<ValidationIssue> issues;

  const ValidationInvalid(this.issues);
}

final RegExp _ipv4Regex = RegExp(
  r'^(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})$',
);
final RegExp _timeRegex = RegExp(r'^([0-9]{2}):([0-9]{2}):([0-9]{2})$');
const List<String> _formulaPrefixes = ['=', '+', '-', '@'];

class Validators {
  const Validators._();

  static ValidationResult ipv4(String value, {ValidationField field = ValidationField.ipv4}) {
    if (value.trim().isEmpty) {
      return ValidationInvalid([
        ValidationIssue(field, ValidationCode.required, 'IP 地址不能为空'),
      ]);
    }
    if (!_ipv4Regex.hasMatch(value.trim())) {
      return ValidationInvalid([
        ValidationIssue(field, ValidationCode.malformed, 'IP 地址格式不正确'),
      ]);
    }
    final parts = value.trim().split('.');
    for (final part in parts) {
      if (part.length > 1 && part.startsWith('0')) {
        return ValidationInvalid([
          ValidationIssue(field, ValidationCode.leadingZero, 'IP 段不允许前导零'),
        ]);
      }
      final parsed = int.parse(part);
      if (parsed < 0 || parsed > 255) {
        return ValidationInvalid([
          ValidationIssue(field, ValidationCode.outOfRange, 'IP 段必须在 0–255 之间'),
        ]);
      }
    }
    return const ValidationValid();
  }

  static ValidationResult netmask(String value) {
    final base = ipv4(value, field: ValidationField.netmask);
    if (!base.isValid) return base;
    final bits = value
        .trim()
        .split('.')
        .map((part) => int.parse(part).toRadixString(2).padLeft(8, '0'))
        .join();
    final firstZero = bits.indexOf('0');
    if (firstZero >= 0 && bits.contains('1', firstZero)) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.netmask,
          ValidationCode.malformed,
          '子网掩码的 1 必须连续',
        ),
      ]);
    }
    return const ValidationValid();
  }

  static ValidationResult port(int value) {
    if (value < 1 || value > 65535) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.port,
          ValidationCode.outOfRange,
          '端口必须在 1–65535 之间',
        ),
      ]);
    }
    return const ValidationValid();
  }

  static ValidationResult dns(String value) {
    if (value.trim().isEmpty) return const ValidationValid();
    return ipv4(value, field: ValidationField.dns);
  }

  static int? _ipv4ToInt(String value) {
    if (!_ipv4Regex.hasMatch(value.trim())) return null;
    var result = 0;
    for (final part in value.trim().split('.')) {
      result = (result << 8) | int.parse(part);
    }
    return result;
  }

  static ValidationResult gatewaySameSubnet(
    String ip,
    String mask,
    String gateway,
  ) {
    final base = ipv4(gateway, field: ValidationField.gateway);
    if (!base.isValid) return base;
    final ipInt = _ipv4ToInt(ip);
    final maskInt = _ipv4ToInt(mask);
    final gatewayInt = _ipv4ToInt(gateway);
    if (ipInt == null || maskInt == null || gatewayInt == null) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.gateway,
          ValidationCode.malformed,
          '无法解析网关或子网',
        ),
      ]);
    }
    if ((ipInt & maskInt) != (gatewayInt & maskInt)) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.gateway,
          ValidationCode.notInSubnet,
          '网关与新 IP 不在同一子网',
        ),
      ]);
    }
    return const ValidationValid();
  }

  static String normalizePlate(String value) => value.trim().toUpperCase();

  static ValidationResult plate(String value) {
    final normalized = normalizePlate(value);
    if (normalized.isEmpty) {
      return const ValidationInvalid([
        ValidationIssue(ValidationField.plate, ValidationCode.required, '车牌不能为空'),
      ]);
    }
    if (normalized.length < 7 || normalized.length > 8) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.plate,
          ValidationCode.outOfRange,
          '车牌长度必须为 7–8 位',
        ),
      ]);
    }
    for (final rune in normalized.runes) {
      if (rune == 0x2C) {
        return const ValidationInvalid([
          ValidationIssue(
            ValidationField.plate,
            ValidationCode.forbiddenCharacter,
            '车牌不能包含逗号',
          ),
        ]);
      }
      if (rune <= 0x1F || rune == 0x7F) {
        return const ValidationInvalid([
          ValidationIssue(
            ValidationField.plate,
            ValidationCode.forbiddenCharacter,
            '车牌不能包含控制字符',
          ),
        ]);
      }
      if (rune == 0x20 || RegExp(r'\s').hasMatch(String.fromCharCode(rune))) {
        return const ValidationInvalid([
          ValidationIssue(
            ValidationField.plate,
            ValidationCode.forbiddenCharacter,
            '车牌不能包含空白字符',
          ),
        ]);
      }
    }
    if (_formulaPrefixes.contains(normalized[0])) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.plate,
          ValidationCode.formulaInjection,
          '车牌不能以公式符号开头',
        ),
      ]);
    }
    return const ValidationValid();
  }

  static bool _isValidTime(String value) {
    final match = _timeRegex.firstMatch(value);
    if (match == null) return false;
    final hour = int.parse(match.group(1)!);
    final minute = int.parse(match.group(2)!);
    final second = int.parse(match.group(3)!);
    return hour < 24 && minute < 60 && second < 60;
  }

  static ValidationResult timeRange(String start, String end) {
    if (!_isValidTime(start) || !_isValidTime(end)) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.timeRange,
          ValidationCode.malformed,
          '时间格式必须为 HH:mm:ss',
        ),
      ]);
    }
    if (start.compareTo(end) > 0) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.timeRange,
          ValidationCode.startAfterEnd,
          '开始时间不能晚于结束时间',
        ),
      ]);
    }
    return const ValidationValid();
  }

  static ValidationResult bitrate(int value, {required bool vbr}) {
    final low = vbr ? 100 : 512;
    final high = vbr ? 4095 : 4999;
    if (value < low || value > high) {
      return ValidationInvalid([
        ValidationIssue(
          ValidationField.bitrate,
          ValidationCode.outOfRange,
          '码率必须在 $low–$high 之间',
        ),
      ]);
    }
    return const ValidationValid();
  }

  static ValidationResult osdCoordinate(int value) {
    if (value < 0 || value > 100) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.osd,
          ValidationCode.outOfRange,
          'OSD 坐标必须在 0–100 之间',
        ),
      ]);
    }
    return const ValidationValid();
  }

  static ValidationResult rule({
    required String name,
    required int triggerGap,
    required int minPlateWidth,
    required int maxPlateWidth,
  }) {
    final issues = <ValidationIssue>[];
    if (name.trim().isEmpty) {
      issues.add(
        const ValidationIssue(
          ValidationField.ruleName,
          ValidationCode.required,
          '规则名称不能为空',
        ),
      );
    }
    if (minPlateWidth <= 0 || maxPlateWidth <= 0) {
      issues.add(
        const ValidationIssue(
          ValidationField.plateWidth,
          ValidationCode.outOfRange,
          '车牌宽度必须大于 0',
        ),
      );
    } else if (minPlateWidth > maxPlateWidth) {
      issues.add(
        const ValidationIssue(
          ValidationField.plateWidth,
          ValidationCode.minGreaterThanMax,
          '最小车牌宽度不能大于最大宽度',
        ),
      );
    }
    if (triggerGap < 0 || triggerGap > 255) {
      issues.add(
        const ValidationIssue(
          ValidationField.triggerGap,
          ValidationCode.outOfRange,
          '触发间隔必须在 0–255 之间',
        ),
      );
    }
    return issues.isEmpty ? const ValidationValid() : ValidationInvalid(issues);
  }

  static ValidationResult configJson(String raw) {
    if (raw.trim().isEmpty) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.config,
          ValidationCode.required,
          '配置内容不能为空',
        ),
      ]);
    }
    try {
      jsonDecode(raw);
      return const ValidationValid();
    } catch (_) {
      return const ValidationInvalid([
        ValidationIssue(
          ValidationField.config,
          ValidationCode.malformed,
          '配置不是合法 JSON',
        ),
      ]);
    }
  }
}

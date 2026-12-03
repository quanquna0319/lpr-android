// RFC4180 CSV 编解码，移植 Android 版 CsvCodec 的关键规则。
library;

import 'package:uuid/uuid.dart';

import '../domain/models.dart';
import '../domain/validation.dart';

class CsvRowError {
  final int rowNumber;
  final String message;
  final List<ValidationIssue> issues;

  const CsvRowError({
    required this.rowNumber,
    required this.message,
    this.issues = const [],
  });
}

class WhitelistImportResult {
  final List<WhitelistEntry> entries;
  final List<CsvRowError> errors;

  const WhitelistImportResult({required this.entries, required this.errors});
}

class ParsedCsv {
  final List<List<String>> rows;
  final List<CsvRowError> errors;

  const ParsedCsv({required this.rows, required this.errors});

  bool get hasErrors => errors.isNotEmpty;
}

class CsvCodec {
  const CsvCodec._();

  static ParsedCsv parse(String raw) {
    var text = raw;
    if (text.startsWith('\uFEFF')) text = text.substring(1);
    final rows = <List<String>>[];
    final errors = <CsvRowError>[];
    final field = StringBuffer();
    final row = <String>[];
    var inQuotes = false;
    void finishField() {
      row.add(field.toString());
      field.clear();
    }

    void finishRow() {
      finishField();
      if (row.length == 1 && row.first.isEmpty) {
        row.clear();
      } else {
        rows.add(List<String>.from(row));
        row.clear();
      }
    }

    for (var i = 0; i < text.length; i++) {
      final char = text[i];
      if (inQuotes) {
        if (char == '"') {
          if (i + 1 < text.length && text[i + 1] == '"') {
            field.write('"');
            i++;
          } else {
            inQuotes = false;
          }
        } else {
          field.write(char);
        }
        continue;
      }
      if (char == '"' && field.isEmpty) {
        inQuotes = true;
      } else if (char == ',') {
        finishField();
      } else if (char == '\n') {
        finishRow();
      } else if (char == '\r') {
        if (i + 1 < text.length && text[i + 1] == '\n') i++;
        finishRow();
      } else {
        field.write(char);
      }
    }
    if (field.isNotEmpty || row.isNotEmpty) finishRow();

    if (inQuotes) {
      errors.add(
        const CsvRowError(
          rowNumber: -1,
          message: 'CSV 存在未闭合的引号',
        ),
      );
    }

    return ParsedCsv(rows: rows, errors: errors);
  }

  static String _escape(String value) {
    final needsQuoting = value.contains(',') ||
        value.contains('"') ||
        value.contains('\n') ||
        value.contains('\r');
    final escaped = value.replaceAll('"', '""');
    return needsQuoting ? '"$escaped"' : escaped;
  }

  static String _safe(String value) {
    final trimmed = value.trim();
    if (trimmed.isNotEmpty && ['=', '+', '-', '@'].contains(trimmed[0])) {
      return "'$trimmed";
    }
    return value;
  }

  static String encode(
    List<String> headers,
    Iterable<List<String>> rows, {
    bool bom = true,
  }) {
    final buffer = StringBuffer();
    if (bom) buffer.write('\uFEFF');
    buffer.writeln(headers.map(_escape).join(','));
    for (final row in rows) {
      buffer.writeln(row.map((cell) => _escape(_safe(cell))).join(','));
    }
    return buffer.toString();
  }

  static const List<String> whitelistHeaders = [
    'ID',
    '车牌号码',
    '是否启用',
    '建档时间',
    '过期时间',
    '启用时间段',
    '时间段',
    '报警',
    '车辆代码',
    '车牌备注',
  ];

  static String whitelistToCsv(Iterable<WhitelistEntry> entries) {
    return encode(
      whitelistHeaders,
      entries.map((entry) => <String>[
        entry.id,
        entry.plate,
        entry.enabled ? '1' : '0',
        '',
        entry.expiresAt?.toIso8601String().substring(0, 10) ?? '',
        entry.useTimeRange ? '1' : '0',
        '${entry.timeStart}-${entry.timeEnd}',
        entry.alarm ? '1' : '0',
        entry.vehicleCode,
        entry.remark,
      ]),
    );
  }

  static WhitelistImportResult parseWhitelist(String raw) {
    final parsed = parse(raw);
    if (parsed.rows.isEmpty) {
      return const WhitelistImportResult(entries: [], errors: []);
    }
    final header = parsed.rows.first;
    final index = <String, int>{};
    for (var i = 0; i < header.length; i++) {
      index[header[i].trim()] = i;
    }
    String cell(List<String> row, String name) {
      final i = index[name];
      if (i == null || i >= row.length) return '';
      return row[i].trim();
    }

    final errors = <CsvRowError>[...parsed.errors];
    final entries = <WhitelistEntry>[];
    for (var r = 1; r < parsed.rows.length; r++) {
      final row = parsed.rows[r];
      final plate = cell(row, '车牌号码');
      final validation = Validators.plate(plate);
      if (!validation.isValid) {
        errors.add(
          CsvRowError(
            rowNumber: r + 1,
            message: '车牌校验失败',
            issues: validation.issues,
          ),
        );
        continue;
      }
      final timeRange = cell(row, '时间段').split('-');
      entries.add(
        WhitelistEntry(
          id: cell(row, 'ID').isEmpty ? const Uuid().v4() : cell(row, 'ID'),
          plate: Validators.normalizePlate(plate),
          enabled: cell(row, '是否启用') != '0',
          expiresAt: DateTime.tryParse(cell(row, '过期时间')),
          useTimeRange: cell(row, '启用时间段') == '1',
          timeStart: timeRange.isNotEmpty && timeRange[0].isNotEmpty
              ? timeRange[0]
              : '00:00:00',
          timeEnd: timeRange.length > 1 && timeRange[1].isNotEmpty
              ? timeRange[1]
              : '23:59:59',
          alarm: cell(row, '报警') == '1',
          vehicleCode: cell(row, '车辆代码'),
          remark: cell(row, '车牌备注'),
        ),
      );
    }
    return WhitelistImportResult(entries: entries, errors: errors);
  }
}

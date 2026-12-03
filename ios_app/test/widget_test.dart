import 'package:flutter_test/flutter_test.dart';
import 'package:lpr_fieldconfig/data/csv_codec.dart';

void main() {
  test('CSV 导出包含 BOM 与中文表头', () {
    final csv = CsvCodec.whitelistToCsv(const []);
    expect(csv.startsWith('\uFEFF'), isTrue);
    expect(csv, contains('车牌号码'));
  });

  test('CSV 导入会校验车牌并跳过非法行', () {
    final csv = '\uFEFF车牌号码,是否启用\n京A12345,1\nBAD,1\n';
    final result = CsvCodec.parseWhitelist(csv);
    expect(result.entries.length, 1);
    expect(result.entries.first.plate, '京A12345');
    expect(result.errors.length, 1);
  });
}

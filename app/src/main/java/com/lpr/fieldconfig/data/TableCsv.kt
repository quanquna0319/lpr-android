package com.lpr.fieldconfig.data

import com.lpr.fieldconfig.domain.ValidationCode
import com.lpr.fieldconfig.domain.ValidationField
import com.lpr.fieldconfig.domain.ValidationIssue
import com.lpr.fieldconfig.domain.ValidationResult
import com.lpr.fieldconfig.domain.Validators

/** Source-compatible whitelist CSV. Export always starts with a UTF-8 BOM. */
object WhitelistCsv {
    val HEADER: List<String> = listOf(
        "ID",
        "车牌号码",
        "是否启用",
        "建档时间",
        "过期时间",
        "启用时间段",
        "时间段",
        "报警",
        "车辆代码",
        "车牌备注",
    )

    fun export(entries: List<WhitelistEntry>): ByteArray {
        val rows = mutableListOf(HEADER)
        entries.forEach { entry ->
            val fields = listOf(
                entry.sourceId ?: entry.id.takeIf { it > 0 }?.toString().orEmpty(),
                entry.plate,
                booleanText(entry.enabled),
                CsvCodec.formatTimestamp(entry.createdAt),
                entry.expiresAt?.let(CsvCodec::formatTimestamp).orEmpty(),
                booleanText(entry.useTimeRange),
                entry.timeStart + "-" + entry.timeEnd,
                booleanText(entry.alarm),
                entry.vehicleCode,
                entry.remark,
            )
            fields.forEachIndexed { index, value -> requireSafe(value, HEADER[index]) }
            rows.add(fields)
        }
        return CsvCodec.export(rows)
    }

    fun import(text: String): CsvImportResult<WhitelistEntry> {
        val parsed = CsvCodec.parse(text)
        if (parsed.errors.isNotEmpty()) return CsvImportResult(emptyList(), parsed.errors)
        if (parsed.rows.isEmpty()) {
            return CsvImportResult(emptyList(), listOf(CsvRowError(1, "CSV 文件为空")))
        }
        if (parsed.rows.first() != HEADER) {
            return CsvImportResult(emptyList(), listOf(CsvRowError(1, "白名单 CSV 表头与源格式不匹配")))
        }

        val entries = mutableListOf<WhitelistEntry>()
        val errors = mutableListOf<CsvRowError>()
        parsed.rows.drop(1).forEachIndexed { index, row ->
            val rowNumber = index + 2
            if (row.isEmpty() || row.all { it.isBlank() }) return@forEachIndexed
            if (row.size != HEADER.size) {
                errors.add(CsvRowError(rowNumber, "列数应为 " + HEADER.size + "，实际为 " + row.size))
                return@forEachIndexed
            }
            val values = HEADER.mapIndexed { column, name -> name to row[column] }
            val injectionIssues = values.flatMap { (name, value) ->
                CsvCodec.assertSafeField(value, name, rowNumber)
            }
            if (injectionIssues.isNotEmpty()) {
                errors.add(CsvRowError(rowNumber, "包含不允许的公式前缀", injectionIssues))
                return@forEachIndexed
            }

            val plate = Validators.normalizePlate(row[1])
            val plateResult = Validators.plate(plate)
            val enabled = CsvCodec.parseBoolean(row[2])
            val createdAt = CsvCodec.parseTimestamp(row[3])
            val expiresAt = if (row[4].isBlank()) null else CsvCodec.parseTimestamp(row[4])
            val useTimeRange = CsvCodec.parseBoolean(row[5])
            val alarm = if (row[7].isBlank()) false else CsvCodec.parseBoolean(row[7])
            val timeParts = row[6].split('-', limit = 2)
            val timeStart = timeParts.getOrNull(0)?.trim().orEmpty()
            val timeEnd = timeParts.getOrNull(1)?.trim().orEmpty()
            val timeResult = Validators.timeRange(timeStart, timeEnd)

            val issues = buildList {
                if (!plateResult.isValid) addAll((plateResult as ValidationResult.Invalid).issues)
                if (enabled == null) add(ValidationIssue(ValidationField.CSV, ValidationCode.MALFORMED, "是否启用无法解析"))
                if (createdAt == null) add(ValidationIssue(ValidationField.CSV, ValidationCode.MALFORMED, "建档时间无法解析"))
                if (row[4].isNotBlank() && expiresAt == null) add(ValidationIssue(ValidationField.CSV, ValidationCode.MALFORMED, "过期时间无法解析"))
                if (useTimeRange == null) add(ValidationIssue(ValidationField.CSV, ValidationCode.MALFORMED, "启用时间段无法解析"))
                if (row[7].isNotBlank() && alarm == null) add(ValidationIssue(ValidationField.CSV, ValidationCode.MALFORMED, "报警无法解析"))
                if (!timeResult.isValid) addAll((timeResult as ValidationResult.Invalid).issues)
                if (expiresAt != null && createdAt != null && expiresAt < createdAt) {
                    add(ValidationIssue(ValidationField.CSV, ValidationCode.START_AFTER_END, "过期时间不能早于建档时间"))
                }
            }
            if (issues.isNotEmpty()) {
                errors.add(CsvRowError(rowNumber, "白名单记录校验失败", issues))
                return@forEachIndexed
            }

            entries.add(
                WhitelistEntry(
                    sourceId = row[0].trim().takeIf { it.isNotEmpty() },
                    plate = plate,
                    enabled = enabled!!,
                    createdAt = createdAt!!,
                    expiresAt = expiresAt,
                    useTimeRange = useTimeRange!!,
                    timeStart = timeStart,
                    timeEnd = timeEnd,
                    alarm = alarm ?: false,
                    vehicleCode = row[8],
                    remark = row[9],
                ),
            )
        }
        return CsvImportResult(entries, errors)
    }

    private fun booleanText(value: Boolean): String = if (value) "是" else "否"

    private fun requireSafe(value: String, field: String) {
        if (Validators.isFormulaPrefix(value)) {
            throw CsvExportException(field + " 包含公式前缀，已阻止导出")
        }
    }
}

/** Plate-history CSV uses the source vocabulary with normalized header whitespace. */
object PlateCsv {
    val HEADER: List<String> = listOf("ID", "时间", "车牌号码", "车牌颜色", "触发类型", "车牌类型")

    fun export(records: List<PlateRecord>): ByteArray {
        val rows = mutableListOf(HEADER)
        records.forEach { record ->
            val fields = listOf(
                record.sourceId ?: record.id.takeIf { it > 0 }?.toString().orEmpty(),
                CsvCodec.formatTimestamp(record.capturedAt),
                record.plate,
                record.plateColor,
                record.triggerType,
                record.plateType,
            )
            fields.forEachIndexed { index, value -> requireSafe(value, HEADER[index]) }
            rows.add(fields)
        }
        return CsvCodec.export(rows)
    }

    fun import(text: String): CsvImportResult<PlateRecord> {
        val parsed = CsvCodec.parse(text)
        if (parsed.errors.isNotEmpty()) return CsvImportResult(emptyList(), parsed.errors)
        if (parsed.rows.isEmpty()) return CsvImportResult(emptyList(), listOf(CsvRowError(1, "CSV 文件为空")))
        val header = parsed.rows.first().map { it.trim() }
        if (header != HEADER) {
            return CsvImportResult(emptyList(), listOf(CsvRowError(1, "车牌记录 CSV 表头与源格式不匹配")))
        }

        val records = mutableListOf<PlateRecord>()
        val errors = mutableListOf<CsvRowError>()
        parsed.rows.drop(1).forEachIndexed { index, row ->
            val rowNumber = index + 2
            if (row.isEmpty() || row.all { it.isBlank() }) return@forEachIndexed
            if (row.size != HEADER.size) {
                errors.add(CsvRowError(rowNumber, "列数应为 " + HEADER.size + "，实际为 " + row.size))
                return@forEachIndexed
            }
            val injectionIssues = HEADER.flatMap { name ->
                val value = row[HEADER.indexOf(name)]
                CsvCodec.assertSafeField(value, name, rowNumber)
            }
            if (injectionIssues.isNotEmpty()) {
                errors.add(CsvRowError(rowNumber, "包含不允许的公式前缀", injectionIssues))
                return@forEachIndexed
            }
            val plate = row[2].trim()
            val plateResult = Validators.plate(plate)
            val capturedAt = CsvCodec.parseTimestamp(row[1])
            val issues = buildList {
                if (!plateResult.isValid) addAll((plateResult as ValidationResult.Invalid).issues)
                if (capturedAt == null) add(ValidationIssue(ValidationField.CSV, ValidationCode.MALFORMED, "时间无法解析"))
            }
            if (issues.isNotEmpty()) {
                errors.add(CsvRowError(rowNumber, "车牌记录校验失败", issues))
                return@forEachIndexed
            }
            records.add(
                PlateRecord(
                    sourceId = row[0].trim().takeIf { it.isNotEmpty() },
                    plate = plate,
                    capturedAt = capturedAt!!,
                    plateColor = row[3],
                    triggerType = row[4],
                    plateType = row[5],
                ),
            )
        }
        return CsvImportResult(records, errors)
    }

    private fun requireSafe(value: String, field: String) {
        if (Validators.isFormulaPrefix(value)) {
            throw CsvExportException(field + " 包含公式前缀，已阻止导出")
        }
    }
}

class CsvExportException(message: String) : Exception(message)

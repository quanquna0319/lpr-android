package com.lpr.fieldconfig.data

import com.lpr.fieldconfig.domain.ValidationCode
import com.lpr.fieldconfig.domain.ValidationField
import com.lpr.fieldconfig.domain.ValidationIssue
import com.lpr.fieldconfig.domain.Validators
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One bad CSV row does not discard the rest of an import. */
data class CsvRowError(
    val rowNumber: Int,
    val message: String,
    val issues: List<ValidationIssue> = emptyList(),
)

data class CsvImportResult<T>(
    val rows: List<T>,
    val errors: List<CsvRowError> = emptyList(),
) {
    val isSuccessful: Boolean get() = errors.isEmpty()
}

data class ParsedCsv(
    val rows: List<List<String>>,
    val errors: List<CsvRowError>,
)

/** RFC4180 codec plus strict, spreadsheet-safe field validation. */
object CsvCodec {
    private val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val dateTimeFormatters = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss", Locale.ROOT),
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT),
    )
    private val dateFormatters = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT),
        DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.ROOT),
    )

    fun parse(text: String): ParsedCsv {
        val normalized = text.removePrefix("\uFEFF")
        val rows = mutableListOf<List<String>>()
        val errors = mutableListOf<CsvRowError>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var afterQuote = false
        var rowNumber = 1
        var index = 0

        fun endField() {
            row.add(field.toString())
            field.setLength(0)
            afterQuote = false
        }

        fun endRow() {
            endField()
            rows.add(row.toList())
            row.clear()
            rowNumber++
            afterQuote = false
        }

        while (index < normalized.length) {
            val char = normalized[index]
            if (inQuotes) {
                if (char == '"') {
                    if (index + 1 < normalized.length && normalized[index + 1] == '"') {
                        field.append('"')
                        index += 2
                        continue
                    }
                    inQuotes = false
                    afterQuote = true
                } else {
                    field.append(char)
                }
                index++
                continue
            }

            when {
                afterQuote && (char == ',' || char == '\r' || char == '\n') -> {
                    if (char == ',') {
                        endField()
                        index++
                    } else {
                        endRow()
                        if (char == '\r' && index + 1 < normalized.length && normalized[index + 1] == '\n') index++
                        index++
                    }
                }
                afterQuote -> {
                    errors.add(CsvRowError(rowNumber, "引号结束后存在非法字符"))
                    return ParsedCsv(emptyList(), errors)
                }
                char == '"' -> {
                    if (field.isNotEmpty()) {
                        errors.add(CsvRowError(rowNumber, "引号只能从字段开头开始"))
                        return ParsedCsv(emptyList(), errors)
                    }
                    inQuotes = true
                    index++
                }
                char == ',' -> {
                    endField()
                    index++
                }
                char == '\r' || char == '\n' -> {
                    endRow()
                    if (char == '\r' && index + 1 < normalized.length && normalized[index + 1] == '\n') index++
                    index++
                }
                else -> {
                    field.append(char)
                    index++
                }
            }
        }

        if (inQuotes) {
            errors.add(CsvRowError(rowNumber, "存在未闭合的引号"))
            return ParsedCsv(emptyList(), errors)
        }
        if (field.isNotEmpty() || row.isNotEmpty() || afterQuote) endRow()
        return ParsedCsv(rows, errors)
    }

    fun export(rows: List<List<String>>): ByteArray {
        val csv = rows.joinToString("\r\n") { row ->
            row.joinToString(",") { field -> escape(field) }
        } + "\r\n"
        return utf8Bom + csv.toByteArray(Charsets.UTF_8)
    }

    fun escape(field: String): String {
        val needsQuote = field.indexOfAny(charArrayOf(',', '"', '\r', '\n')) >= 0
        return if (needsQuote) "\"" + field.replace("\"", "\"\"") + "\"" else field
    }

    fun assertSafeField(value: String, fieldName: String, rowNumber: Int): List<ValidationIssue> {
        if (!Validators.isFormulaPrefix(value)) return emptyList()
        return listOf(
            ValidationIssue(
                ValidationField.CSV,
                ValidationCode.FORMULA_INJECTION,
                fieldName + " 包含公式前缀",
            ),
        ).also { /* rowNumber is carried by CsvRowError at the call site. */ }
    }

    internal fun formatTimestamp(epochMillis: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault())
            .format(dateTimeFormatters.first())

    internal fun parseTimestamp(value: String): Long? {
        val text = value.trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { numeric ->
            return when {
                numeric in 0..9_999_999_999L -> numeric * 1000
                numeric in 10_000_000_000_000L..99_999_999_999_999L -> numeric
                else -> null
            }
        }
        for (formatter in dateTimeFormatters) {
            try {
                return LocalDateTime.parse(text, formatter).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            } catch (_: Exception) {
                // Try the next plausible desktop-tool format.
            }
        }
        for (formatter in dateFormatters) {
            try {
                return LocalDate.parse(text, formatter).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            } catch (_: Exception) {
                // Try the next plausible desktop-tool format.
            }
        }
        return null
    }

    internal fun parseBoolean(value: String): Boolean? = when (value.trim().lowercase(Locale.ROOT)) {
        "true", "1", "yes", "y", "是", "启用", "开启" -> true
        "false", "0", "no", "n", "否", "禁用", "关闭" -> false
        else -> null
    }
}

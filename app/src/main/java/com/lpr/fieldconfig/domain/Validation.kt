package com.lpr.fieldconfig.domain

/** Typed validation failures. Messages are safe to display and contain no device data. */
enum class ValidationField {
    IPV4,
    NETMASK,
    GATEWAY,
    DNS,
    PORT,
    PLATE,
    TIME_RANGE,
    BITRATE,
    OSD,
    RULE_NAME,
    PLATE_WIDTH,
    TRIGGER_GAP,
    CONFIG,
    CSV,
}

enum class ValidationCode {
    REQUIRED,
    MALFORMED,
    OUT_OF_RANGE,
    LEADING_ZERO,
    NOT_IN_SUBNET,
    FORBIDDEN_CHARACTER,
    FORMULA_INJECTION,
    START_AFTER_END,
    MIN_GREATER_THAN_MAX,
    UNSUPPORTED,
}

data class ValidationIssue(
    val field: ValidationField,
    val code: ValidationCode,
    val message: String,
)

/** A result is either valid or contains one or more field-specific issues. */
sealed interface ValidationResult {
    data object Valid : ValidationResult

    data class Invalid(val issues: List<ValidationIssue>) : ValidationResult {
        init {
            require(issues.isNotEmpty()) { "Invalid result requires at least one issue" }
        }
    }

    val isValid: Boolean
        get() = this == Valid

    companion object {
        fun invalid(
            field: ValidationField,
            code: ValidationCode,
            message: String,
        ): Invalid = Invalid(listOf(ValidationIssue(field, code, message)))
    }
}

object Validators {
    private val ipv4Regex = Regex("^(?:0|[1-9][0-9]{0,2})\\.(?:0|[1-9][0-9]{0,2})\\.(?:0|[1-9][0-9]{0,2})\\.(?:0|[1-9][0-9]{0,2})$")
    private val timeRegex = Regex("^([0-9]{2}):([0-9]{2}):([0-9]{2})$")
    private val formulaPrefixes = charArrayOf('=', '+', '-', '@')

    fun ipv4(value: String): ValidationResult {
        val text = value.trim()
        if (text.isEmpty()) return ValidationResult.invalid(ValidationField.IPV4, ValidationCode.REQUIRED, "请输入 IP 地址")
        if (!ipv4Regex.matches(text)) {
            val leadingZero = text.split('.').any { it.length > 1 && it.startsWith('0') }
            return ValidationResult.invalid(
                ValidationField.IPV4,
                if (leadingZero) ValidationCode.LEADING_ZERO else ValidationCode.MALFORMED,
                if (leadingZero) "IP 地址不能包含前导零" else "IP 地址格式不正确",
            )
        }
        val valid = text.split('.').all { it.toInt() in 0..255 }
        return if (valid) ValidationResult.Valid else ValidationResult.invalid(
            ValidationField.IPV4,
            ValidationCode.OUT_OF_RANGE,
            "IP 地址每段必须在 0–255 之间",
        )
    }

    fun netmask(value: String): ValidationResult {
        val ipResult = ipv4(value)
        if (!ipResult.isValid) {
            return ValidationResult.Invalid(
                (ipResult as? ValidationResult.Invalid)?.issues.orEmpty().map { it.copy(field = ValidationField.NETMASK) },
            )
        }
        val bits = value.trim().split('.').map { it.toInt() }
        val binary = bits.joinToString("") { it.toString(2).padStart(8, '0') }
        val firstZero = binary.indexOf('0')
        val contiguous = firstZero == -1 || binary.indexOf('1', firstZero) == -1
        return if (contiguous) ValidationResult.Valid else ValidationResult.invalid(
            ValidationField.NETMASK,
            ValidationCode.MALFORMED,
            "子网掩码必须是连续位掩码",
        )
    }

    fun port(value: String): ValidationResult = port(value.toIntOrNull())

    fun port(value: Int?): ValidationResult =
        if (value != null && value in 1..65535) {
            ValidationResult.Valid
        } else {
            ValidationResult.invalid(ValidationField.PORT, ValidationCode.OUT_OF_RANGE, "端口必须在 1–65535 之间")
        }

    fun dns(value: String): ValidationResult {
        val text = value.trim()
        return if (text.isEmpty()) ValidationResult.Valid else ipv4(text).let {
            if (it.isValid) it else ValidationResult.Invalid((it as ValidationResult.Invalid).issues.map { issue -> issue.copy(field = ValidationField.DNS) })
        }
    }

    fun gatewaySameSubnet(
        ip: String,
        netmask: String,
        gateway: String,
    ): ValidationResult {
        val ipResult = ipv4(ip)
        val maskResult = netmask(netmask)
        val gatewayResult = ipv4(gateway)
        val issues = buildList {
            addAll(ipResult.issuesOrEmpty())
            addAll(maskResult.issuesOrEmpty())
            addAll(gatewayResult.issuesOrEmpty().map { it.copy(field = ValidationField.GATEWAY) })
        }
        if (issues.isNotEmpty()) return ValidationResult.Invalid(issues)

        val ipInt = ipv4ToInt(ip.trim())
        val maskInt = ipv4ToInt(netmask.trim())
        val gatewayInt = ipv4ToInt(gateway.trim())
        return if ((ipInt and maskInt) == (gatewayInt and maskInt)) {
            ValidationResult.Valid
        } else {
            ValidationResult.invalid(ValidationField.GATEWAY, ValidationCode.NOT_IN_SUBNET, "设备 IP 与网关不在同一网段")
        }
    }

    /** Canonical local/camera key. Uppercasing is locale-invariant in Kotlin. */
    fun normalizePlate(value: String): String = value.trim().uppercase()

    fun plate(value: String): ValidationResult {
        val text = normalizePlate(value)
        if (text.isEmpty()) return ValidationResult.invalid(ValidationField.PLATE, ValidationCode.REQUIRED, "请输入车牌号")
        if (text.length !in 7..8) {
            return ValidationResult.invalid(ValidationField.PLATE, ValidationCode.OUT_OF_RANGE, "车牌号必须为 7–8 个字符")
        }
        if (text.any { it == ',' || it.isWhitespace() || it.isISOControl() }) {
            return ValidationResult.invalid(ValidationField.PLATE, ValidationCode.FORBIDDEN_CHARACTER, "车牌号不能包含逗号、空白或控制字符")
        }
        if (isFormulaPrefix(text.first().toString())) {
            return ValidationResult.invalid(ValidationField.PLATE, ValidationCode.FORMULA_INJECTION, "车牌号不能以公式前缀开头")
        }
        return ValidationResult.Valid
    }

    fun timeRange(start: String, end: String): ValidationResult {
        val startSeconds = parseTime(start)
        val endSeconds = parseTime(end)
        val issues = buildList {
            if (startSeconds == null) add(ValidationIssue(ValidationField.TIME_RANGE, ValidationCode.MALFORMED, "开始时间格式应为 HH:mm:ss"))
            if (endSeconds == null) add(ValidationIssue(ValidationField.TIME_RANGE, ValidationCode.MALFORMED, "结束时间格式应为 HH:mm:ss"))
        }
        if (issues.isNotEmpty()) return ValidationResult.Invalid(issues)
        return if (startSeconds!! <= endSeconds!!) {
            ValidationResult.Valid
        } else {
            ValidationResult.invalid(ValidationField.TIME_RANGE, ValidationCode.START_AFTER_END, "开始时间不能晚于结束时间")
        }
    }

    fun bitrate(value: Int?, mode: BitrateMode): ValidationResult {
        val range = when (mode) {
            BitrateMode.CBR -> 512..4999
            BitrateMode.VBR -> 100..4095
        }
        return if (value != null && value in range) {
            ValidationResult.Valid
        } else {
            ValidationResult.invalid(
                ValidationField.BITRATE,
                ValidationCode.OUT_OF_RANGE,
                "码流值必须在 " + range.first + "–" + range.last + " 之间",
            )
        }
    }

    fun osdCoordinate(value: Int?): ValidationResult =
        if (value != null && value in 0..100) {
            ValidationResult.Valid
        } else {
            ValidationResult.invalid(ValidationField.OSD, ValidationCode.OUT_OF_RANGE, "OSD 坐标必须在 0–100 之间")
        }

    fun rule(
        name: String,
        minPlateWidth: Int?,
        maxPlateWidth: Int?,
        triggerGapSeconds: Int?,
    ): ValidationResult {
        val issues = buildList {
            if (name.isBlank()) add(ValidationIssue(ValidationField.RULE_NAME, ValidationCode.REQUIRED, "请输入规则名称"))
            if (minPlateWidth == null || minPlateWidth <= 0) {
                add(ValidationIssue(ValidationField.PLATE_WIDTH, ValidationCode.OUT_OF_RANGE, "最小车牌宽度必须大于 0"))
            }
            if (maxPlateWidth == null || maxPlateWidth <= 0) {
                add(ValidationIssue(ValidationField.PLATE_WIDTH, ValidationCode.OUT_OF_RANGE, "最大车牌宽度必须大于 0"))
            }
            if (minPlateWidth != null && maxPlateWidth != null && minPlateWidth > maxPlateWidth) {
                add(ValidationIssue(ValidationField.PLATE_WIDTH, ValidationCode.MIN_GREATER_THAN_MAX, "最大车牌宽度不能小于最小车牌宽度"))
            }
            if (triggerGapSeconds == null || triggerGapSeconds !in 0..255) {
                add(ValidationIssue(ValidationField.TRIGGER_GAP, ValidationCode.OUT_OF_RANGE, "触发间隔必须在 0–255 秒之间"))
            }
        }
        return if (issues.isEmpty()) ValidationResult.Valid else ValidationResult.Invalid(issues)
    }

    fun isFormulaPrefix(value: String): Boolean {
        if (value.isEmpty()) return false
        val first = value.first()
        return formulaPrefixes.contains(first) || first == '\t' || first == '\r' || first == '\n'
    }

    private fun ValidationResult.issuesOrEmpty(): List<ValidationIssue> = when (this) {
        ValidationResult.Valid -> emptyList()
        is ValidationResult.Invalid -> issues
    }

    private fun parseTime(value: String): Int? {
        val match = timeRegex.matchEntire(value.trim()) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        val second = match.groupValues[3].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        return hour * 3600 + minute * 60 + second
    }

    private fun ipv4ToInt(value: String): Int {
        var result = 0
        for (part in value.split('.')) result = (result shl 8) or part.toInt()
        return result
    }
}

/** Aggregates a list of validation results without dropping individual field errors. */
fun List<ValidationResult>.combined(): ValidationResult {
    val issues = flatMap { result ->
        when (result) {
            ValidationResult.Valid -> emptyList()
            is ValidationResult.Invalid -> result.issues
        }
    }
    return if (issues.isEmpty()) ValidationResult.Valid else ValidationResult.Invalid(issues)
}

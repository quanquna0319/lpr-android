package com.lpr.fieldconfig.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * 中国车牌的结构化校验与录入辅助。
 *
 * 真实号牌规则（GB 7258 / GA 36）里白名单真正会用到的两类：
 * - 普通号牌：省份简称 + 发牌机关字母 + 5 位序号（数字或字母，不含 I、O）= 7 位
 * - 新能源号牌：省份简称 + 发牌机关字母 + 6 位序号；小型车序号首位为 D/F，大型车序号末位为 D/F = 8 位
 *
 * 白名单只需要"能唯一标识一辆车"，所以这里做结构校验并给出可执行的修正提示，
 * 不做发牌机关编码表核对（那会随省份调整，误伤现场录入）。
 */
object PlateRules {
    const val PROVINCES: String = "京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼"

    /** 号牌字母不含 I、O（与数字 1、0 混淆）。 */
    val LETTERS: List<String> = "ABCDEFGHIJKLMNOPQRSTUVWXYZ".filter { it != 'I' && it != 'O' }.map { it.toString() }
    val DIGITS: List<String> = "0123456789".map { it.toString() }
    val PROVINCE_LIST: List<String> = PROVINCES.map { it.toString() }

    fun normalize(raw: String): String = raw.trim().uppercase(Locale.ROOT).replace(" ", "").replace("　", "")

    /** 输入过滤：只保留可能出现在中国车牌上的字符，最多 8 位。 */
    fun sanitize(raw: String): String {
        val normalized = normalize(raw)
        val builder = StringBuilder()
        normalized.forEach { ch ->
            val keep = ch in PROVINCES.toCharArray() || (ch in 'A'..'Z') || (ch in '0'..'9')
            if (keep && builder.length < 8) builder.append(ch)
        }
        return builder.toString()
    }

    fun validate(raw: String): PlateCheck {
        val plate = normalize(raw)
        if (plate.isEmpty()) return PlateCheck(false, "请输入车牌号", "示例：粤B12345 / 粤BD12345（新能源）")
        if (plate.any { it == ',' || it.isWhitespace() || it.isISOControl() }) {
            return PlateCheck(false, "车牌号不能包含逗号、空白或控制字符")
        }
        if (plate.length < 7) return PlateCheck(false, "车牌号还差 " + (7 - plate.length) + " 位", "普通号牌 7 位，新能源 8 位")
        if (plate.length > 8) return PlateCheck(false, "车牌号最多 8 位（新能源）")
        if (plate[0] !in PROVINCES.toCharArray()) {
            return PlateCheck(false, "第 1 位应为省份简称", "如 粤、京、沪、浙")
        }
        if (plate[1] !in 'A'..'Z') return PlateCheck(false, "第 2 位应为发牌机关字母", "如 粤B 的 B")
        if (plate.any { it == 'I' || it == 'O' }) {
            return PlateCheck(false, "号牌不使用字母 I 和 O", "请改用数字 1 或 0")
        }
        if (plate.drop(2).any { !(it in '0'..'9' || it in 'A'..'Z') }) {
            return PlateCheck(false, "序号只能使用数字和字母")
        }
        if (plate.length == 8) {
            val smallNewEnergy = plate[2] == 'D' || plate[2] == 'F'
            val largeNewEnergy = plate[7] == 'D' || plate[7] == 'F'
            if (!smallNewEnergy && !largeNewEnergy) {
                return PlateCheck(false, "8 位号牌应为新能源专用", "序号第 1 位或末位应为 D/F")
            }
        }
        return PlateCheck(true, null, plateTypeHint(plate))
    }

    fun plateTypeHint(plate: String): String? = when {
        plate.length == 8 -> "新能源号牌（8 位）"
        plate.length == 7 -> "普通号牌（7 位）"
        else -> null
    }
}

data class PlateCheck(
    val ok: Boolean,
    val message: String? = null,
    val hint: String? = null,
)

/** 车牌输入框：允许系统键盘输入（会被 [PlateRules.sanitize] 过滤），也允许用下方自定义键盘录入。 */
@Composable
fun PlateInputField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "车牌号",
    error: String? = null,
    hint: String? = null,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(PlateRules.sanitize(it)) },
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        isError = error != null,
        textStyle = MaterialTheme.typography.titleLarge.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified,
        ),
        supportingText = {
            val text = error ?: hint
            if (text != null) Text(text)
        },
        // Hyper 凹陷风（1.1.6）：与 FormTextField 统一 16dp 圆角 + 低层容器底色。
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * 现场录入键盘。
 *
 * 号牌第一位必是省份简称，所以空车牌子串时直接给省份面板，已有省份后切换到数字 + 字母，
 * 免去在多行键盘之间来回切换；每个按键最小 48dp，戴手套也点得中。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlateKeyboard(
    value: String,
    onKey: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val showProvinces = value.isEmpty()
    Column(modifier.fillMaxWidth()) {
        Text(
            text = if (showProvinces) "选择省份简称" else "输入字母 / 数字",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            maxItemsInEachRow = if (showProvinces) 8 else 8,
        ) {
            val keys = if (showProvinces) PlateRules.PROVINCE_LIST else PlateRules.DIGITS + PlateRules.LETTERS
            keys.forEach { key ->
                OutlinedButton(
                    onClick = { onKey(key) },
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                    modifier = Modifier.widthIn(min = 44.dp).heightIn(min = 48.dp),
                ) {
                    Text(key, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onBackspace,
                enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Icon(Icons.Outlined.Backspace, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text("退格")
            }
            TextButton(
                onClick = onClear,
                enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Text("清空车牌")
            }
        }
    }
}

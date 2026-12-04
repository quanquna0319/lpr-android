package com.lpr.fieldconfig.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.data.ConfigDraft
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.net.VzHttpClient
import com.lpr.fieldconfig.data.repository.ConfigRepository
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.domain.ConfigKind
import com.lpr.fieldconfig.domain.ManualPlateResult
import com.lpr.fieldconfig.domain.ManualResultParams
import com.lpr.fieldconfig.domain.RuleDirection
import com.lpr.fieldconfig.domain.ValidationCode
import com.lpr.fieldconfig.domain.ValidationField
import com.lpr.fieldconfig.domain.ValidationResult
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.domain.combined
import com.lpr.fieldconfig.ui.components.DeviceStatusChip
import com.lpr.fieldconfig.ui.components.HyperCard
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.FormTextField
import com.lpr.fieldconfig.ui.components.InfoBanner
import com.lpr.fieldconfig.ui.components.InlineError
import com.lpr.fieldconfig.ui.components.LoadingState
import com.lpr.fieldconfig.ui.components.SectionHeader
import com.lpr.fieldconfig.ui.components.StatusChip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val manualDraftJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

private data class ManualRowState(
    val plate: String = "",
    val plateColor: String = "",
    val plateType: String = "",
    val direction: RuleDirection? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualScreen(
    deviceId: Long,
    deviceRepository: DeviceRepository,
    configRepository: ConfigRepository,
    httpClient: VzHttpClient,
    onBack: () -> Unit,
    onOpenWeb: () -> Unit,
) {
    var device by remember(deviceId) { mutableStateOf<Device?>(null) }
    var draft by remember(deviceId) { mutableStateOf<ConfigDraft?>(null) }
    var deviceLoaded by remember(deviceId) { mutableStateOf(false) }
    var draftLoaded by remember(deviceId) { mutableStateOf(false) }
    var formReady by remember(deviceId) { mutableStateOf(false) }

    var enabled by remember(deviceId) { mutableStateOf(false) }
    var mode by remember(deviceId) { mutableStateOf("0") }
    var rows by remember(deviceId) { mutableStateOf(listOf(ManualRowState())) }
    var rawJson by remember(deviceId) { mutableStateOf<String?>(null) }
    var validation by remember(deviceId) { mutableStateOf<ValidationResult?>(null) }
    var rowErrors by remember(deviceId) { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var error by remember(deviceId) { mutableStateOf<String?>(null) }
    var notice by remember(deviceId) { mutableStateOf<String?>(null) }
    var busy by remember(deviceId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(deviceId) {
        deviceRepository.observe(deviceId).collectLatest {
            device = it
            deviceLoaded = true
        }
    }
    LaunchedEffect(deviceId) {
        configRepository.latest(deviceId, ConfigKind.MANUAL_RESULT).collectLatest {
            draft = it
            draftLoaded = true
        }
    }
    LaunchedEffect(device, draftLoaded) {
        if (!formReady && device != null && draftLoaded) {
            val payload = draft?.payloadJson
            if (payload.isNullOrBlank()) {
                mode = "0"
            } else {
                try {
                    applyManualParams(
                        manualDraftJson.decodeFromString(ManualResultParams.serializer(), payload),
                        onEnabled = { enabled = it },
                        onMode = { mode = it },
                        onRows = { rows = it },
                        onRawJson = { rawJson = it },
                    )
                } catch (e: Exception) {
                    error = "本机人工结果草稿无法解析，未载入表单：" + (e.message ?: "JSON 格式错误")
                }
            }
            formReady = true
        }
    }

    val currentDevice = device
    val issues = (validation as? ValidationResult.Invalid)?.issues.orEmpty()

    fun issueText(field: ValidationField): String? = issues
        .filter { it.field == field }
        .joinToString("；") { it.message }
        .ifBlank { null }

    fun updateRow(index: Int, transform: (ManualRowState) -> ManualRowState) {
        rows = rows.mapIndexed { rowIndex, row -> if (rowIndex == index) transform(row) else row }
        rowErrors = rowErrors - index
        validation = null
    }

    fun buildParams(): ManualResultParams? {
        val modeValue = mode.trim().toIntOrNull()
        val modeResult = when {
            mode.isBlank() -> ValidationResult.invalid(
                ValidationField.CONFIG,
                ValidationCode.REQUIRED,
                "请输入人工结果模式值",
            )
            modeValue == null -> ValidationResult.invalid(
                ValidationField.CONFIG,
                ValidationCode.MALFORMED,
                "人工结果模式值必须是整数",
            )
            modeValue !in 0..255 -> ValidationResult.invalid(
                ValidationField.CONFIG,
                ValidationCode.OUT_OF_RANGE,
                "人工结果模式值必须在 0–255 之间",
            )
            else -> ValidationResult.Valid
        }
        val nextRowErrors = rows.mapIndexedNotNull { index, row ->
            val result = Validators.plate(row.plate)
            if (result is ValidationResult.Invalid) {
                index to result.issues.joinToString("；") { it.message }
            } else {
                null
            }
        }.toMap()
        rowErrors = nextRowErrors
        val result = (listOf(modeResult) + rows.map { Validators.plate(it.plate) }).combined()
        validation = result
        if (result is ValidationResult.Invalid) {
            error = buildList {
                addAll(result.issues.map { it.message })
                if (enabled && rows.isEmpty()) add("启用人工结果时至少添加一条车牌记录")
            }.joinToString("；")
            return null
        }
        if (enabled && rows.isEmpty()) {
            error = "启用人工结果时至少添加一条车牌记录"
            return null
        }
        return ManualResultParams(
            enabled = enabled,
            mode = modeValue,
            results = rows.map { row ->
                ManualPlateResult(
                    plate = row.plate.trim(),
                    plateColor = row.plateColor.trim().ifBlank { null },
                    plateType = row.plateType.trim().ifBlank { null },
                    direction = row.direction,
                )
            },
            rawJson = rawJson,
        )
    }

    fun saveDraft(params: ManualResultParams) {
        scope.launch {
            busy = true
            try {
                val payload = manualDraftJson.encodeToString(ManualResultParams.serializer(), params)
                configRepository.save(deviceId, ConfigKind.MANUAL_RESULT, payload)
                error = null
                notice = "人工结果草稿已保存到本机；本页不会写入设备。"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "保存本机草稿失败：" + (e.message ?: "未知错误")
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text("人工结果") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        when {
            !deviceLoaded -> Column(Modifier.padding(padding)) { LoadingState("正在读取设备") }
            currentDevice == null -> EmptyState(
                title = "设备不存在",
                body = "请返回设备列表重新选择。",
                modifier = Modifier.fillMaxSize().padding(padding),
                fill = true,
            )
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(currentDevice.name, style = MaterialTheme.typography.titleLarge)
                            Text(
                                currentDevice.host + ":" + currentDevice.httpPort,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            DeviceStatusChip(currentDevice.status)
                            StatusChip(
                                text = "本机草稿 · 不会写入设备",
                                container = MaterialTheme.colorScheme.tertiaryContainer,
                                content = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                    item {
                        InfoBanner("本页仅维护本机人工结果草稿。车牌、颜色、类型与设备协议的映射尚未确认，不会写入设备；实际纠正请使用设备网页。")
                    }
                    if (busy) {
                        item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
                    }
                    error?.let {
                        item { InlineError(it) }
                    }
                    notice?.let {
                        item { InfoBanner(it) }
                    }
                    item {
                        SectionHeader("基本参数")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("启用人工结果", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "关闭时仍可维护本机草稿。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(checked = enabled, onCheckedChange = { enabled = it; validation = null })
                            }
                            FormTextField(
                                value = mode,
                                onValueChange = { mode = it; validation = null },
                                label = "模式值（0–255）",
                                supportingText = issueText(ValidationField.CONFIG),
                                isError = issueText(ValidationField.CONFIG) != null,
                                enabled = !busy,
                            )
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("车牌结果（最多 8 条）", style = MaterialTheme.typography.titleMedium)
                            TextButton(
                                onClick = { if (rows.size < 8) rows = rows + ManualRowState() },
                                enabled = rows.size < 8 && !busy,
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = null)
                                Text("添加")
                            }
                        }
                    }
                    if (rows.isEmpty()) {
                        item {
                            Text(
                                "暂无车牌记录。启用人工结果前请至少添加一条。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                rows.forEachIndexed { index, row ->
                                    ManualRowCard(
                                        index = index,
                                        row = row,
                                        errorText = rowErrors[index],
                                        canRemove = !busy,
                                        onUpdate = { transform -> updateRow(index, transform) },
                                        onRemove = {
                                            rows = rows.filterIndexed { rowIndex, _ -> rowIndex != index }
                                            rowErrors = rowErrors.mapKeys { (key, _) -> if (key > index) key - 1 else key }
                                                .filterKeys { it in rows.indices }
                                            validation = null
                                        },
                                    )
                                }
                            }
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { buildParams()?.let { saveDraft(it) } },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("保存草稿") }
                            OutlinedButton(
                                onClick = onOpenWeb,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.Language, contentDescription = null)
                                Text("打开设备网页")
                            }
                        }
                    }
                }
            }
        }
    }

}

@Composable
private fun ManualRowCard(
    index: Int,
    row: ManualRowState,
    errorText: String?,
    canRemove: Boolean,
    onUpdate: ((ManualRowState) -> ManualRowState) -> Unit,
    onRemove: () -> Unit,
) {
    HyperCard(modifier = Modifier.fillMaxWidth(), fill = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("第 ${index + 1} 条", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onRemove, enabled = canRemove) {
                    Icon(Icons.Outlined.Delete, contentDescription = "删除第 ${index + 1} 条")
                }
            }
            if (errorText != null) {
                InlineError(errorText)
            }
            FormTextField(
                value = row.plate,
                onValueChange = { value -> onUpdate { it.copy(plate = value) } },
                label = "车牌号",
                enabled = canRemove,
            )
            FormTextField(
                value = row.plateColor,
                onValueChange = { value -> onUpdate { it.copy(plateColor = value) } },
                label = "车牌颜色（可选）",
                enabled = canRemove,
            )
            FormTextField(
                value = row.plateType,
                onValueChange = { value -> onUpdate { it.copy(plateType = value) } },
                label = "车牌类型（可选）",
                enabled = canRemove,
            )
        }
    }
}

private fun applyManualParams(
    params: ManualResultParams,
    onEnabled: (Boolean) -> Unit,
    onMode: (String) -> Unit,
    onRows: (List<ManualRowState>) -> Unit,
    onRawJson: (String?) -> Unit,
) {
    onEnabled(params.enabled ?: false)
    onMode((params.mode ?: 0).toString())
    onRows(
        params.results.take(8).map { result ->
            ManualRowState(
                plate = result.plate,
                plateColor = result.plateColor.orEmpty(),
                plateType = result.plateType.orEmpty(),
                direction = result.direction,
            )
        },
    )
    onRawJson(params.rawJson)
}

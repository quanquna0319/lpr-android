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
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.data.ConfigDraft
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.net.VzCredentials
import com.lpr.fieldconfig.data.net.VzHttpClient
import com.lpr.fieldconfig.data.net.VzResult
import com.lpr.fieldconfig.data.repository.ConfigRepository
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.domain.CapabilityState
import com.lpr.fieldconfig.domain.ConfigKind
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.OsdParams
import com.lpr.fieldconfig.domain.ValidationCode
import com.lpr.fieldconfig.domain.ValidationField
import com.lpr.fieldconfig.domain.ValidationIssue
import com.lpr.fieldconfig.domain.ValidationResult
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.ui.components.DeviceStatusChip
import com.lpr.fieldconfig.ui.components.DropdownField
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.FormTextField
import com.lpr.fieldconfig.ui.components.InfoBanner
import com.lpr.fieldconfig.ui.components.InlineError
import com.lpr.fieldconfig.ui.components.LoadingState
import com.lpr.fieldconfig.ui.components.SectionHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val osdDraftJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

private val osdDateFormats = listOf("YYYY/MM/DD", "DD/MM/YYYY", "MM/DD/YYYY")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OsdScreen(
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

    var timestampEnabled by remember(deviceId) { mutableStateOf<Boolean?>(null) }
    var logoEnabled by remember(deviceId) { mutableStateOf<Boolean?>(null) }
    var textEnabled by remember(deviceId) { mutableStateOf<Boolean?>(null) }
    var logoX by remember(deviceId) { mutableStateOf("") }
    var logoY by remember(deviceId) { mutableStateOf("") }
    var textX by remember(deviceId) { mutableStateOf("") }
    var textY by remember(deviceId) { mutableStateOf("") }
    var overlayText by remember(deviceId) { mutableStateOf<String?>(null) }
    var dateFormat by remember(deviceId) { mutableStateOf<String?>(null) }
    var realtimeShow by remember(deviceId) { mutableStateOf<Boolean?>(null) }
    var distance by remember(deviceId) { mutableStateOf("") }
    var platePos by remember(deviceId) { mutableStateOf("") }
    var realtimeResult by remember(deviceId) { mutableStateOf<Boolean?>(null) }
    var virtualLoopArea by remember(deviceId) { mutableStateOf<Boolean?>(null) }
    var textTimeout by remember(deviceId) { mutableStateOf("") }
    var rawJson by remember(deviceId) { mutableStateOf<String?>(null) }

    var validation by remember(deviceId) { mutableStateOf<ValidationResult?>(null) }
    var error by remember(deviceId) { mutableStateOf<String?>(null) }
    var notice by remember(deviceId) { mutableStateOf<String?>(null) }
    var busy by remember(deviceId) { mutableStateOf(false) }
    var showWriteDialog by remember(deviceId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(deviceId) {
        deviceRepository.observe(deviceId).collectLatest {
            device = it
            deviceLoaded = true
        }
    }
    LaunchedEffect(deviceId) {
        configRepository.latest(deviceId, ConfigKind.OSD).collectLatest {
            draft = it
            draftLoaded = true
        }
    }
    LaunchedEffect(device, draftLoaded) {
        if (!formReady && device != null && draftLoaded) {
            val payload = draft?.payloadJson
            if (!payload.isNullOrBlank()) {
                try {
                    applyOsdParams(
                        osdDraftJson.decodeFromString(OsdParams.serializer(), payload),
                        onTimestampEnabled = { timestampEnabled = it },
                        onLogoEnabled = { logoEnabled = it },
                        onTextEnabled = { textEnabled = it },
                        onLogoX = { logoX = it },
                        onLogoY = { logoY = it },
                        onTextX = { textX = it },
                        onTextY = { textY = it },
                        onOverlayText = { overlayText = it },
                        onDateFormat = { dateFormat = it },
                        onRealtimeShow = { realtimeShow = it },
                        onDistance = { distance = it },
                        onPlatePos = { platePos = it },
                        onRealtimeResult = { realtimeResult = it },
                        onVirtualLoopArea = { virtualLoopArea = it },
                        onTextTimeout = { textTimeout = it },
                        onRawJson = { rawJson = it },
                    )
                } catch (e: Exception) {
                    error = "本机 OSD 草稿无法解析，未载入表单：" + (e.message ?: "JSON 格式错误")
                }
            }
            formReady = true
        }
    }

    val currentDevice = device
    val readCapability = currentDevice?.capabilities?.get(DeviceCapability.OSD_READ)
        ?: CapabilityState.UNKNOWN
    val writeCapability = currentDevice?.capabilities?.get(DeviceCapability.OSD_WRITE)
        ?: CapabilityState.UNKNOWN
    val issues = (validation as? ValidationResult.Invalid)?.issues.orEmpty()

    fun issueText(field: ValidationField): String? = issues
        .filter { it.field == field }
        .joinToString("；") { it.message }
        .ifBlank { null }

    fun buildParams(): OsdParams? {
        val result = validateOsd(
            logoX = logoX,
            logoY = logoY,
            textX = textX,
            textY = textY,
            distance = distance,
            platePos = platePos,
            textTimeout = textTimeout,
            dateFormat = dateFormat,
        )
        validation = result
        if (result is ValidationResult.Invalid) {
            error = result.issues.joinToString("；") { it.message }
            return null
        }
        return OsdParams(
            timestampEnabled = timestampEnabled,
            logoEnabled = logoEnabled,
            textEnabled = textEnabled,
            logoX = logoX.toNullableInt(),
            logoY = logoY.toNullableInt(),
            textX = textX.toNullableInt(),
            textY = textY.toNullableInt(),
            overlayText = overlayText,
            dateFormat = dateFormat,
            rawJson = rawJson,
            realtimeShow = realtimeShow,
            distance = distance.toNullableInt(),
            platePos = platePos.toNullableInt(),
            realtimeResult = realtimeResult,
            virtualLoopArea = virtualLoopArea,
            textTimeout = textTimeout.toNullableInt(),
        )
    }

    fun saveDraft(params: OsdParams) {
        scope.launch {
            busy = true
            try {
                val payload = osdDraftJson.encodeToString(OsdParams.serializer(), params)
                configRepository.save(deviceId, ConfigKind.OSD, payload)
                error = null
                notice = "OSD 草稿已保存到本机；尚未写入设备。"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "保存本机草稿失败：" + (e.message ?: "未知错误")
            } finally {
                busy = false
            }
        }
    }

    fun readFromDevice() {
        val target = currentDevice ?: return
        if (readCapability == CapabilityState.UNSUPPORTED) {
            error = "设备未确认 OSD 读取能力，无法读取。可保存本机草稿或使用设备网页。"
            return
        }
        scope.launch {
            busy = true
            error = null
            notice = null
            try {
                val password = deviceRepository.password(target).orEmpty()
                val credentials = VzCredentials(target.username.orEmpty(), password)
                when (val result = httpClient.readOsd(target, 0, credentials)) {
                    is VzResult.Confirmed -> {
                        applyOsdParams(
                            result.value,
                            onTimestampEnabled = { timestampEnabled = it },
                            onLogoEnabled = { logoEnabled = it },
                            onTextEnabled = { textEnabled = it },
                            onLogoX = { logoX = it },
                            onLogoY = { logoY = it },
                            onTextX = { textX = it },
                            onTextY = { textY = it },
                            onOverlayText = { overlayText = it },
                            onDateFormat = { dateFormat = it },
                            onRealtimeShow = { realtimeShow = it },
                            onDistance = { distance = it },
                            onPlatePos = { platePos = it },
                            onRealtimeResult = { realtimeResult = it },
                            onVirtualLoopArea = { virtualLoopArea = it },
                            onTextTimeout = { textTimeout = it },
                            onRawJson = { rawJson = it },
                        )
                        deviceRepository.markCapability(target.id, DeviceCapability.OSD_READ, CapabilityState.SUPPORTED)
                        validation = null
                        notice = "已从设备读取并确认 OSD 参数。"
                    }
                    is VzResult.SentUnverified -> {
                        error = "设备已响应，但未返回可确认的 OSD 参数；表单未被更新。"
                    }
                    is VzResult.Failed -> {
                        error = "读取失败：" + result.message
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "读取失败：" + (e.message ?: "未知错误")
            } finally {
                busy = false
            }
        }
    }

    fun writeToDevice(params: OsdParams) {
        val target = currentDevice ?: return
        scope.launch {
            busy = true
            error = null
            notice = null
            var draftSaved = false
            try {
                val payload = osdDraftJson.encodeToString(OsdParams.serializer(), params)
                configRepository.save(deviceId, ConfigKind.OSD, payload)
                draftSaved = true
                notice = "本机草稿已保存，正在向设备写入 OSD 参数……"
                val password = deviceRepository.password(target).orEmpty()
                val credentials = VzCredentials(target.username.orEmpty(), password)
                when (val result = httpClient.writeOsd(target, params, 0, credentials)) {
                    is VzResult.Confirmed -> {
                        applyOsdParams(
                            result.value,
                            onTimestampEnabled = { timestampEnabled = it },
                            onLogoEnabled = { logoEnabled = it },
                            onTextEnabled = { textEnabled = it },
                            onLogoX = { logoX = it },
                            onLogoY = { logoY = it },
                            onTextX = { textX = it },
                            onTextY = { textY = it },
                            onOverlayText = { overlayText = it },
                            onDateFormat = { dateFormat = it },
                            onRealtimeShow = { realtimeShow = it },
                            onDistance = { distance = it },
                            onPlatePos = { platePos = it },
                            onRealtimeResult = { realtimeResult = it },
                            onVirtualLoopArea = { virtualLoopArea = it },
                            onTextTimeout = { textTimeout = it },
                            onRawJson = { rawJson = it },
                        )
                        deviceRepository.markCapability(target.id, DeviceCapability.OSD_WRITE, CapabilityState.SUPPORTED)
                        notice = "设备已确认 OSD 参数更新。"
                    }
                    is VzResult.SentUnverified -> {
                        error = "请求已发送，但设备未确认写入结果；未视为成功。请重新读取核对。"
                    }
                    is VzResult.Failed -> {
                        error = "写入失败：" + result.message + "。本机草稿已保留。"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "写入失败：" + (e.message ?: "未知错误") +
                    if (draftSaved) "。本机草稿已保留。" else "。本机草稿也未保存。"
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
                title = { Text("OSD 参数") },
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
                        }
                    }
                    item {
                        InfoBanner("OSD 参数会直接改变设备画面叠加内容。未确认写入能力时只能保存本机草稿，实际配置请使用设备网页。")
                    }
                    item {
                        OsdCapabilityNote(readCapability, writeCapability)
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
                        SectionHeader("日期与时间")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OsdSwitchRow(
                                title = "显示日期时间",
                                description = "控制设备画面中的日期时间叠加。",
                                value = timestampEnabled,
                                enabled = !busy,
                                onCheckedChange = { timestampEnabled = it; validation = null },
                            )
                            val extraDateFormat = dateFormat?.takeIf {
                                it.isNotBlank() && it !in osdDateFormats
                            }
                            val dateFormatOptions = listOf("") + listOfNotNull(extraDateFormat) + osdDateFormats
                            DropdownField(
                                value = dateFormat.orEmpty(),
                                options = dateFormatOptions,
                                optionLabel = { if (it.isBlank()) "保持原值" else it },
                                onValueChange = { dateFormat = it.ifBlank { null }; validation = null },
                                label = "日期格式",
                            )
                        }
                    }
                    item {
                        SectionHeader("文字与标志")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OsdSwitchRow(
                                title = "显示文字",
                                description = "控制自定义文字叠加。",
                                value = textEnabled,
                                enabled = !busy,
                                onCheckedChange = { textEnabled = it; validation = null },
                            )
                            FormTextField(
                                value = overlayText.orEmpty(),
                                onValueChange = { overlayText = it; validation = null },
                                label = "叠加文字",
                                singleLine = false,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = textTimeout,
                                onValueChange = { textTimeout = it; validation = null },
                                label = "文字显示时长（可留空）",
                                supportingText = issueText(ValidationField.CONFIG),
                                isError = issueText(ValidationField.CONFIG) != null,
                                enabled = !busy,
                            )
                            OsdSwitchRow(
                                title = "显示标志",
                                description = "控制设备标志叠加。",
                                value = logoEnabled,
                                enabled = !busy,
                                onCheckedChange = { logoEnabled = it; validation = null },
                            )
                        }
                    }
                    item {
                        SectionHeader("叠加位置")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FormTextField(
                                value = logoX,
                                onValueChange = { logoX = it; validation = null },
                                label = "标志 X（0–100，可留空）",
                                supportingText = issueText(ValidationField.OSD),
                                isError = issueText(ValidationField.OSD) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = logoY,
                                onValueChange = { logoY = it; validation = null },
                                label = "标志 Y（0–100，可留空）",
                                supportingText = issueText(ValidationField.OSD),
                                isError = issueText(ValidationField.OSD) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = textX,
                                onValueChange = { textX = it; validation = null },
                                label = "文字 X（0–100，可留空）",
                                supportingText = issueText(ValidationField.OSD),
                                isError = issueText(ValidationField.OSD) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = textY,
                                onValueChange = { textY = it; validation = null },
                                label = "文字 Y（0–100，可留空）",
                                supportingText = issueText(ValidationField.OSD),
                                isError = issueText(ValidationField.OSD) != null,
                                enabled = !busy,
                            )
                        }
                    }
                    item {
                        SectionHeader("识别叠加")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OsdSwitchRow(
                                title = "显示实时结果",
                                description = "控制实时识别结果叠加。",
                                value = realtimeShow,
                                enabled = !busy,
                                onCheckedChange = { realtimeShow = it; validation = null },
                            )
                            FormTextField(
                                value = distance,
                                onValueChange = { distance = it; validation = null },
                                label = "距离（可留空）",
                                supportingText = issueText(ValidationField.CONFIG),
                                isError = issueText(ValidationField.CONFIG) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = platePos,
                                onValueChange = { platePos = it; validation = null },
                                label = "车牌位置（可留空）",
                                supportingText = issueText(ValidationField.CONFIG),
                                isError = issueText(ValidationField.CONFIG) != null,
                                enabled = !busy,
                            )
                            OsdSwitchRow(
                                title = "显示识别结果",
                                description = "控制识别结果内容的显示。",
                                value = realtimeResult,
                                enabled = !busy,
                                onCheckedChange = { realtimeResult = it; validation = null },
                            )
                            OsdSwitchRow(
                                title = "显示虚拟线圈区域",
                                description = "控制虚拟线圈区域叠加。",
                                value = virtualLoopArea,
                                enabled = !busy,
                                onCheckedChange = { virtualLoopArea = it; validation = null },
                            )
                        }
                    }
                    item {
                        InfoBanner("未建模字段通过原始 JSON 保留在本机草稿中。开关显示为关闭且标注“未读取”时，保存草稿不会替设备决定该值。")
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { readFromDevice() },
                                enabled = !busy && readCapability != CapabilityState.UNSUPPORTED,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("读取设备") }
                            Button(
                                onClick = { buildParams()?.let { saveDraft(it) } },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("保存草稿") }
                            OutlinedButton(
                                onClick = {
                                    val params = buildParams()
                                    if (params != null) {
                                        if (writeCapability == CapabilityState.SUPPORTED) {
                                            showWriteDialog = true
                                        } else {
                                            error = if (writeCapability == CapabilityState.UNKNOWN) {
                                                "OSD 写入能力尚未确认，不能直接写入。请先保存草稿或使用设备网页。"
                                            } else {
                                                "设备不支持或未验证 OSD 写入，不能直接写入。请保存草稿或使用设备网页。"
                                            }
                                        }
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("保存到设备") }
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

    if (showWriteDialog) {
        AlertDialog(
            onDismissRequest = { showWriteDialog = false },
            title = { Text("写入 OSD 参数？") },
            text = {
                Text("新的叠加内容、位置和显示方式会立即影响设备画面。确认后会先保存本机草稿，再向设备写入。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWriteDialog = false
                        buildParams()?.let { writeToDevice(it) }
                    },
                ) { Text("确认写入") }
            },
            dismissButton = {
                TextButton(onClick = { showWriteDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun OsdSwitchRow(
    title: String,
    description: String,
    value: Boolean?,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                if (value == null) description + "；当前未读取" else description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = value ?: false, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun OsdCapabilityNote(
    readState: CapabilityState,
    writeState: CapabilityState,
) {
    val text = when {
        readState == CapabilityState.UNSUPPORTED && writeState == CapabilityState.UNSUPPORTED ->
            "设备未确认 OSD 读取和写入能力。本页仍可保存本机草稿，实际配置请使用设备网页。"
        readState == CapabilityState.UNSUPPORTED ->
            "设备未确认 OSD 读取能力；写入能力：" + osdCapabilityLabel(writeState) + "。"
        writeState != CapabilityState.SUPPORTED ->
            "读取能力：" + osdCapabilityLabel(readState) + "；写入能力：" + osdCapabilityLabel(writeState) +
                "。未确认写入前只能保存本机草稿。"
        else -> "读取能力：" + osdCapabilityLabel(readState) + "；写入能力：" + osdCapabilityLabel(writeState) +
            "。写入结果仍以设备响应为准。"
    }
    InfoBanner(text)
}

private fun osdCapabilityLabel(state: CapabilityState): String = when (state) {
    CapabilityState.SUPPORTED -> "已确认"
    CapabilityState.UNKNOWN -> "未确认"
    CapabilityState.UNSUPPORTED -> "不支持"
}

private fun validateOsd(
    logoX: String,
    logoY: String,
    textX: String,
    textY: String,
    distance: String,
    platePos: String,
    textTimeout: String,
    dateFormat: String?,
): ValidationResult {
    val issues = mutableListOf<ValidationIssue>()
    fun add(result: ValidationResult) {
        if (result is ValidationResult.Invalid) issues += result.issues
    }
    fun coordinate(value: String, label: String) {
        if (value.isBlank()) return
        val parsed = value.trim().toIntOrNull()
        if (parsed == null) {
            issues += ValidationIssue(ValidationField.OSD, ValidationCode.MALFORMED, label + "必须是整数")
        } else {
            add(Validators.osdCoordinate(parsed))
        }
    }
    fun nonNegativeInteger(value: String, label: String) {
        if (value.isBlank()) return
        val parsed = value.trim().toIntOrNull()
        when {
            parsed == null -> issues += ValidationIssue(
                ValidationField.CONFIG,
                ValidationCode.MALFORMED,
                label + "必须是整数",
            )
            parsed < 0 -> issues += ValidationIssue(
                ValidationField.CONFIG,
                ValidationCode.OUT_OF_RANGE,
                label + "不能小于 0",
            )
        }
    }
    coordinate(logoX, "标志 X")
    coordinate(logoY, "标志 Y")
    coordinate(textX, "文字 X")
    coordinate(textY, "文字 Y")
    nonNegativeInteger(distance, "距离")
    nonNegativeInteger(platePos, "车牌位置")
    nonNegativeInteger(textTimeout, "文字显示时长")
    val normalizedDateFormat = dateFormat?.trim().orEmpty()
    if (normalizedDateFormat.isNotEmpty() && normalizedDateFormat !in osdDateFormats) {
        issues += ValidationIssue(
            ValidationField.OSD,
            ValidationCode.UNSUPPORTED,
            "日期格式必须是 YYYY/MM/DD、DD/MM/YYYY 或 MM/DD/YYYY",
        )
    }
    return if (issues.isEmpty()) ValidationResult.Valid else ValidationResult.Invalid(issues)
}

private fun String.toNullableInt(): Int? = trim().toIntOrNull()

private fun applyOsdParams(
    params: OsdParams,
    onTimestampEnabled: (Boolean?) -> Unit,
    onLogoEnabled: (Boolean?) -> Unit,
    onTextEnabled: (Boolean?) -> Unit,
    onLogoX: (String) -> Unit,
    onLogoY: (String) -> Unit,
    onTextX: (String) -> Unit,
    onTextY: (String) -> Unit,
    onOverlayText: (String?) -> Unit,
    onDateFormat: (String?) -> Unit,
    onRealtimeShow: (Boolean?) -> Unit,
    onDistance: (String) -> Unit,
    onPlatePos: (String) -> Unit,
    onRealtimeResult: (Boolean?) -> Unit,
    onVirtualLoopArea: (Boolean?) -> Unit,
    onTextTimeout: (String) -> Unit,
    onRawJson: (String?) -> Unit,
) {
    onTimestampEnabled(params.timestampEnabled)
    onLogoEnabled(params.logoEnabled)
    onTextEnabled(params.textEnabled)
    onLogoX(params.logoX?.toString().orEmpty())
    onLogoY(params.logoY?.toString().orEmpty())
    onTextX(params.textX?.toString().orEmpty())
    onTextY(params.textY?.toString().orEmpty())
    onOverlayText(params.overlayText)
    onDateFormat(params.dateFormat)
    onRealtimeShow(params.realtimeShow)
    onDistance(params.distance?.toString().orEmpty())
    onPlatePos(params.platePos?.toString().orEmpty())
    onRealtimeResult(params.realtimeResult)
    onVirtualLoopArea(params.virtualLoopArea)
    onTextTimeout(params.textTimeout?.toString().orEmpty())
    onRawJson(params.rawJson)
}

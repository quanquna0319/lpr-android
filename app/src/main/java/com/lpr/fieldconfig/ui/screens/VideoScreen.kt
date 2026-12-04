package com.lpr.fieldconfig.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.lpr.fieldconfig.domain.BitrateMode
import com.lpr.fieldconfig.domain.CapabilityState
import com.lpr.fieldconfig.domain.ConfigKind
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.EncodeParams
import com.lpr.fieldconfig.domain.ValidationCode
import com.lpr.fieldconfig.domain.ValidationField
import com.lpr.fieldconfig.domain.ValidationResult
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.domain.combined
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

private val encodeDraftJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoScreen(
    deviceId: Long,
    deviceRepository: DeviceRepository,
    configRepository: ConfigRepository,
    httpClient: VzHttpClient,
    onBack: () -> Unit,
) {
    var device by remember(deviceId) { mutableStateOf<Device?>(null) }
    var draft by remember(deviceId) { mutableStateOf<ConfigDraft?>(null) }
    var deviceLoaded by remember(deviceId) { mutableStateOf(false) }
    var draftLoaded by remember(deviceId) { mutableStateOf(false) }
    var formReady by remember(deviceId) { mutableStateOf(false) }

    var width by remember(deviceId) { mutableStateOf("") }
    var height by remember(deviceId) { mutableStateOf("") }
    var resolutionCode by remember(deviceId) { mutableStateOf("") }
    var frameRate by remember(deviceId) { mutableStateOf("") }
    var bitrate by remember(deviceId) { mutableStateOf("") }
    var bitrateMode by remember(deviceId) { mutableStateOf(BitrateMode.CBR) }
    var rateTypeCode by remember(deviceId) { mutableStateOf("") }
    var codec by remember(deviceId) { mutableStateOf("H.264") }
    var encodeTypeCode by remember(deviceId) { mutableStateOf("") }
    var imageQuality by remember(deviceId) { mutableStateOf("") }
    var dataRateVerified by remember(deviceId) { mutableStateOf(false) }
    var videoQualityVerified by remember(deviceId) { mutableStateOf(false) }
    var channel by remember(deviceId) { mutableIntStateOf(0) }
    var streamIndex by remember(deviceId) { mutableStateOf<Int?>(null) }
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
        configRepository.latest(deviceId, ConfigKind.ENCODE).collectLatest {
            draft = it
            draftLoaded = true
        }
    }
    LaunchedEffect(device, draftLoaded) {
        if (!formReady && device != null && draftLoaded) {
            val payload = draft?.payloadJson
            if (payload.isNullOrBlank()) {
                codec = "H.264"
            } else {
                try {
                    applyEncodeParams(
                        encodeDraftJson.decodeFromString(EncodeParams.serializer(), payload),
                        onWidth = { width = it },
                        onHeight = { height = it },
                        onResolution = { resolutionCode = it },
                        onFrameRate = { frameRate = it },
                        onBitrate = { bitrate = it },
                        onMode = { bitrateMode = it },
                        onRateType = { rateTypeCode = it },
                        onCodec = { codec = it },
                        onEncodeTypeCode = { encodeTypeCode = it },
                        onQuality = { imageQuality = it },
                        onDataRateVerified = { dataRateVerified = it },
                        onVideoQualityVerified = { videoQualityVerified = it },
                        onChannel = { channel = it },
                        onStreamIndex = { streamIndex = it },
                        onRawJson = { rawJson = it },
                    )
                } catch (e: Exception) {
                    error = "本机编码草稿无法解析，未载入表单：" + (e.message ?: "JSON 格式错误")
                }
            }
            formReady = true
        }
    }

    val currentDevice = device
    val readCapability = currentDevice?.capabilities?.get(DeviceCapability.ENCODE_READ)
        ?: CapabilityState.UNKNOWN
    val writeCapability = currentDevice?.capabilities?.get(DeviceCapability.ENCODE_WRITE)
        ?: CapabilityState.UNKNOWN
    val issues = (validation as? ValidationResult.Invalid)?.issues.orEmpty()

    fun issueText(field: ValidationField): String? = issues
        .filter { it.field == field }
        .joinToString("；") { it.message }
        .ifBlank { null }

    fun buildParams(): EncodeParams? {
        val widthValue = width.trim().toIntOrNull()
        val heightValue = height.trim().toIntOrNull()
        val resolutionValue = resolutionCode.trim().toIntOrNull()
        val frameRateValue = frameRate.trim().toIntOrNull()
        val bitrateValue = bitrate.trim().toIntOrNull()
        val qualityValue = imageQuality.trim().toIntOrNull()
        val rateTypeValue = rateTypeCode.trim().toIntOrNull()
        val encodeTypeValue = encodeTypeCode.trim().toIntOrNull()
        val result = listOf(
            optionalIntValidation(resolutionCode, ValidationField.CONFIG, 0..255, "分辨率代码"),
            intValidation(frameRate, ValidationField.CONFIG, 1..120, "帧率"),
            Validators.bitrate(bitrateValue, bitrateMode),
            optionalIntValidation(rateTypeCode, ValidationField.CONFIG, 0..255, "码流类型代码"),
            optionalIntValidation(encodeTypeCode, ValidationField.CONFIG, 0..255, "编码类型代码"),
            intValidation(imageQuality, ValidationField.CONFIG, 0..100, "图像质量"),
            if (encodeTypeValue == null && codec.isBlank()) {
                ValidationResult.invalid(ValidationField.CONFIG, ValidationCode.REQUIRED, "请输入编码格式或编码类型代码")
            } else {
                ValidationResult.Valid
            },
        ).combined()
        validation = result
        if (result is ValidationResult.Invalid) {
            error = result.issues.joinToString("；") { it.message }
            return null
        }
        return EncodeParams(
            channel = channel,
            streamIndex = streamIndex,
            width = widthValue,
            height = heightValue,
            resolution = resolutionValue,
            frameRate = requireNotNull(frameRateValue),
            bitrate = if (dataRateVerified) null else requireNotNull(bitrateValue),
            dataRate = if (dataRateVerified) requireNotNull(bitrateValue) else null,
            bitrateMode = if (rateTypeValue == null) bitrateMode else null,
            rateType = rateTypeValue,
            encodeType = if (encodeTypeValue == null) codec.trim() else null,
            encodeTypeCode = encodeTypeValue,
            imageQuality = if (videoQualityVerified) null else requireNotNull(qualityValue),
            videoQuality = if (videoQualityVerified) requireNotNull(qualityValue) else null,
            rawJson = rawJson,
        )
    }

    fun saveDraft(params: EncodeParams) {
        scope.launch {
            try {
                val payload = encodeDraftJson.encodeToString(EncodeParams.serializer(), params)
                configRepository.save(deviceId, ConfigKind.ENCODE, payload)
                error = null
                notice = "视频编码草稿已保存到本机；尚未写入设备。"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "保存本机草稿失败：" + (e.message ?: "未知错误")
            }
        }
    }

    fun readFromDevice() {
        val target = currentDevice ?: return
        if (readCapability == CapabilityState.UNSUPPORTED) {
            error = "设备未确认编码读取能力，无法读取。可保存本机草稿或使用设备网页。"
            return
        }
        scope.launch {
            busy = true
            error = null
            notice = null
            try {
                val password = deviceRepository.password(target)
                val credentials = password?.let { VzCredentials(target.username.orEmpty(), it) }
                when (val result = httpClient.readEncode(target, channel, credentials)) {
                    is VzResult.Confirmed -> {
                        applyEncodeParams(
                            result.value,
                            onWidth = { width = it },
                            onHeight = { height = it },
                            onResolution = { resolutionCode = it },
                            onFrameRate = { frameRate = it },
                            onBitrate = { bitrate = it },
                            onMode = { bitrateMode = it },
                            onRateType = { rateTypeCode = it },
                            onCodec = { codec = it },
                            onEncodeTypeCode = { encodeTypeCode = it },
                            onQuality = { imageQuality = it },
                            onDataRateVerified = { dataRateVerified = it },
                            onVideoQualityVerified = { videoQualityVerified = it },
                            onChannel = { channel = it },
                            onStreamIndex = { streamIndex = it },
                            onRawJson = { rawJson = it },
                        )
                        validation = null
                        notice = "已从设备读取并确认编码参数。"
                    }
                    is VzResult.SentUnverified -> {
                        error = "设备已响应，但未返回可确认的编码参数；表单未被更新。"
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

    fun writeToDevice(params: EncodeParams) {
        val target = currentDevice ?: return
        if (params.resolution == null) {
            error = "尚未读取设备分辨率代码，不能直接写入。请先点击“读取设备”获取并核对分辨率代码后再保存到设备；仍可保存本机草稿。"
            return
        }
        scope.launch {
            busy = true
            error = null
            notice = null
            var draftSaved = false
            try {
                val payload = encodeDraftJson.encodeToString(EncodeParams.serializer(), params)
                configRepository.save(deviceId, ConfigKind.ENCODE, payload)
                draftSaved = true
                notice = "本机草稿已保存，正在向设备写入编码参数……"
                val password = deviceRepository.password(target)
                val credentials = password?.let { VzCredentials(target.username.orEmpty(), it) }
                when (val result = httpClient.writeEncode(target, params, channel, credentials)) {
                    is VzResult.Confirmed -> {
                        applyEncodeParams(
                            result.value,
                            onWidth = { width = it },
                            onHeight = { height = it },
                            onResolution = { resolutionCode = it },
                            onFrameRate = { frameRate = it },
                            onBitrate = { bitrate = it },
                            onMode = { bitrateMode = it },
                            onRateType = { rateTypeCode = it },
                            onCodec = { codec = it },
                            onEncodeTypeCode = { encodeTypeCode = it },
                            onQuality = { imageQuality = it },
                            onDataRateVerified = { dataRateVerified = it },
                            onVideoQualityVerified = { videoQualityVerified = it },
                            onChannel = { channel = it },
                            onStreamIndex = { streamIndex = it },
                            onRawJson = { rawJson = it },
                        )
                        notice = "设备已确认编码参数更新。"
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
                title = { Text("视频编码") },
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
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(currentDevice.name, style = MaterialTheme.typography.titleLarge)
                            Text(
                                currentDevice.host + ":" + currentDevice.httpPort,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            DeviceStatusChip(currentDevice.status)
                            Text(
                                "当前通道：" + channel + "；码流序号：" + (streamIndex ?: "未提供") +
                                    "；未建模字段通过原始 JSON 保留在草稿中。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    item {
                        InfoBanner("编码参数会影响预览与录像。直接写入前会要求确认，且只以设备明确响应为成功。")
                    }
                    item {
                        EncodeCapabilityNote(readCapability, writeCapability)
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
                        SectionHeader("编码参数")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FormTextField(
                                value = resolutionCode,
                                onValueChange = { resolutionCode = it; validation = null },
                                label = "分辨率代码（0–255）",
                                supportingText = issueText(ValidationField.CONFIG)
                                    ?: if (resolutionCode.isBlank()) {
                                        "直接写入前请先读取设备分辨率代码；本机草稿可不填。"
                                    } else {
                                        "直接写入将使用此设备分辨率代码，不做宽高映射。"
                                    },
                                isError = issueText(ValidationField.CONFIG) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = width,
                                onValueChange = {},
                                label = "宽度（设备返回）",
                                supportingText = if (width.isBlank()) {
                                    "以设备分辨率代码为准"
                                } else {
                                    "设备返回的参考宽度；实际写入以分辨率代码为准"
                                },
                                enabled = false,
                            )
                            FormTextField(
                                value = height,
                                onValueChange = {},
                                label = "高度（设备返回）",
                                supportingText = if (height.isBlank()) {
                                    "以设备分辨率代码为准"
                                } else {
                                    "设备返回的参考高度；实际写入以分辨率代码为准"
                                },
                                enabled = false,
                            )
                            FormTextField(
                                value = frameRate,
                                onValueChange = { frameRate = it; validation = null },
                                label = "帧率",
                                supportingText = issueText(ValidationField.CONFIG),
                                isError = issueText(ValidationField.CONFIG) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = bitrate,
                                onValueChange = { bitrate = it; validation = null },
                                label = if (dataRateVerified) "码流值（data_rate）" else "码流值",
                                supportingText = issueText(ValidationField.BITRATE),
                                isError = issueText(ValidationField.BITRATE) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = rateTypeCode,
                                onValueChange = { rateTypeCode = it; validation = null },
                                label = "码流类型代码（可选，0–255）",
                                supportingText = issueText(ValidationField.CONFIG),
                                isError = issueText(ValidationField.CONFIG) != null,
                                enabled = !busy,
                            )
                            if (rateTypeCode.isBlank()) {
                                DropdownField(
                                    value = bitrateMode,
                                    options = BitrateMode.entries,
                                    optionLabel = { mode -> if (mode == BitrateMode.CBR) "CBR 恒定码率" else "VBR 可变码率" },
                                    onValueChange = { bitrateMode = it; validation = null },
                                    label = "码流模式",
                                )
                            }
                            FormTextField(
                                value = encodeTypeCode,
                                onValueChange = { encodeTypeCode = it; validation = null },
                                label = "编码类型代码（可选，0–255）",
                                supportingText = issueText(ValidationField.CONFIG),
                                isError = issueText(ValidationField.CONFIG) != null,
                                enabled = !busy,
                            )
                            if (encodeTypeCode.isBlank()) {
                                FormTextField(
                                    value = codec,
                                    onValueChange = { codec = it; validation = null },
                                    label = "编码格式",
                                    supportingText = issueText(ValidationField.CONFIG),
                                    isError = issueText(ValidationField.CONFIG) != null,
                                    enabled = !busy,
                                )
                            }
                            FormTextField(
                                value = imageQuality,
                                onValueChange = { imageQuality = it; validation = null },
                                label = if (videoQualityVerified) "图像质量（video_quality，0–100）" else "图像质量（0–100）",
                                supportingText = issueText(ValidationField.CONFIG),
                                isError = issueText(ValidationField.CONFIG) != null,
                                enabled = !busy,
                            )
                        }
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
                                        if (params.resolution == null) {
                                            error = "尚未读取设备分辨率代码，不能直接写入。请先点击“读取设备”获取并核对分辨率代码后再保存到设备；仍可保存本机草稿。"
                                        } else if (writeCapability == CapabilityState.SUPPORTED) {
                                            showWriteDialog = true
                                        } else {
                                            error = if (writeCapability == CapabilityState.UNKNOWN) {
                                                "编码写入能力尚未确认，不能直接写入。请先保存草稿或使用设备网页。"
                                            } else {
                                                "设备不支持或未验证编码写入，不能直接写入。请保存草稿或使用设备网页。"
                                            }
                                        }
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("保存到设备") }
                        }
                    }
                }
            }
        }
    }

    if (showWriteDialog) {
        AlertDialog(
            onDismissRequest = { showWriteDialog = false },
            title = { Text("写入编码参数？") },
            text = {
                Text("新的编码参数可能影响预览、录像和兼容性。确认后会先保存本机草稿，再向设备写入。")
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
private fun EncodeCapabilityNote(
    readState: CapabilityState,
    writeState: CapabilityState,
) {
    val text = when {
        readState == CapabilityState.UNSUPPORTED && writeState == CapabilityState.UNSUPPORTED ->
            "设备未确认编码读取和写入能力。本页仍可保存本机草稿，实际配置请使用设备网页。"
        readState == CapabilityState.UNSUPPORTED ->
            "设备未确认编码读取能力；写入能力：" + capabilityLabel(writeState) + "。"
        writeState != CapabilityState.SUPPORTED ->
            "读取能力：" + capabilityLabel(readState) + "；写入能力：" + capabilityLabel(writeState) +
                "。未确认写入前只能保存本机草稿。"
        else -> "读取能力：" + capabilityLabel(readState) + "；写入能力：" + capabilityLabel(writeState) +
            "。写入结果仍以设备响应为准。"
    }
    InfoBanner(text)
}

private fun capabilityLabel(state: CapabilityState): String = when (state) {
    CapabilityState.SUPPORTED -> "已确认"
    CapabilityState.UNKNOWN -> "未确认"
    CapabilityState.UNSUPPORTED -> "不支持"
}

private fun intValidation(
    value: String,
    field: ValidationField,
    range: IntRange,
    label: String,
): ValidationResult {
    val parsed = value.trim().toIntOrNull()
    return when {
        value.isBlank() -> ValidationResult.invalid(field, ValidationCode.REQUIRED, "请输入${label}")
        parsed == null -> ValidationResult.invalid(field, ValidationCode.MALFORMED, "${label}必须是整数")
        parsed !in range -> ValidationResult.invalid(
            field,
            ValidationCode.OUT_OF_RANGE,
            "${label}必须在 " + range.first + "–" + range.last + " 之间",
        )
        else -> ValidationResult.Valid
    }
}

private fun optionalIntValidation(
    value: String,
    field: ValidationField,
    range: IntRange,
    label: String,
): ValidationResult {
    if (value.isBlank()) return ValidationResult.Valid
    val parsed = value.trim().toIntOrNull()
        ?: return ValidationResult.invalid(field, ValidationCode.MALFORMED, label + "必须是整数")
    return if (parsed !in range) {
        ValidationResult.invalid(
            field,
            ValidationCode.OUT_OF_RANGE,
            label + "必须在 " + range.first + "–" + range.last + " 之间",
        )
    } else {
        ValidationResult.Valid
    }
}

private fun applyEncodeParams(
    params: EncodeParams,
    onWidth: (String) -> Unit,
    onHeight: (String) -> Unit,
    onResolution: (String) -> Unit,
    onFrameRate: (String) -> Unit,
    onBitrate: (String) -> Unit,
    onMode: (BitrateMode) -> Unit,
    onRateType: (String) -> Unit,
    onCodec: (String) -> Unit,
    onEncodeTypeCode: (String) -> Unit,
    onQuality: (String) -> Unit,
    onDataRateVerified: (Boolean) -> Unit,
    onVideoQualityVerified: (Boolean) -> Unit,
    onChannel: (Int) -> Unit,
    onStreamIndex: (Int?) -> Unit,
    onRawJson: (String?) -> Unit,
) {
    onWidth(params.width?.toString().orEmpty())
    onHeight(params.height?.toString().orEmpty())
    onResolution(params.resolution?.toString().orEmpty())
    onFrameRate(params.frameRate?.toString().orEmpty())
    onBitrate((params.dataRate ?: params.bitrate)?.toString().orEmpty())
    onDataRateVerified(params.dataRate != null)
    onMode(
        params.bitrateMode ?: when (params.rateType) {
            0 -> BitrateMode.CBR
            1 -> BitrateMode.VBR
            else -> BitrateMode.CBR
        },
    )
    onRateType(params.rateType?.toString().orEmpty())
    onCodec(params.encodeType.orEmpty())
    onEncodeTypeCode(params.encodeTypeCode?.toString().orEmpty())
    onQuality((params.videoQuality ?: params.imageQuality)?.toString().orEmpty())
    onVideoQualityVerified(params.videoQuality != null)
    onChannel(params.channel ?: 0)
    onStreamIndex(params.streamIndex)
    onRawJson(params.rawJson)
}

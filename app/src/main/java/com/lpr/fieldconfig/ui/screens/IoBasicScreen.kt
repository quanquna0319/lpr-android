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
import com.lpr.fieldconfig.data.repository.ConfigRepository
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.domain.ConfigKind
import com.lpr.fieldconfig.ui.components.DeviceStatusChip
import com.lpr.fieldconfig.ui.components.DropdownField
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val ioBasicJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

private val triggerModes = listOf("自动", "手动", "关闭")

@Serializable
private data class IoBasicDraft(
    val schema: String = IO_BASIC_SCHEMA,
    val output1Enabled: Boolean = false,
    val output1Level: Int = 0,
    val output2Enabled: Boolean = false,
    val output2Level: Int = 0,
    val triggerMode: String = "自动",
    val province: String = "",
)

private const val IO_BASIC_SCHEMA = "io_basic_v1"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IoBasicScreen(
    deviceId: Long,
    deviceRepository: DeviceRepository,
    configRepository: ConfigRepository,
    onBack: () -> Unit,
    onOpenWeb: () -> Unit,
) {
    var device by remember(deviceId) { mutableStateOf<Device?>(null) }
    var draft by remember(deviceId) { mutableStateOf<ConfigDraft?>(null) }
    var deviceLoaded by remember(deviceId) { mutableStateOf(false) }
    var draftLoaded by remember(deviceId) { mutableStateOf(false) }
    var formReady by remember(deviceId) { mutableStateOf(false) }

    var output1Enabled by remember(deviceId) { mutableStateOf(false) }
    var output1Level by remember(deviceId) { mutableStateOf(0) }
    var output2Enabled by remember(deviceId) { mutableStateOf(false) }
    var output2Level by remember(deviceId) { mutableStateOf(0) }
    var triggerMode by remember(deviceId) { mutableStateOf("自动") }
    var province by remember(deviceId) { mutableStateOf("") }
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
        configRepository.latest(deviceId, ConfigKind.OTHER).collectLatest {
            draft = it
            draftLoaded = true
        }
    }
    LaunchedEffect(device, draftLoaded) {
        if (!formReady && device != null && draftLoaded) {
            val payload = draft?.payloadJson
            if (payload.isNullOrBlank()) {
                triggerMode = "自动"
            } else {
                try {
                    val parsed = ioBasicJson.decodeFromString(IoBasicDraft.serializer(), payload)
                    if (parsed.schema != IO_BASIC_SCHEMA) {
                        error = "当前 OTHER 草稿不是 IO/基础配置，未载入表单。"
                    } else {
                        output1Enabled = parsed.output1Enabled
                        output1Level = parsed.output1Level.coerceIn(0, 1)
                        output2Enabled = parsed.output2Enabled
                        output2Level = parsed.output2Level.coerceIn(0, 1)
                        triggerMode = parsed.triggerMode.takeIf { it in triggerModes } ?: "自动"
                        province = parsed.province
                    }
                } catch (e: Exception) {
                    error = "本机 IO/基础草稿无法解析，未载入表单：" + (e.message ?: "JSON 格式错误")
                }
            }
            formReady = true
        }
    }

    val currentDevice = device

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text("IO 与基础") },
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
                                text = "本机草稿 · 未写入设备",
                                container = MaterialTheme.colorScheme.tertiaryContainer,
                                content = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                    item {
                        InfoBanner("本页仅保存本机草稿，不会写入设备。IO 与基础参数的设备端协议尚未验证，请使用设备网页完成实际配置。")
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
                        SectionHeader("输出开关与电平")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutputSwitchRow(
                                title = "输出 1",
                                enabled = output1Enabled,
                                onEnabledChange = { output1Enabled = it },
                                level = output1Level,
                                onLevelChange = { output1Level = it },
                            )
                            OutputSwitchRow(
                                title = "输出 2",
                                enabled = output2Enabled,
                                onEnabledChange = { output2Enabled = it },
                                level = output2Level,
                                onLevelChange = { output2Level = it },
                            )
                        }
                    }
                    item {
                        SectionHeader("触发与区域")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            DropdownField(
                                value = triggerMode,
                                options = triggerModes,
                                optionLabel = { it },
                                onValueChange = { triggerMode = it },
                                label = "触发模式",
                            )
                            FormTextField(
                                value = province,
                                onValueChange = { province = it },
                                label = "省份/地区",
                                supportingText = "作为本机草稿字段保存；不会下发给设备。",
                                enabled = !busy,
                            )
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val validationError = validateIoBasic(triggerMode, province)
                                    if (validationError != null) {
                                        error = validationError
                                    } else {
                                        scope.launch {
                                            busy = true
                                            error = null
                                            notice = null
                                            try {
                                                val value = IoBasicDraft(
                                                    output1Enabled = output1Enabled,
                                                    output1Level = output1Level,
                                                    output2Enabled = output2Enabled,
                                                    output2Level = output2Level,
                                                    triggerMode = triggerMode,
                                                    province = province.trim(),
                                                )
                                                val payload = ioBasicJson.encodeToString(IoBasicDraft.serializer(), value)
                                                configRepository.save(deviceId, ConfigKind.OTHER, payload)
                                                notice = "IO/基础配置草稿已保存到本机；未写入设备。"
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                error = "保存本机草稿失败：" + (e.message ?: "未知错误")
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("保存本机草稿") }
                            OutlinedButton(
                                onClick = onOpenWeb,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.Language, contentDescription = null)
                                Text("打开设备网页完成实际配置")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutputSwitchRow(
    title: String,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    level: Int,
    onLevelChange: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (enabled) "已启用" else "已关闭",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        DropdownField(
            value = level,
            options = listOf(0, 1),
            optionLabel = { value -> if (value == 1) "高电平" else "低电平" },
            onValueChange = onLevelChange,
            label = "${title} 电平",
        )
    }
}

private fun validateIoBasic(triggerMode: String, province: String): String? = when {
    triggerMode !in triggerModes -> "请选择有效的触发模式"
    province.isBlank() -> "请输入省份/地区"
    else -> null
}

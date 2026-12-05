package com.lpr.fieldconfig.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.net.BusPortProbe
import com.lpr.fieldconfig.data.net.BusPortProbeReport
import com.lpr.fieldconfig.data.net.BusPortStatus
import com.lpr.fieldconfig.data.net.VzCredentials
import com.lpr.fieldconfig.data.net.VzHttpClient
import com.lpr.fieldconfig.data.net.VzResult
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.domain.CapabilityState
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.DeviceStatus
import com.lpr.fieldconfig.domain.EncodeParams
import com.lpr.fieldconfig.domain.ManualResultParams
import com.lpr.fieldconfig.domain.NetworkConfig
import com.lpr.fieldconfig.domain.OsdParams
import com.lpr.fieldconfig.domain.ProbeResult
import com.lpr.fieldconfig.ui.components.DeviceStatusChip
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.InfoBanner
import com.lpr.fieldconfig.ui.components.InlineError
import com.lpr.fieldconfig.ui.components.LoadingState
import com.lpr.fieldconfig.ui.components.SectionHeader
import com.lpr.fieldconfig.ui.components.StatusChip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceDetailScreen(
    deviceId: Long,
    deviceRepository: DeviceRepository,
    httpClient: VzHttpClient,
    onBack: () -> Unit,
    onNetwork: () -> Unit,
    onVideo: () -> Unit,
    onOsd: () -> Unit,
    onIoBasic: () -> Unit,
    onManual: () -> Unit,
    onOpenWeb: () -> Unit,
    onRestart: suspend () -> VzResult<Unit>,
) {
    var device by remember { mutableStateOf<Device?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var showRestartDialog by remember { mutableStateOf(false) }
    var restarting by remember { mutableStateOf(false) }
    var restartMessage by remember { mutableStateOf<String?>(null) }
    var restartMessageIsError by remember { mutableStateOf(false) }
    var probing by remember { mutableStateOf(false) }
    var probeMessage by remember { mutableStateOf<String?>(null) }
    var probeMessageIsError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val busProbe = remember { BusPortProbe() }

    LaunchedEffect(deviceId) {
        deviceRepository.observe(deviceId).collectLatest {
            device = it
            loaded = true
        }
    }

    val restartCapability = device?.capabilities?.get(DeviceCapability.RESTART)
        ?: CapabilityState.UNKNOWN
    val webCapability = device?.capabilities?.get(DeviceCapability.WEB_FALLBACK)
        ?: CapabilityState.UNKNOWN

    fun probeCapabilities() {
        val target = device ?: return
        scope.launch {
            probing = true
            probeMessage = null
            probeMessageIsError = false
            var probeMessageNote: String? = null
            try {
                deviceRepository.setStatus(target.id, DeviceStatus.CHECKING)
                val password = deviceRepository.password(target).orEmpty()
                val credentials = VzCredentials(target.username.orEmpty(), password)
                val results = coroutineScope {
                    val firmware = async { httpClient.probe(target, credentials) }
                    val network = async { httpClient.readNetwork(target, credentials) }
                    val encode = async { httpClient.readEncode(target, 0, credentials) }
                    val osd = async { httpClient.readOsd(target, 0, credentials) }
                    val manual = async { httpClient.readManual(target, 0, credentials) }
                    // BUS 端口探测只发 start_login 握手，不触达任何写命令；已配置端口排在候选表最前。
                    val bus = async { busProbe.probe(target.host, busProbe.candidatePorts(target.busPort)) }
                    ProbeResults(
                        firmware = firmware.await(),
                        network = network.await(),
                        encode = encode.await(),
                        osd = osd.await(),
                        manual = manual.await(),
                        bus = bus.await(),
                    )
                }
                val firmwareResult = results.firmware
                val networkResult = results.network
                val encodeResult = results.encode
                val osdResult = results.osd
                val manualResult = results.manual
                val busResult = results.bus
                val confirmed = mutableListOf<String>()
                var reachable = false

                if (firmwareResult !is VzResult.Failed) reachable = true
                when (firmwareResult) {
                    is VzResult.Confirmed -> {
                        val firmware = firmwareResult.value.firmware
                        if (firmware != null) {
                            deviceRepository.save(target.copy(firmwareVersion = firmware.text))
                            confirmed += "固件读取"
                        }
                        deviceRepository.markCapability(target.id, DeviceCapability.FIRMWARE_READ, CapabilityState.SUPPORTED)
                    }
                    is VzResult.SentUnverified -> Unit
                    is VzResult.Failed -> Unit
                }
                if (networkResult !is VzResult.Failed) reachable = true
                if (networkResult is VzResult.Confirmed) {
                    deviceRepository.markCapability(target.id, DeviceCapability.NETWORK_READ, CapabilityState.SUPPORTED)
                    deviceRepository.markCapability(target.id, DeviceCapability.NETWORK_WRITE, CapabilityState.SUPPORTED)
                    confirmed += "网络读取/写入"
                }
                if (encodeResult !is VzResult.Failed) reachable = true
                if (encodeResult is VzResult.Confirmed) {
                    deviceRepository.markCapability(target.id, DeviceCapability.ENCODE_READ, CapabilityState.SUPPORTED)
                    deviceRepository.markCapability(target.id, DeviceCapability.ENCODE_WRITE, CapabilityState.SUPPORTED)
                    confirmed += "编码读取/写入"
                }
                if (osdResult !is VzResult.Failed) reachable = true
                if (osdResult is VzResult.Confirmed) {
                    deviceRepository.markCapability(target.id, DeviceCapability.OSD_READ, CapabilityState.SUPPORTED)
                    deviceRepository.markCapability(target.id, DeviceCapability.OSD_WRITE, CapabilityState.SUPPORTED)
                    confirmed += "OSD 读取/写入"
                }
                if (manualResult !is VzResult.Failed) reachable = true
                if (manualResult is VzResult.Confirmed) {
                    deviceRepository.markCapability(target.id, DeviceCapability.MANUAL_RESULT_READ, CapabilityState.SUPPORTED)
                    deviceRepository.markCapability(target.id, DeviceCapability.MANUAL_RESULT_WRITE, CapabilityState.SUPPORTED)
                    confirmed += "人工结果读取/写入"
                }
                // 私有 BUS 端口：确认后即可用于白名单通道；探测只发握手。
                val busConfirmedPort = busResult.confirmedPort
                if (busConfirmedPort != null) {
                    reachable = true
                    deviceRepository.markCapability(target.id, DeviceCapability.BUS_PORT, CapabilityState.SUPPORTED)
                    confirmed += "私有 BUS 端口 " + busConfirmedPort
                    if (busConfirmedPort != target.busPort) {
                        deviceRepository.save(target.copy(busPort = busConfirmedPort))
                        probeMessageNote = "已把设备的私有 BUS 端口从 " + target.busPort + " 更正为 " + busConfirmedPort + "。"
                    }
                } else if (busResult.outcomes.any { it.port == target.busPort && it.status == BusPortStatus.CONNECTION_REFUSED }) {
                    deviceRepository.markCapability(target.id, DeviceCapability.BUS_PORT, CapabilityState.UNSUPPORTED)
                }
                val busNote = busResult.describe()
                if (reachable) {
                    deviceRepository.setStatus(target.id, DeviceStatus.ONLINE)
                    deviceRepository.markCapability(target.id, DeviceCapability.WEB_FALLBACK, CapabilityState.SUPPORTED)
                    probeMessage = if (confirmed.isEmpty()) {
                        "设备可访问，但未返回可确认的配置参数；未确认配置能力。" + busNote
                    } else {
                        "设备可达；已确认：" + confirmed.joinToString("、") +
                            "。能力确认不代表写入已经成功；重启能力仍未验证。" + busNote +
                            (probeMessageNote?.let { " " + it } ?: "")
                    }
                } else {
                    deviceRepository.setStatus(target.id, DeviceStatus.ERROR)
                    probeMessageIsError = true
                    probeMessage = "检测失败：设备未返回可确认的 HTTP 响应。未确认设备能力。" + busNote
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                deviceRepository.setStatus(target.id, DeviceStatus.ERROR)
                probeMessageIsError = true
                probeMessage = "检测失败：" + (e.message ?: "未知错误") + "。未确认设备能力。"
            } finally {
                probing = false
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text(device?.name?.ifBlank { "设备详情" } ?: "设备详情") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        when {
            !loaded -> Column(Modifier.padding(padding)) { LoadingState("正在读取设备台账") }
            device == null -> EmptyState(
                title = "设备不存在",
                body = "该设备可能已从本机台账删除。",
                modifier = Modifier.fillMaxSize().padding(padding),
                fill = true,
            )
            else -> {
                val current = requireNotNull(device)
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        DeviceOverview(current)
                    }
                    item {
                        Button(
                            onClick = { probeCapabilities() },
                            enabled = !probing && !restarting,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (probing) "正在检测设备能力…" else "检测设备能力")
                        }
                    }
                    if (probing) {
                        item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
                    }
                    probeMessage?.let { message ->
                        item {
                            if (probeMessageIsError) InlineError(message) else InfoBanner(message)
                        }
                    }
                    if (restarting) {
                        item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
                    }
                    restartMessage?.let { message ->
                        item {
                            if (restartMessageIsError) InlineError(message) else InfoBanner(message)
                        }
                    }
                    item {
                        SectionHeader("配置入口")
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            EditorButton("网络参数", "IP、掩码、网关、DNS 与端口", Icons.Outlined.Dns, onNetwork)
                            EditorButton("视频编码", "分辨率、帧率、码流与编码参数", Icons.Outlined.Videocam, onVideo)
                            EditorButton("OSD 参数", "日期、文字、位置与识别叠加参数", Icons.Outlined.TextFields, onOsd)
                            EditorButton("IO 与基础", "仅本机草稿；实际配置请使用设备网页", Icons.Outlined.Settings, onIoBasic)
                            EditorButton("人工结果", "仅本机草稿；实际纠正请使用设备网页", Icons.Outlined.Language, onManual)
                            OutlinedButton(
                                onClick = onOpenWeb,
                                enabled = webCapability != CapabilityState.UNSUPPORTED,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.Language, contentDescription = null)
                                Spacer8()
                                Text("打开设备网页")
                            }
                            if (webCapability == CapabilityState.UNSUPPORTED) {
                                Text(
                                    "设备未确认网页回退能力；请先核对设备型号与访问方式。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    item {
                        SectionHeader("设备能力")
                        CapabilityList(current)
                    }
                    item {
                        SectionHeader("重启")
                        Text(
                            when (restartCapability) {
                                CapabilityState.SUPPORTED -> "能力已确认。重启命令会发送到设备，设备可能短暂离线。"
                                CapabilityState.UNKNOWN -> "重启能力尚未确认，当前不可发起确认。"
                                CapabilityState.UNSUPPORTED -> "设备不支持或尚未验证重启能力。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = { showRestartDialog = true },
                            enabled = restartCapability == CapabilityState.SUPPORTED && !restarting,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) {
                            Icon(Icons.Outlined.RestartAlt, contentDescription = null)
                            Spacer8()
                            Text("确认重启操作")
                        }
                    }
                }
            }
        }
    }

    if (showRestartDialog) {
        AlertDialog(
            onDismissRequest = { showRestartDialog = false },
            title = { Text("确认重启操作？") },
            text = {
                Text("将向设备发送重启命令，设备会短暂离线。确认继续？")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestartDialog = false
                        scope.launch {
                            restarting = true
                            restartMessage = null
                            restartMessageIsError = false
                            try {
                                when (val result = onRestart()) {
                                    is VzResult.Confirmed -> {
                                        restartMessage = "设备已确认重启命令。设备会短暂离线，请稍后重新连接。"
                                    }
                                    is VzResult.SentUnverified -> {
                                        restartMessageIsError = true
                                        restartMessage = "重启请求已发送，但设备未确认；未视为成功。请稍后核对设备状态。"
                                    }
                                    is VzResult.Failed -> {
                                        restartMessageIsError = true
                                        restartMessage = "重启失败：" + result.message
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                restartMessageIsError = true
                                restartMessage = "重启失败：" + (e.message ?: "未知错误")
                            } finally {
                                restarting = false
                            }
                        }
                    },
                ) {
                    Text("确认重启")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestartDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun DeviceOverview(device: Device) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    device.parkingLot.ifBlank { "未填写停车场" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DeviceStatusChip(device.status)
        }
        DetailLine("设备地址", device.host + ":" + device.httpPort)
        DetailLine("序列号 SN", device.serialNumber.ifBlank { "未填写" })
        DetailLine("固件版本", device.firmwareVersion?.ifBlank { "未读取" } ?: "未读取")
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun EditorButton(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null)
        Spacer8()
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CapabilityList(device: Device) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DeviceCapability.entries.forEach { capability ->
            val state = device.capabilities[capability]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(capabilityLabel(capability), style = MaterialTheme.typography.bodyMedium)
                StatusChip(
                    text = when (state) {
                        CapabilityState.SUPPORTED -> "已确认"
                        CapabilityState.UNKNOWN -> "未确认"
                        CapabilityState.UNSUPPORTED -> "不支持"
                    },
                    container = when (state) {
                        CapabilityState.SUPPORTED -> MaterialTheme.colorScheme.primaryContainer
                        CapabilityState.UNKNOWN -> MaterialTheme.colorScheme.surfaceVariant
                        CapabilityState.UNSUPPORTED -> MaterialTheme.colorScheme.errorContainer
                    },
                    content = when (state) {
                        CapabilityState.SUPPORTED -> MaterialTheme.colorScheme.onPrimaryContainer
                        CapabilityState.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
                        CapabilityState.UNSUPPORTED -> MaterialTheme.colorScheme.onErrorContainer
                    },
                )
            }
        }
    }
}

private data class ProbeResults(
    val firmware: VzResult<ProbeResult>,
    val network: VzResult<NetworkConfig>,
    val encode: VzResult<EncodeParams>,
    val osd: VzResult<OsdParams>,
    val manual: VzResult<ManualResultParams>,
    val bus: BusPortProbeReport,
)

private fun capabilityLabel(capability: DeviceCapability): String = when (capability) {
    DeviceCapability.NETWORK_READ -> "网络读取"
    DeviceCapability.NETWORK_WRITE -> "网络写入"
    DeviceCapability.FIRMWARE_READ -> "固件读取"
    DeviceCapability.RESTART -> "重启"
    DeviceCapability.ENCODE_READ -> "编码读取"
    DeviceCapability.ENCODE_WRITE -> "编码写入"
    DeviceCapability.OSD_READ -> "OSD 读取"
    DeviceCapability.OSD_WRITE -> "OSD 写入"
    DeviceCapability.MANUAL_RESULT_READ -> "人工结果读取"
    DeviceCapability.MANUAL_RESULT_WRITE -> "人工结果写入"
    DeviceCapability.MANUAL_TRIGGER -> "人工触发"
    DeviceCapability.LED_CONTROL -> "补光控制"
    DeviceCapability.WEB_FALLBACK -> "网页回退"
    DeviceCapability.WHITELIST_READ -> "白名单读取"
    DeviceCapability.WHITELIST_WRITE -> "白名单写入"
    DeviceCapability.BUS_PORT -> "私有 BUS 端口"
}

@Composable
private fun Spacer8() {
    androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
}

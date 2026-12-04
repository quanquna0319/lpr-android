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
import com.lpr.fieldconfig.domain.CapabilityState
import com.lpr.fieldconfig.domain.ConfigKind
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.NetworkConfig
import com.lpr.fieldconfig.domain.ValidationField
import com.lpr.fieldconfig.domain.ValidationResult
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.domain.combined
import com.lpr.fieldconfig.ui.components.DeviceStatusChip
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

private val networkDraftJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkScreen(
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

    var ip by remember(deviceId) { mutableStateOf("") }
    var netmask by remember(deviceId) { mutableStateOf("") }
    var gateway by remember(deviceId) { mutableStateOf("") }
    var dns by remember(deviceId) { mutableStateOf("") }
    var port by remember(deviceId) { mutableStateOf("80") }
    var deviceName by remember(deviceId) { mutableStateOf("") }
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
        configRepository.latest(deviceId, ConfigKind.NETWORK).collectLatest {
            draft = it
            draftLoaded = true
        }
    }
    LaunchedEffect(device, draftLoaded) {
        if (!formReady && device != null && draftLoaded) {
            val payload = draft?.payloadJson
            if (payload.isNullOrBlank()) {
                ip = device?.host.orEmpty()
                port = (device?.httpPort ?: 80).toString()
                deviceName = device?.name.orEmpty()
            } else {
                try {
                    val parsed = networkDraftJson.decodeFromString(NetworkConfig.serializer(), payload)
                    applyNetworkConfig(
                        parsed,
                        onIp = { ip = it },
                        onNetmask = { netmask = it },
                        onGateway = { gateway = it },
                        onDns = { dns = it },
                        onPort = { port = it },
                        onName = { deviceName = it },
                    )
                } catch (e: Exception) {
                    error = "本机网络草稿无法解析，未载入表单：" + (e.message ?: "JSON 格式错误")
                }
            }
            formReady = true
        }
    }

    val currentDevice = device
    val readCapability = currentDevice?.capabilities?.get(DeviceCapability.NETWORK_READ)
        ?: CapabilityState.UNKNOWN
    val writeCapability = currentDevice?.capabilities?.get(DeviceCapability.NETWORK_WRITE)
        ?: CapabilityState.UNKNOWN
    val issues = (validation as? ValidationResult.Invalid)?.issues.orEmpty()

    fun issueText(field: ValidationField): String? = issues
        .filter { it.field == field }
        .joinToString("；") { it.message }
        .ifBlank { null }

    fun buildConfig(): NetworkConfig? {
        val result = listOf(
            Validators.ipv4(ip),
            Validators.netmask(netmask),
            Validators.gatewaySameSubnet(ip, netmask, gateway),
            Validators.dns(dns),
            Validators.port(port),
        ).combined()
        validation = result
        if (result is ValidationResult.Invalid) {
            error = result.issues.joinToString("；") { it.message }
            return null
        }
        val parsedPort = port.trim().toInt()
        return NetworkConfig(
            ip = ip.trim(),
            netmask = netmask.trim(),
            gateway = gateway.trim(),
            dns = dns.trim(),
            httpPort = parsedPort,
            deviceName = deviceName.trim().ifBlank { null },
        )
    }

    fun saveDraft(config: NetworkConfig) {
        scope.launch {
            try {
                val payload = networkDraftJson.encodeToString(NetworkConfig.serializer(), config)
                configRepository.save(deviceId, ConfigKind.NETWORK, payload)
                error = null
                notice = "网络配置草稿已保存到本机；尚未写入设备。"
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
            error = "设备未确认网络读取能力，无法读取。可保存本机草稿或使用设备网页。"
            return
        }
        scope.launch {
            busy = true
            error = null
            notice = null
            try {
                val password = deviceRepository.password(target)
                val credentials = password?.let { VzCredentials(target.username.orEmpty(), it) }
                when (val result = httpClient.readNetwork(target, credentials)) {
                    is VzResult.Confirmed -> {
                        applyNetworkConfig(
                            result.value,
                            onIp = { ip = it },
                            onNetmask = { netmask = it },
                            onGateway = { gateway = it },
                            onDns = { dns = it },
                            onPort = { port = it },
                            onName = { deviceName = it.ifBlank { target.name.orEmpty() } },
                        )
                        validation = null
                        notice = "已从设备读取并确认网络参数。"
                    }
                    is VzResult.SentUnverified -> {
                        error = "设备已响应，但未返回可确认的网络参数；表单未被更新。"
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

    fun writeToDevice(config: NetworkConfig) {
        val target = currentDevice ?: return
        scope.launch {
            busy = true
            error = null
            notice = null
            var draftSaved = false
            try {
                val payload = networkDraftJson.encodeToString(NetworkConfig.serializer(), config)
                configRepository.save(deviceId, ConfigKind.NETWORK, payload)
                draftSaved = true
                notice = "本机草稿已保存，正在向设备写入网络参数……"
                val password = deviceRepository.password(target)
                val credentials = password?.let { VzCredentials(target.username.orEmpty(), it) }
                when (val result = httpClient.writeNetwork(target, config, credentials)) {
                    is VzResult.Confirmed -> {
                        applyNetworkConfig(
                            result.value,
                            onIp = { ip = it },
                            onNetmask = { netmask = it },
                            onGateway = { gateway = it },
                            onDns = { dns = it },
                            onPort = { port = it },
                            onName = { deviceName = it },
                        )
                        notice = "设备已确认网络参数更新。连接可能已变化；本机台账地址未自动修改。"
                    }
                    is VzResult.SentUnverified -> {
                        error = "请求已发送，但设备未确认写入结果；未视为成功。请使用新地址重新连接后读取核对。"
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
                title = { Text("网络参数") },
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
                        }
                    }
                    item {
                        InfoBanner("修改网络参数可能中断当前连接。请确保能够通过其他方式恢复设备地址。")
                    }
                    item {
                        CapabilityNote(
                            readState = readCapability,
                            writeState = writeCapability,
                        )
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
                        SectionHeader("网络参数")
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FormTextField(
                                value = ip,
                                onValueChange = { ip = it; validation = null },
                                label = "IP 地址",
                                supportingText = issueText(ValidationField.IPV4),
                                isError = issueText(ValidationField.IPV4) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = netmask,
                                onValueChange = { netmask = it; validation = null },
                                label = "子网掩码",
                                supportingText = issueText(ValidationField.NETMASK),
                                isError = issueText(ValidationField.NETMASK) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = gateway,
                                onValueChange = { gateway = it; validation = null },
                                label = "默认网关",
                                supportingText = issueText(ValidationField.GATEWAY),
                                isError = issueText(ValidationField.GATEWAY) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = dns,
                                onValueChange = { dns = it; validation = null },
                                label = "DNS（可留空）",
                                supportingText = issueText(ValidationField.DNS),
                                isError = issueText(ValidationField.DNS) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = port,
                                onValueChange = { port = it; validation = null },
                                label = "HTTP 端口",
                                supportingText = issueText(ValidationField.PORT),
                                isError = issueText(ValidationField.PORT) != null,
                                enabled = !busy,
                            )
                            FormTextField(
                                value = deviceName,
                                onValueChange = { deviceName = it },
                                label = "设备名称（仅草稿）",
                                supportingText = "名称随草稿保存；当前协议不负责下发名称。",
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
                                onClick = { buildConfig()?.let { saveDraft(it) } },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("保存草稿") }
                            OutlinedButton(
                                onClick = {
                                    val config = buildConfig()
                                    if (config != null) {
                                        if (writeCapability == CapabilityState.SUPPORTED) {
                                            showWriteDialog = true
                                        } else {
                                            error = if (writeCapability == CapabilityState.UNKNOWN) {
                                                "网络写入能力尚未确认，不能直接写入。请先保存草稿或使用设备网页。"
                                            } else {
                                                "设备不支持或未验证网络写入，不能直接写入。请保存草稿或使用设备网页。"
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
            title = { Text("写入网络参数？") },
            text = {
                Text("设备地址或端口可能立即变化，当前连接会中断。确认前请确保能够恢复访问；本机草稿会先保存。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWriteDialog = false
                        buildConfig()?.let { writeToDevice(it) }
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
private fun CapabilityNote(
    readState: CapabilityState,
    writeState: CapabilityState,
) {
    val text = when {
        readState == CapabilityState.UNSUPPORTED && writeState == CapabilityState.UNSUPPORTED ->
            "设备未确认网络读取和写入能力。本页仍可保存本机草稿，实际配置请使用设备网页。"
        readState == CapabilityState.UNSUPPORTED ->
            "设备未确认网络读取能力；写入能力：" + writeStateLabel(writeState) + "。"
        writeState != CapabilityState.SUPPORTED ->
            "读取能力：" + readStateLabel(readState) + "；写入能力：" + writeStateLabel(writeState) +
                "。未确认写入前只能保存本机草稿。"
        else -> "读取能力：" + readStateLabel(readState) + "；写入能力：" + writeStateLabel(writeState) +
            "。写入结果仍以设备响应为准。"
    }
    InfoBanner(text)
}

private fun readStateLabel(state: CapabilityState): String = when (state) {
    CapabilityState.SUPPORTED -> "已确认"
    CapabilityState.UNKNOWN -> "未确认"
    CapabilityState.UNSUPPORTED -> "不支持"
}

private fun writeStateLabel(state: CapabilityState): String = readStateLabel(state)

private fun applyNetworkConfig(
    config: NetworkConfig,
    onIp: (String) -> Unit,
    onNetmask: (String) -> Unit,
    onGateway: (String) -> Unit,
    onDns: (String) -> Unit,
    onPort: (String) -> Unit,
    onName: (String) -> Unit,
) {
    onIp(config.ip)
    onNetmask(config.netmask)
    onGateway(config.gateway)
    onDns(config.dns)
    onPort(config.httpPort.toString())
    onName(config.deviceName.orEmpty())
}

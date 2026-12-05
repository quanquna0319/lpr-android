package com.lpr.fieldconfig.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.net.BusPortProbe
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.data.repository.ValidationException
import com.lpr.fieldconfig.domain.DeviceStatus
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.ui.components.DeviceStatusChip
import com.lpr.fieldconfig.ui.components.HyperCard
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.FormTextField
import com.lpr.fieldconfig.ui.components.InlineError
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    repository: DeviceRepository,
    onOpenDevice: (Long) -> Unit,
    onOpenWeb: (Long) -> Unit,
    onOpenLanDiscovery: () -> Unit,
) {
    var devices by remember { mutableStateOf<List<Device>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Device?>(null) }
    var deleting by remember { mutableStateOf<Device?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(query) {
        repository.search(query).collectLatest { devices = it }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text("设备") },
                actions = {
                    IconButton(onClick = onOpenLanDiscovery) {
                        Icon(Icons.Outlined.WifiFind, contentDescription = "搜索局域网相机")
                    }
                    TextButton(onClick = { query = "" }) { Text("清除筛选") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = { FloatingActionButton(onClick = { showAdd = true }) { Icon(Icons.Outlined.Add, contentDescription = "添加设备") } },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                placeholder = { Text("按停车场、SN 检索设备") },
                singleLine = true,
            )
            error?.let { InlineError(it) { error = null } }
            if (devices.isEmpty()) {
                EmptyState(
                    title = if (query.isBlank()) "还没有设备" else "没有匹配设备",
                    body = if (query.isBlank()) "添加相机 IP 后即可读取网络参数、保存配置草稿或打开设备网页。" else "试试设备名称、停车场或序列号。",
                    action = if (query.isBlank()) ({
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { showAdd = true }) { Text("添加设备") }
                            TextButton(onClick = onOpenLanDiscovery) { Text("搜索局域网相机") }
                        }
                    }) else null,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    // 底部留出 FAB 高度：「添加设备」按钮会压住最后一条设备卡片的编辑/删除图标。
                    contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(devices, key = { it.id }) { device ->
                        DeviceRow(
                            device = device,
                            onClick = { onOpenDevice(device.id) },
                            onEdit = { editing = device },
                            onDelete = { deleting = device },
                            onWeb = { onOpenWeb(device.id) },
                        )
                    }
                }
            }
        }
    }

    if (showAdd || editing != null) {
        DeviceEditDialog(
            initial = editing,
            onDismiss = { showAdd = false; editing = null },
            onSave = { device, password ->
                scope.launch {
                    try {
                        repository.save(device, plaintextPassword = password)
                        showAdd = false; editing = null
                        snackbar.showSnackbar("设备已保存")
                    } catch (e: ValidationException) {
                        error = e.message
                    } catch (e: Exception) {
                        error = e.message ?: "保存失败"
                    }
                }
            },
        )
    }

    deleting?.let { device ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除设备？") },
            text = { Text("仅删除本机台账，不会修改相机。关联白名单会保留在本机并转为“仅本机”，已保存密码也会移除。") },
            confirmButton = { TextButton(onClick = { scope.launch { repository.delete(device); deleting = null } }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun DeviceRow(
    device: Device,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onWeb: () -> Unit,
) {
    HyperCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(device.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(listOf(device.parkingLot, device.serialNumber).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "未填写停车场/SN" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DeviceStatusChip(device.status)
            }
            Spacer(Modifier.height(8.dp))
            Text(device.host + ":" + device.httpPort + " · BUS " + device.busPort, style = MaterialTheme.typography.bodyMedium)
            device.firmwareVersion?.let { Text("固件 " + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = onWeb) { Icon(Icons.Outlined.Refresh, contentDescription = "打开设备网页") }
                IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, contentDescription = "编辑设备") }
                IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, contentDescription = "删除设备") }
                IconButton(onClick = onClick) { Icon(Icons.Outlined.ChevronRight, contentDescription = "打开设备详情") }
            }
        }
    }
}

@Composable
private fun DeviceEditDialog(
    initial: Device?,
    onDismiss: () -> Unit,
    onSave: (Device, String?) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var parkingLot by remember { mutableStateOf(initial?.parkingLot.orEmpty()) }
    var serial by remember { mutableStateOf(initial?.serialNumber.orEmpty()) }
    var host by remember { mutableStateOf(initial?.host.orEmpty()) }
    var port by remember { mutableStateOf((initial?.httpPort ?: 80).toString()) }
    var busPort by remember { mutableStateOf((initial?.busPort ?: 8131).toString()) }
    var username by remember { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var validation by remember { mutableStateOf<List<String>>(emptyList()) }
    // BUS 端口探测：只发 start_login 握手，不发送任何写命令。
    var busProbeRunning by remember { mutableStateOf(false) }
    var busProbeMessage by remember { mutableStateOf<String?>(null) }
    var busProbeFailed by remember { mutableStateOf(false) }
    val busProbe = remember { BusPortProbe() }
    val busProbeScope = rememberCoroutineScope()

    val save = {
        val issues = buildList {
            if (name.isBlank()) add("请输入设备名称")
            when (val ip = Validators.ipv4(host)) { is com.lpr.fieldconfig.domain.ValidationResult.Invalid -> addAll(ip.issues.map { it.message }); else -> {} }
            when (val p = Validators.port(port)) { is com.lpr.fieldconfig.domain.ValidationResult.Invalid -> addAll(p.issues.map { it.message }); else -> {} }
            when (val bp = Validators.port(busPort)) { is com.lpr.fieldconfig.domain.ValidationResult.Invalid -> addAll(bp.issues.map { it.message }); else -> {} }
        }
        validation = issues
        if (issues.isEmpty()) {
            onSave(
                (initial ?: Device(name = name, host = host)).copy(
                    name = name.trim(), parkingLot = parkingLot.trim(), serialNumber = serial.trim(), host = host.trim(), httpPort = port.toInt(), busPort = busPort.toInt(), username = username.ifBlank { null },
                ),
                password.ifBlank { null },
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加设备" else "编辑设备") },
        text = {
            // 8 个字段在 1080p 竖屏上超出 AlertDialog 高度，账号/密码框会被裁掉且无法滚动。
            // 限高 + 垂直滚动，保证小屏手机也能填完整。
            val maxFormHeight = (LocalConfiguration.current.screenHeightDp * 0.58f).dp
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxFormHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (validation.isNotEmpty()) InlineError(validation.joinToString("；"))
                FormTextField(name, { name = it }, "设备名称")
                FormTextField(parkingLot, { parkingLot = it }, "停车场（可选）")
                FormTextField(serial, { serial = it }, "序列号 SN（可选）")
                FormTextField(host, { host = it }, "设备 IP")
                FormTextField(port, { port = it }, "HTTP 端口")
                FormTextField(busPort, { busPort = it }, "私有 BUS 端口（默认 8131）")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            val targetHost = host.trim()
                            val hostIssue = Validators.ipv4(targetHost)
                            if (hostIssue is com.lpr.fieldconfig.domain.ValidationResult.Invalid) {
                                busProbeFailed = true
                                busProbeMessage = "探测前请先填写有效的设备 IP 地址"
                            } else {
                                busProbeScope.launch {
                                    busProbeRunning = true
                                    busProbeMessage = null
                                    busProbeFailed = false
                                    try {
                                        val report = busProbe.probe(
                                            host = targetHost,
                                            ports = busProbe.candidatePorts(busPort.toIntOrNull()),
                                        )
                                        val port = report.confirmedPort
                                        if (port != null) {
                                            busPort = port.toString()
                                            busProbeMessage = report.describe() + "已自动填入，保存后生效。"
                                        } else {
                                            busProbeFailed = true
                                            busProbeMessage = report.describe()
                                        }
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        busProbeFailed = true
                                        busProbeMessage = "探测失败：" + (e.message ?: "未知错误")
                                    } finally {
                                        busProbeRunning = false
                                    }
                                }
                            }
                        },
                        enabled = !busProbeRunning,
                    ) {
                        if (busProbeRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (busProbeRunning) "正在探测…" else "探测 BUS 端口")
                    }
                    Text(
                        "仅发握手，不改设备配置",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                busProbeMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (busProbeFailed) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
                FormTextField(username, { username = it }, "用户名（可选）")
                FormTextField(password, { password = it }, "密码（留空不修改）", secure = true)
                Text("密码使用 Android Keystore 加密保存；不会写入导出文件。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = save) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

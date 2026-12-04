package com.lpr.fieldconfig.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.R
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.WhitelistCsv
import com.lpr.fieldconfig.data.WhitelistEntry
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.data.repository.ValidationException
import com.lpr.fieldconfig.data.repository.WhitelistRepository
import com.lpr.fieldconfig.data.repository.WhitelistSyncService
import com.lpr.fieldconfig.data.net.VzResult
import com.lpr.fieldconfig.domain.CapabilityState
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.WhitelistSyncState
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.domain.ValidationResult
import com.lpr.fieldconfig.domain.WhitelistExpiry
import com.lpr.fieldconfig.domain.WhitelistExpiryStatus
import com.lpr.fieldconfig.ui.components.DropdownField
import com.lpr.fieldconfig.ui.components.HyperCard
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.FormTextField
import com.lpr.fieldconfig.ui.components.InlineError
import com.lpr.fieldconfig.ui.components.InfoBanner
import com.lpr.fieldconfig.ui.components.LoadingState
import com.lpr.fieldconfig.ui.components.StatusChip
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val WhitelistDateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val WhitelistFileStampFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
private const val MAX_CSV_IMPORT_BYTES = 5L * 1024 * 1024
private const val MAX_CSV_IMPORT_CHARS = 5 * 1024 * 1024

private class SizeLimitedInputStream(
    private val delegate: InputStream,
    private val maxBytes: Long,
) : InputStream() {
    private var bytesRead = 0L

    override fun read(): Int {
        val value = delegate.read()
        if (value >= 0) {
            bytesRead++
            if (bytesRead > maxBytes) throw IOException("CSV 文件超过 5 MiB，未导入")
        }
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val remaining = maxBytes - bytesRead
        val readLength = if (remaining <= 0L) 1 else minOf(length.toLong(), remaining + 1).toInt()
        val count = delegate.read(buffer, offset, readLength)
        if (count > 0) {
            bytesRead += count
            if (bytesRead > maxBytes) throw IOException("CSV 文件超过 5 MiB，未导入")
        }
        return count
    }

    override fun close() = delegate.close()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhitelistScreen(
    deviceRepository: DeviceRepository,
    whitelistRepository: WhitelistRepository,
    syncService: WhitelistSyncService,
    onOpenWeb: (Long) -> Unit,
) {
    var devices by remember { mutableStateOf<List<Device>>(emptyList()) }
    var allEntries by remember { mutableStateOf<List<WhitelistEntry>>(emptyList()) }
    var selectedDeviceId by remember { mutableStateOf<Long?>(null) }
    var query by remember { mutableStateOf("") }
    var entriesLoaded by remember { mutableStateOf(false) }
    var showEditor by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<WhitelistEntry?>(null) }
    var formDeviceId by remember { mutableStateOf<Long?>(null) }
    var dialogError by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<WhitelistEntry?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmRead by remember { mutableStateOf(false) }
    var confirmReplace by remember { mutableStateOf(false) }
    var writeTarget by remember { mutableStateOf<WhitelistEntry?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun capabilityBlockedReason(deviceId: Long?, capability: DeviceCapability): String? {
        val device = devices.firstOrNull { it.id == deviceId } ?: return "设备不存在"
        return if (device.capabilities[capability] == CapabilityState.UNSUPPORTED) {
            "当前设备不支持此白名单操作"
        } else {
            null
        }
    }

    fun writeCapabilityBlockedReason(deviceId: Long?): String? =
        capabilityBlockedReason(deviceId, DeviceCapability.WHITELIST_READ)
            ?: capabilityBlockedReason(deviceId, DeviceCapability.WHITELIST_WRITE)

    val selectedDevice = devices.firstOrNull { it.id == selectedDeviceId }
    val readBlockedReason = capabilityBlockedReason(selectedDeviceId, DeviceCapability.WHITELIST_READ)
    val writeBlockedReason = writeCapabilityBlockedReason(selectedDeviceId)
    val visibleEntries = allEntries.filter { entry ->
        (selectedDeviceId == null || entry.deviceId == selectedDeviceId) &&
            (query.isBlank() || entry.plate.contains(query.trim(), ignoreCase = true))
    }

    suspend fun runSync(success: String, block: suspend () -> VzResult<*>): Boolean {
        if (busy) return false
        busy = true
        error = null
        dialogError = null
        return try {
            when (val result = block()) {
                is VzResult.Confirmed -> {
                    snackbar.showSnackbar(success)
                    true
                }
                is VzResult.Failed -> {
                    val message = result.message.ifBlank { "同步失败" }
                    error = message
                    dialogError = message
                    false
                }
                is VzResult.SentUnverified -> {
                    val message = "设备未确认操作结果"
                    error = message
                    dialogError = message
                    false
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = "同步失败：" + (e.message ?: "未知错误")
            error = message
            dialogError = message
            false
        } finally {
            busy = false
        }
    }

    LaunchedEffect(deviceRepository) {
        deviceRepository.devices.collectLatest { devices = it }
    }

    LaunchedEffect(whitelistRepository) {
        whitelistRepository.entries.collectLatest {
            allEntries = it
            entriesLoaded = true
        }
    }

    LaunchedEffect(devices, selectedDeviceId) {
        if (selectedDeviceId != null && devices.none { it.id == selectedDeviceId }) {
            selectedDeviceId = null
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            busy = true
            error = null
            scope.launch {
                try {
                    val text = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val limitedInput = SizeLimitedInputStream(input, MAX_CSV_IMPORT_BYTES)
                            InputStreamReader(limitedInput, Charsets.UTF_8).use { reader ->
                                val buffer = CharArray(8192)
                                val text = StringBuilder()
                                var totalChars = 0
                                while (true) {
                                    val count = reader.read(buffer)
                                    if (count < 0) break
                                    totalChars += count
                                    // Keep decoded text bounded even for unusual encodings or malformed input.
                                    if (totalChars > MAX_CSV_IMPORT_CHARS) {
                                        throw IllegalArgumentException("CSV 文件超过 5 MiB，未导入")
                                    }
                                    text.append(buffer, 0, count)
                                }
                                text.toString()
                            }
                        } ?: throw IllegalStateException("无法读取所选文件")
                    }
                    val result = WhitelistCsv.import(text)
                    val imported = result.rows.map { it.copy(deviceId = selectedDeviceId) }
                    if (imported.isNotEmpty()) whitelistRepository.saveAll(imported)
                    val message = buildString {
                        append("已导入 ")
                        append(imported.size)
                        append(" 条白名单")
                        if (result.errors.isNotEmpty()) {
                            append("，")
                            append(result.errors.size)
                            append(" 行未导入")
                            val first = result.errors.first()
                            append("：第 ")
                            append(first.rowNumber)
                            append(" 行 ")
                            append(first.message)
                        }
                    }
                    snackbar.showSnackbar(message)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ValidationException) {
                    error = e.message
                } catch (e: Exception) {
                    error = e.message ?: "导入失败"
                } finally {
                    busy = false
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val bytes = pendingExportBytes
        pendingExportBytes = null
        if (uri != null && bytes != null && !busy) {
            busy = true
            error = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: throw IllegalStateException("无法写入所选文件")
                    }
                    snackbar.showSnackbar("CSV 已导出")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: "导出失败"
                } finally {
                    busy = false
                }
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text("白名单") },
                actions = {
                    IconButton(onClick = { importLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "application/csv")) }, enabled = !busy) {
                        Icon(Icons.Outlined.FileUpload, contentDescription = "导入 CSV")
                    }
                    IconButton(
                        onClick = {
                            if (visibleEntries.isEmpty()) {
                                scope.launch { snackbar.showSnackbar("当前没有可导出的白名单") }
                            } else {
                                try {
                                    pendingExportBytes = WhitelistCsv.export(visibleEntries)
                                    exportLauncher.launch("白名单_" + LocalDate.now().format(WhitelistFileStampFormatter) + ".csv")
                                } catch (e: Exception) {
                                    error = e.message ?: "导出失败"
                                }
                            }
                        },
                        enabled = !busy,
                    ) {
                        Icon(Icons.Outlined.FileDownload, contentDescription = "导出 CSV")
                    }
                    selectedDevice?.let { device ->
                        IconButton(onClick = { onOpenWeb(device.id) }, enabled = !busy) {
                            Icon(Icons.Outlined.OpenInNew, contentDescription = "打开所选设备网页")
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (!busy) {
                        editingEntry = null
                        formDeviceId = selectedDeviceId
                        dialogError = null
                        showEditor = true
                    }
                },
                modifier = Modifier.alpha(if (busy) 0.5f else 1f),
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("新增白名单") },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (busy) {
                OutlinedTextField(
                    value = selectedDevice?.name ?: "全部设备（含本机记录）",
                    onValueChange = {},
                    readOnly = true,
                    enabled = false,
                    label = { Text("当前设备") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            } else {
                DropdownField(
                    value = selectedDeviceId,
                    options = listOf<Long?>(null) + devices.map { it.id },
                    optionLabel = { id ->
                        if (id == null) "全部设备（含本机记录）" else devices.firstOrNull { it.id == id }?.name ?: "设备 $id"
                    },
                    onValueChange = { selectedDeviceId = it },
                    label = "当前设备",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                placeholder = { Text("搜索车牌号") },
                singleLine = true,
            )
            InfoBanner(
                message = if (selectedDevice == null) {
                    "白名单编辑保存在本机。选择设备后可读取相机白名单或执行同步。"
                } else {
                    "本机编辑不会自动修改相机。写入前会先读取设备列表，成功后必须回读一致才标记为已同步。"
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            if (selectedDevice != null && (selectedDevice.username.isNullOrBlank() || selectedDevice.passwordCiphertext == null)) {
                InfoBanner(
                    message = "此设备尚未保存完整的用户名和密码，请先在设备编辑中补充。",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { confirmRead = true; dialogError = null },
                    enabled = selectedDevice != null && readBlockedReason == null && !busy,
                ) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text("从相机读取")
                }
                OutlinedButton(
                    onClick = { confirmReplace = true; dialogError = null },
                    enabled = selectedDevice != null && writeBlockedReason == null && !busy,
                ) {
                    Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text("完整替换相机")
                }
            }
            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (entriesLoaded) visibleEntries.size.toString() + " 条白名单" else "正在读取白名单",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val expiredCount = visibleEntries.count { WhitelistExpiry.isExpired(it.expiresAt) }
                    if (entriesLoaded && expiredCount > 0) {
                        Text(
                            text = "· 已过期 " + expiredCount + " 条",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                if (query.isNotBlank()) {
                    TextButton(onClick = { query = "" }, enabled = !busy) { Text("清除筛选") }
                }
            }
            error?.let {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    SyncErrorCard(rawMessage = it, onRetry = { error = null })
                }
            }
            when {
                !entriesLoaded -> LoadingState()
                visibleEntries.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth()) {
                    EmptyState(
                        title = if (query.isBlank()) "还没有白名单" else "没有匹配的车牌",
                        body = if (query.isBlank()) "新增车牌，或导入白名单 CSV。新记录只保存在本机。" else "请调整车牌搜索词后重试。",
                        icon = Icons.Outlined.Search,
                        action = {
                            TextButton(onClick = {
                                editingEntry = null
                                formDeviceId = selectedDeviceId
                                dialogError = null
                                showEditor = true
                            }, enabled = !busy) { Text("新增白名单") }
                        },
                        modifier = Modifier.fillMaxSize(),
                        fill = true,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.weight(1f),
                    // 底部留出 FAB 高度：否则「新增」浮动按钮会压住最后一条卡片，
                    // 真机/模拟器上最后一条的写入与删除图标点不到。
                    contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(visibleEntries, key = { it.id }) { entry ->
                        val writeBlocked = entry.deviceId?.let {
                            writeCapabilityBlockedReason(it) != null
                        } ?: true
                        WhitelistRow(
                            entry = entry,
                            deviceName = if (selectedDeviceId == null) devices.firstOrNull { it.id == entry.deviceId }?.name else null,
                            canEdit = !busy,
                            canWrite = !busy && writeBlocked.not(),
                            onEdit = {
                                editingEntry = entry
                                formDeviceId = entry.deviceId
                                dialogError = null
                                showEditor = true
                            },
                            onDelete = { deleteTarget = entry; dialogError = null },
                            onWrite = { writeTarget = entry; dialogError = null },
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        WhitelistEntryDialog(
            entry = editingEntry,
            deviceId = formDeviceId,
            deviceLabel = devices.firstOrNull { it.id == formDeviceId }?.name,
            error = dialogError,
            busy = busy,
            onDismiss = { if (!busy) { showEditor = false; dialogError = null } },
            onSave = { updated ->
                if (!busy) {
                    busy = true
                    dialogError = null
                    scope.launch {
                        try {
                            whitelistRepository.save(updated)
                            showEditor = false
                            snackbar.showSnackbar(if (editingEntry == null) "白名单已新增" else "白名单已更新")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: ValidationException) {
                            dialogError = e.message
                        } catch (e: Exception) {
                            dialogError = e.message ?: "保存失败"
                        } finally {
                            busy = false
                        }
                    }
                }
            },
        )
    }

    if (confirmRead) {
        selectedDevice?.let { device ->
            AlertDialog(
                onDismissRequest = { if (!busy) confirmRead = false },
                title = { Text("从相机读取白名单？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("将用相机中的完整列表更新“${device.name}”的本机白名单。尚未写入相机的本机修改会被覆盖。")
                        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        dialogError?.let { SyncErrorCard(rawMessage = it) }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (!busy) {
                                dialogError = null
                                val blocked = capabilityBlockedReason(device.id, DeviceCapability.WHITELIST_READ)
                                if (blocked != null) {
                                    dialogError = blocked
                                } else {
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        if (runSync("已从相机读取并更新本机列表") { syncService.readCamera(device.id) }) {
                                            confirmRead = false
                                        }
                                    }
                                }
                            }
                        },
                        enabled = !busy,
                    ) { Text(if (busy) "正在读取…" else "读取并覆盖本机") }
                },
                dismissButton = { TextButton(onClick = { confirmRead = false }, enabled = !busy) { Text("取消") } },
            )
        }
    }

    if (confirmReplace) {
        selectedDevice?.let { device ->
            val localCount = allEntries.count { it.deviceId == device.id }
            AlertDialog(
                onDismissRequest = { if (!busy) confirmReplace = false },
                title = { Text("完整替换相机白名单？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("将把“${device.name}”的 $localCount 条本机白名单写入相机，并删除相机中不在本机列表里的车牌。写入后会回读验证；此操作不可仅靠取消本机记录来撤销。")
                        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        dialogError?.let { SyncErrorCard(rawMessage = it) }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (!busy) {
                                dialogError = null
                                val blocked = writeCapabilityBlockedReason(device.id)
                                if (blocked != null) {
                                    dialogError = blocked
                                } else {
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        if (runSync("相机白名单已完整替换并回读确认") { syncService.writeAll(device.id) }) {
                                            confirmReplace = false
                                        }
                                    }
                                }
                            }
                        },
                        enabled = !busy,
                    ) { Text(if (busy) "正在替换…" else "确认完整替换") }
                },
                dismissButton = { TextButton(onClick = { confirmReplace = false }, enabled = !busy) { Text("取消") } },
            )
        }
    }

    writeTarget?.let { target ->
        val deviceId = target.deviceId
        AlertDialog(
            onDismissRequest = { if (!busy) writeTarget = null },
            title = { Text("写入此车牌到相机？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("将先读取相机当前列表，合并车牌 ${target.plate} 后完整回写并验证。其他相机车牌会保留。")
                    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    dialogError?.let { SyncErrorCard(rawMessage = it) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!busy) {
                            dialogError = null
                            val targetDeviceId = deviceId
                            val blocked = if (targetDeviceId == null) {
                                "白名单记录未关联设备"
                            } else {
                                writeCapabilityBlockedReason(targetDeviceId)
                            }
                            if (blocked != null) {
                                dialogError = blocked
                            } else if (targetDeviceId != null) {
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    if (runSync("车牌 ${target.plate} 已写入相机并回读确认") {
                                        syncService.writeEntry(targetDeviceId, target.id)
                                    }) {
                                        writeTarget = null
                                    }
                                }
                            }
                        }
                    },
                    enabled = !busy,
                ) { Text(if (busy) "正在写入…" else "写入并验证") }
            },
            dismissButton = { TextButton(onClick = { writeTarget = null }, enabled = !busy) { Text("取消") } },
        )
    }

    deleteTarget?.let { target ->
        val deviceId = target.deviceId
        AlertDialog(
            onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text("删除白名单？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (deviceId == null) {
                            "将删除车牌 " + target.plate + " 的本机白名单记录。"
                        } else {
                            "可只删除本机记录，或仅从相机删除。仅删除相机会先发送请求并回读确认，成功后本机记录保留并标记为待写入相机。"
                        },
                    )
                    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    dialogError?.let { SyncErrorCard(rawMessage = it) }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            if (!busy) {
                                busy = true
                                dialogError = null
                                error = null
                                scope.launch {
                                    try {
                                        whitelistRepository.delete(target)
                                        deleteTarget = null
                                        snackbar.showSnackbar("已删除本机白名单")
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        val message = "删除失败：" + (e.message ?: "未知错误")
                                        error = message
                                        dialogError = message
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        enabled = !busy,
                    ) { Text(if (busy) "正在删除…" else "仅删除本机") }
                    if (deviceId != null) {
                        TextButton(
                            onClick = {
                                if (!busy) {
                                    dialogError = null
                                    val blocked = writeCapabilityBlockedReason(deviceId)
                                    if (blocked != null) {
                                        dialogError = blocked
                                    } else {
                                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            if (runSync("车牌 " + target.plate + " 已从相机删除并回读确认，本机记录已保留") {
                                                syncService.deleteOnCamera(deviceId, target.plate)
                                            }) {
                                                deleteTarget = null
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = !busy,
                        ) { Text(if (busy) "正在删除…" else "仅删除相机") }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }, enabled = !busy) { Text("取消") } },
        )
    }
}

@Composable
private fun WhitelistRow(
    entry: WhitelistEntry,
    deviceName: String?,
    canEdit: Boolean,
    canWrite: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onWrite: () -> Unit,
) {
    val expiryStatus = WhitelistExpiry.status(entry.expiresAt)
    val expired = expiryStatus == WhitelistExpiryStatus.EXPIRED
    HyperCard(
        onClick = onEdit,
        enabled = canEdit,
        modifier = Modifier.fillMaxWidth(),
        fill = if (expired) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        entry.plate,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (entry.enabled) "已启用" else "已停用",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (entry.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ExpiryStatusLine(entry = entry, status = expiryStatus)
                if (entry.useTimeRange) {
                    Text("允许时段：" + entry.timeStart + "–" + entry.timeEnd, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    text = "报警：" + (if (entry.alarm) "开启" else "关闭") +
                        (if (entry.vehicleCode.isBlank()) "" else "　车辆代码（仅本机）：" + entry.vehicleCode),
                    style = MaterialTheme.typography.bodySmall,
                )
                deviceName?.let { Text("设备：" + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (entry.remark.isNotBlank()) {
                    Text("备注：" + entry.remark, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    text = when (entry.syncState) {
                        WhitelistSyncState.LOCAL -> "仅本机"
                        WhitelistSyncState.PENDING -> "待写入相机"
                        WhitelistSyncState.SYNCED -> "已与相机同步"
                        WhitelistSyncState.FAILED -> "同步失败"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = when (entry.syncState) {
                        WhitelistSyncState.SYNCED -> MaterialTheme.colorScheme.primary
                        WhitelistSyncState.FAILED -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            if (entry.deviceId != null) {
                IconButton(onClick = onWrite, enabled = canWrite) {
                    Icon(Icons.Outlined.CloudUpload, contentDescription = "写入相机", tint = MaterialTheme.colorScheme.primary)
                }
            }
            IconButton(onClick = onDelete, enabled = canEdit) {
                Icon(Icons.Outlined.Delete, contentDescription = "删除白名单", tint = MaterialTheme.colorScheme.error)
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = "编辑白名单", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 列表行有效期状态：长期有效 / 有效（还剩 N 天）/ 即将到期（琥珀）/ 已过期（红），颜色口径与主题信号色一致。 */
@Composable
private fun ExpiryStatusLine(entry: WhitelistEntry, status: WhitelistExpiryStatus) {
    val colors = MaterialTheme.colorScheme
    when (status) {
        WhitelistExpiryStatus.PERMANENT -> StatusChip(
            text = "长期有效",
            container = colors.secondaryContainer,
            content = colors.onSecondaryContainer,
        )
        WhitelistExpiryStatus.VALID -> {
            val days = WhitelistExpiry.daysRemaining(entry.expiresAt!!)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                StatusChip(text = "有效 · 还剩 " + days + " 天", container = colors.primaryContainer, content = colors.onPrimaryContainer)
                Text(
                    text = "到期：" + formatWhitelistDate(entry.expiresAt!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        WhitelistExpiryStatus.EXPIRING_SOON -> {
            val days = WhitelistExpiry.daysRemaining(entry.expiresAt!!)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                StatusChip(
                    text = if (days <= 0L) "今天到期" else "即将到期 · 还剩 " + days + " 天",
                    container = colors.tertiaryContainer,
                    content = colors.onTertiaryContainer,
                )
                Text(
                    text = "到期：" + formatWhitelistDate(entry.expiresAt!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        WhitelistExpiryStatus.EXPIRED -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            StatusChip(text = "已过期", container = colors.errorContainer, content = colors.onErrorContainer)
            Text(
                text = "已于 " + formatWhitelistDate(entry.expiresAt!!) + " 到期，不再放行",
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
        }
    }
}

@Composable
private fun WhitelistEntryDialog(
    entry: WhitelistEntry?,
    deviceId: Long?,
    deviceLabel: String?,
    error: String?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (WhitelistEntry) -> Unit,
) {
    var plate by remember(entry?.id) { mutableStateOf(entry?.plate.orEmpty()) }
    var enabled by remember(entry?.id) { mutableStateOf(entry?.enabled ?: true) }
    var expiresAt by remember(entry?.id) {
        mutableStateOf(entry?.expiresAt?.let { formatWhitelistDate(it) }.orEmpty())
    }
    var neverExpires by remember(entry?.id) { mutableStateOf(entry?.expiresAt == null) }
    var sliderDays by remember(entry?.id) {
        mutableStateOf(WhitelistExpiry.sliderDaysForExpiry(entry?.expiresAt).toFloat())
    }
    var useTimeRange by remember(entry?.id) { mutableStateOf(entry?.useTimeRange ?: false) }
    var timeStart by remember(entry?.id) { mutableStateOf(entry?.timeStart ?: "00:00:00") }
    var timeEnd by remember(entry?.id) { mutableStateOf(entry?.timeEnd ?: "23:59:59") }
    var alarm by remember(entry?.id) { mutableStateOf(entry?.alarm ?: false) }
    var vehicleCode by remember(entry?.id) { mutableStateOf(entry?.vehicleCode.orEmpty()) }
    var remark by remember(entry?.id) { mutableStateOf(entry?.remark.orEmpty()) }
    var validation by remember(entry?.id) { mutableStateOf<List<String>>(emptyList()) }

    val save = {
        val effectiveExpiry = if (neverExpires) "" else expiresAt
        val issues = buildList {
            when (val plateResult = Validators.plate(plate)) {
                is ValidationResult.Invalid -> addAll(plateResult.issues.map { it.message })
                ValidationResult.Valid -> Unit
            }
            val parsedExpiry = if (effectiveExpiry.isBlank()) {
                null
            } else {
                try {
                    LocalDate.parse(effectiveExpiry.trim(), WhitelistDateFormatter)
                } catch (_: DateTimeParseException) {
                    add("过期日期格式应为 yyyy-MM-dd")
                    null
                }
            }
            if (useTimeRange) {
                when (val rangeResult = Validators.timeRange(timeStart, timeEnd)) {
                    is ValidationResult.Invalid -> addAll(rangeResult.issues.map { it.message })
                    ValidationResult.Valid -> Unit
                }
            }
        }
        validation = issues
        if (!busy && issues.isEmpty()) {
            val expiryMillis = if (effectiveExpiry.isBlank()) {
                null
            } else {
                LocalDate.parse(effectiveExpiry.trim(), WhitelistDateFormatter)
                    .atTime(LocalTime.MAX)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }
            val base = entry ?: WhitelistEntry(deviceId = deviceId, plate = "")
            onSave(
                base.copy(
                    plate = plate.trim().uppercase(Locale.ROOT),
                    enabled = enabled,
                    expiresAt = expiryMillis,
                    useTimeRange = useTimeRange,
                    timeStart = timeStart.trim(),
                    timeEnd = timeEnd.trim(),
                    alarm = alarm,
                    vehicleCode = vehicleCode.trim(),
                    remark = remark.trim(),
                ),
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entry == null) "新增白名单" else "编辑白名单") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (deviceId == null) "保存为未关联设备的本机白名单。" else "保存到本机并标记为待写入；不会自动修改相机。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                deviceLabel?.let { Text("关联设备：" + it, style = MaterialTheme.typography.bodySmall) }
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                error?.let { InlineError(it) }
                if (validation.isNotEmpty()) InlineError(validation.joinToString("；"))
                OutlinedTextField(
                    value = plate,
                    onValueChange = { plate = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("车牌号") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    enabled = !busy,
                )
                SwitchRow(label = "启用此白名单", checked = enabled, onCheckedChange = { enabled = it }, enabled = !busy)
                ExpiryPicker(
                    neverExpires = neverExpires,
                    sliderDays = sliderDays,
                    expiresAtText = expiresAt,
                    busy = busy,
                    onNeverExpiresChange = { checked ->
                        neverExpires = checked
                        if (!checked && expiresAt.isBlank()) {
                            expiresAt = formatWhitelistDate(WhitelistExpiry.expiryMillisForDays(sliderDays.roundToInt()))
                        }
                    },
                    onSliderDaysChange = { days ->
                        sliderDays = days
                        expiresAt = formatWhitelistDate(WhitelistExpiry.expiryMillisForDays(days.roundToInt()))
                    },
                    onExpiresAtTextChange = { text ->
                        expiresAt = text
                        // 手动改日期时滑杆跟随（超出 1–365 天范围时钳制显示，日期本身不改）。
                        try {
                            val parsed = LocalDate.parse(text.trim(), WhitelistDateFormatter)
                            val millis = parsed.atTime(LocalTime.MAX).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                            sliderDays = WhitelistExpiry.sliderDaysForExpiry(millis).toFloat()
                        } catch (_: DateTimeParseException) {
                            // 日期尚未输完整时不打扰滑杆。
                        }
                    },
                )
                SwitchRow(label = "启用时间段", checked = useTimeRange, onCheckedChange = { useTimeRange = it }, enabled = !busy)
                if (useTimeRange) {
                    FormTextField(timeStart, { timeStart = it }, "开始时间（HH:mm:ss）", enabled = !busy)
                    FormTextField(timeEnd, { timeEnd = it }, "结束时间（HH:mm:ss）", enabled = !busy)
                }
                SwitchRow(label = "报警", checked = alarm, onCheckedChange = { alarm = it }, enabled = !busy)
                FormTextField(vehicleCode, { vehicleCode = it }, "车辆代码（可选，仅本机）", enabled = !busy)
                FormTextField(remark, { remark = it }, "车牌备注（可选）", singleLine = false, enabled = !busy)
            }
        },
        confirmButton = { TextButton(onClick = save, enabled = !busy) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}

/**
 * 有效期选择：滑杆按天滑动选有效期，实时换算并显示到期日期；
 * 下方日期框保留手动精确输入，两者双向同步。关闭「长期有效」才显示滑杆。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpiryPicker(
    neverExpires: Boolean,
    sliderDays: Float,
    expiresAtText: String,
    busy: Boolean,
    onNeverExpiresChange: (Boolean) -> Unit,
    onSliderDaysChange: (Float) -> Unit,
    onExpiresAtTextChange: (String) -> Unit,
) {
    SwitchRow(
        label = "长期有效（不设到期时间）",
        checked = neverExpires,
        onCheckedChange = onNeverExpiresChange,
        enabled = !busy,
    )
    if (neverExpires) return
    val days = sliderDays.roundToInt()
    val previewMillis = WhitelistExpiry.expiryMillisForDays(days)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("有效期（滑动选择）", style = MaterialTheme.typography.labelLarge)
        Text(
            text = "有效期 " + days + " 天 · 到期 " + formatWhitelistDate(previewMillis) + "（当天 23:59 前有效）",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        val sliderHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        Slider(
            value = sliderDays,
            onValueChange = onSliderDaysChange,
            // skill 规范：Slider 拖拽结束触发 TextHandleMove 触觉反馈（功能与换算逻辑不变）。
            onValueChangeFinished = {
                sliderHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            },
            valueRange = WhitelistExpiry.MIN_SLIDER_DAYS.toFloat()..WhitelistExpiry.MAX_SLIDER_DAYS.toFloat(),
            steps = WhitelistExpiry.MAX_SLIDER_DAYS - WhitelistExpiry.MIN_SLIDER_DAYS - 1,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WhitelistExpiry.PRESET_DAYS.forEach { preset ->
                FilterChip(
                    selected = days == preset,
                    onClick = { onSliderDaysChange(preset.toFloat()) },
                    enabled = !busy,
                    label = { Text(preset.toString() + " 天") },
                )
            }
        }
        Text(
            text = "滑杆范围 1–365 天；更远的到期日可在下方日期框直接填写，滑杆会跟随显示（超出范围时钳制）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FormTextField(
            value = expiresAtText,
            onValueChange = onExpiresAtTextChange,
            label = "到期日期（yyyy-MM-dd）",
            enabled = !busy,
        )
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        val switchHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        Switch(
            checked = checked,
            // skill 规范：Switch 切换触发 LongPress 触觉反馈。
            onCheckedChange = { value ->
                switchHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                onCheckedChange(value)
            },
            enabled = enabled,
        )
    }
}

private fun formatWhitelistDate(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate().format(WhitelistDateFormatter)

private enum class SyncErrorKind(
    val labelRes: Int,
    val nextStepRes: Int,
) {
    CONNECTION(R.string.sync_error_kind_connection, R.string.sync_error_next_connection),
    READ_TIMEOUT(R.string.sync_error_kind_timeout, R.string.sync_error_next_timeout),
    PROTOCOL_REJECTED(R.string.sync_error_kind_protocol, R.string.sync_error_next_protocol),
    ENDPOINT_UNSUPPORTED(R.string.sync_error_kind_endpoint, R.string.sync_error_next_endpoint),
    UNKNOWN(R.string.sync_error_kind_unknown, R.string.sync_error_next_unknown),
}

private data class SyncChannelFailure(
    val channel: String,
    val kind: SyncErrorKind,
    val detail: String,
)

/**
 * 传输层会把各通道的原因拼成一条文本；这里拆成按通道的说明，原始文本始终保留，
 * 便于现场工程师原样回报。分类只用于首行摘要和可执行的下一步。
 */
private fun parseSyncFailure(raw: String): List<SyncChannelFailure> {
    val segments = raw.split('；', ';').map { it.trim() }.filter { it.isNotBlank() }
    if (segments.isEmpty()) return listOf(SyncChannelFailure("", classifySyncFailure(raw), raw))
    return segments.map { segment ->
        val separator = segment.indexOf(':').takeIf { it >= 0 } ?: segment.indexOf('：')
        val hasChannel = separator > 0
        val channel = if (hasChannel) segment.substring(0, separator).trim() else ""
        val detail = if (hasChannel) segment.substring(separator + 1).trim() else segment
        SyncChannelFailure(channel, classifySyncFailure(detail), detail)
    }
}

private fun classifySyncFailure(detail: String): SyncErrorKind {
    val text = detail.lowercase(Locale.ROOT)
    return when {
        text.contains("超时") || text.contains("timeout") || text.contains("read timed out") ->
            SyncErrorKind.READ_TIMEOUT
        text.contains("未启用") || text.contains("不支持") || text.contains("dbopr") ||
            text.contains("404") || text.contains("接口无响应") || text.contains("no such") ->
            SyncErrorKind.ENDPOINT_UNSUPPORTED
        text.contains("拒绝") || text.contains("响应与请求不一致") || text.contains("格式无法识别") ||
            text.contains("协议") || text.contains("rejected") || text.contains("denied") ->
            SyncErrorKind.PROTOCOL_REJECTED
        text.contains("无法连接") || text.contains("连接失败") || text.contains("网络") ||
            text.contains("端口") || text.contains("无法解析") || text.contains("unknownhost") ||
            text.contains("connectexception") -> SyncErrorKind.CONNECTION
        else -> SyncErrorKind.UNKNOWN
    }
}

@Composable
private fun SyncErrorCard(
    rawMessage: String,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val failures = remember(rawMessage) { parseSyncFailure(rawMessage) }
    val headlineKind = failures.first().kind
    var showRaw by remember(rawMessage) { mutableStateOf(false) }
    HyperCard(
        fill = MaterialTheme.colorScheme.errorContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    stringResource(R.string.whitelist_sync_error_headline),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                stringResource(headlineKind.labelRes) + "：" + stringResource(headlineKind.nextStepRes),
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
            )
            failures.forEach { failure ->
                val kindLabel = stringResource(failure.kind.labelRes)
                Text(
                    text = buildString {
                        if (failure.channel.isNotBlank()) append(failure.channel).append("：")
                        append(kindLabel)
                        if (failure.detail.isNotBlank()) append(" · ").append(failure.detail)
                    },
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = { showRaw = !showRaw }) {
                Text(stringResource(if (showRaw) R.string.sync_error_hide_raw else R.string.sync_error_show_raw))
            }
            if (showRaw) {
                Text(
                    stringResource(R.string.sync_error_raw_label) + "：" + rawMessage,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (onRetry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
    }
}

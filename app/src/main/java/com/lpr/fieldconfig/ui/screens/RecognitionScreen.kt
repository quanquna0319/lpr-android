package com.lpr.fieldconfig.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.PlateCsv
import com.lpr.fieldconfig.data.PlateRecord
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.data.repository.PlateRepository
import com.lpr.fieldconfig.data.repository.ValidationException
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.domain.ValidationResult
import com.lpr.fieldconfig.ui.components.DropdownField
import com.lpr.fieldconfig.ui.components.HyperCard
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.FormTextField
import com.lpr.fieldconfig.ui.components.InlineError
import com.lpr.fieldconfig.ui.components.LoadingState
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val RecordDateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private val RecordFileStampFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecognitionScreen(
    deviceRepository: DeviceRepository,
    plateRepository: PlateRepository,
    onOpenWeb: (Long) -> Unit,
    onAddRecord: (Long?) -> Unit,
    onOpenRecord: (Long) -> Unit,
) {
    var devices by remember { mutableStateOf<List<Device>>(emptyList()) }
    var records by remember { mutableStateOf<List<PlateRecord>>(emptyList()) }
    var selectedDeviceId by remember { mutableStateOf<Long?>(null) }
    var query by remember { mutableStateOf("") }
    var recordsLoaded by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var addDeviceId by remember { mutableStateOf<Long?>(null) }
    var dialogError by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val selectedDevice = devices.firstOrNull { it.id == selectedDeviceId }

    LaunchedEffect(deviceRepository) {
        deviceRepository.devices.collectLatest { devices = it }
    }

    LaunchedEffect(devices, selectedDeviceId) {
        if (selectedDeviceId != null && devices.none { it.id == selectedDeviceId }) {
            selectedDeviceId = null
        }
    }

    LaunchedEffect(plateRepository, selectedDeviceId, query) {
        recordsLoaded = false
        plateRepository.filter(selectedDeviceId, query).collectLatest {
            records = it
            recordsLoaded = true
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val text = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: throw IllegalStateException("无法读取所选文件")
                    }
                    val result = PlateCsv.import(text)
                    val imported = result.rows.map { it.copy(deviceId = selectedDeviceId) }
                    if (imported.isNotEmpty()) plateRepository.saveAll(imported)
                    val message = buildString {
                        append("已导入 ")
                        append(imported.size)
                        append(" 条记录")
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
                } catch (e: ValidationException) {
                    error = e.message
                } catch (e: Exception) {
                    error = e.message ?: "导入失败"
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val bytes = pendingExportBytes
        pendingExportBytes = null
        if (uri != null && bytes != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: throw IllegalStateException("无法写入所选文件")
                    }
                    snackbar.showSnackbar("CSV 已导出")
                } catch (e: Exception) {
                    error = e.message ?: "导出失败"
                }
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text("车牌识别") },
                actions = {
                    IconButton(onClick = { importLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "application/csv")) }) {
                        Icon(Icons.Outlined.FileUpload, contentDescription = "导入 CSV")
                    }
                    IconButton(
                        onClick = {
                            if (records.isEmpty()) {
                                scope.launch { snackbar.showSnackbar("当前没有可导出的记录") }
                            } else {
                                try {
                                    pendingExportBytes = PlateCsv.export(records)
                                    exportLauncher.launch("车牌记录_" + LocalDateTime.now().format(RecordFileStampFormatter) + ".csv")
                                } catch (e: Exception) {
                                    error = e.message ?: "导出失败"
                                }
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.FileDownload, contentDescription = "导出 CSV")
                    }
                    selectedDevice?.let { device ->
                        IconButton(onClick = { onOpenWeb(device.id) }) {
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
                    addDeviceId = selectedDeviceId
                    dialogError = null
                    showAdd = true
                },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("新增记录") },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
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
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                placeholder = { Text("搜索车牌号") },
                singleLine = true,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (recordsLoaded) records.size.toString() + " 条记录" else "正在读取记录",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (query.isNotBlank()) {
                    TextButton(onClick = { query = "" }) { Text("清除筛选") }
                }
            }
            error?.let {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    InlineError(message = it, onRetry = { error = null })
                }
            }
            when {
                !recordsLoaded -> LoadingState()
                records.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth()) {
                    EmptyState(
                        title = if (query.isBlank()) "还没有识别记录" else "没有匹配的车牌",
                        body = if (query.isBlank()) "可导入相机导出的 CSV，或在本机补录一条识别结果。" else "请调整车牌搜索词后重试。",
                        icon = Icons.Outlined.Search,
                        action = {
                            TextButton(onClick = { addDeviceId = selectedDeviceId; dialogError = null; showAdd = true }) {
                                Text("本机补录")
                            }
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
                    items(records, key = { it.id }) { record ->
                        PlateRecordRow(
                            record = record,
                            deviceName = if (selectedDeviceId == null) devices.firstOrNull { it.id == record.deviceId }?.name else null,
                            onClick = { onOpenRecord(record.id) },
                        )
                    }
                }
            }
        }
    }

    if (showAdd) {
        LocalRecordDialog(
            deviceId = addDeviceId,
            deviceLabel = devices.firstOrNull { it.id == addDeviceId }?.name,
            error = dialogError,
            onDismiss = { showAdd = false; dialogError = null },
            onSave = { record ->
                scope.launch {
                    dialogError = null
                    try {
                        val savedId = plateRepository.save(record)
                        showAdd = false
                        snackbar.showSnackbar("记录已保存到本机")
                        onAddRecord(savedId)
                    } catch (e: ValidationException) {
                        dialogError = e.message
                    } catch (e: Exception) {
                        dialogError = e.message ?: "保存失败"
                    }
                }
            },
        )
    }
}

@Composable
private fun PlateRecordRow(
    record: PlateRecord,
    deviceName: String?,
    onClick: () -> Unit,
) {
    HyperCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(record.plate, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(formatRecordTime(record.capturedAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    text = "颜色：" + record.plateColor.ifBlank { "未记录" } + "　触发：" + record.triggerType.ifBlank { "未记录" },
                    style = MaterialTheme.typography.bodySmall,
                )
                deviceName?.let { Text("设备：" + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (record.note.isNotBlank()) {
                    Text("备注：" + record.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = "打开记录详情", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LocalRecordDialog(
    deviceId: Long?,
    deviceLabel: String?,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (PlateRecord) -> Unit,
) {
    var plate by remember { mutableStateOf("") }
    var capturedAt by remember { mutableStateOf(LocalDateTime.now().format(RecordDateTimeFormatter)) }
    var color by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var validation by remember { mutableStateOf<List<String>>(emptyList()) }

    val save = {
        val issues = buildList {
            when (val plateResult = Validators.plate(plate)) {
                is ValidationResult.Invalid -> addAll(plateResult.issues.map { it.message })
                ValidationResult.Valid -> Unit
            }
            val parsed = try {
                LocalDateTime.parse(capturedAt.trim(), RecordDateTimeFormatter)
            } catch (_: DateTimeParseException) {
                null
            }
            if (parsed == null) add("识别时间格式应为 yyyy-MM-dd HH:mm:ss")
        }
        validation = issues
        if (issues.isEmpty()) {
            val parsedTime = LocalDateTime.parse(capturedAt.trim(), RecordDateTimeFormatter)
            onSave(
                PlateRecord(
                    deviceId = deviceId,
                    plate = plate.trim().uppercase(Locale.ROOT),
                    capturedAt = parsedTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                    plateColor = color.trim(),
                    triggerType = "手动补录",
                    note = note.trim(),
                ),
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("本机补录识别记录") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (deviceId == null) "保存为未关联设备的本机记录，不会写入相机。" else "保存到本机记录，不会写入相机。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                deviceLabel?.let { Text("关联设备：" + it, style = MaterialTheme.typography.bodySmall) }
                error?.let { InlineError(it) }
                if (validation.isNotEmpty()) InlineError(validation.joinToString("；"))
                OutlinedTextField(
                    value = plate,
                    onValueChange = { plate = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("车牌号") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                )
                FormTextField(capturedAt, { capturedAt = it }, "识别时间（yyyy-MM-dd HH:mm:ss）")
                FormTextField(color, { color = it }, "车牌颜色（可选）")
                FormTextField(note, { note = it }, "备注（可选）", singleLine = false)
            }
        },
        confirmButton = { TextButton(onClick = save) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun formatRecordTime(epochMillis: Long): String =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault()).format(RecordDateTimeFormatter)

package com.lpr.fieldconfig.ui.screens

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
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.OpenInNew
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.RuleDraft
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.data.repository.RuleRepository
import com.lpr.fieldconfig.data.repository.ValidationException
import com.lpr.fieldconfig.domain.RuleDirection
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.domain.ValidationResult
import com.lpr.fieldconfig.ui.components.DropdownField
import com.lpr.fieldconfig.ui.components.HyperCard
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.FormTextField
import com.lpr.fieldconfig.ui.components.InlineError
import com.lpr.fieldconfig.ui.components.InfoBanner
import com.lpr.fieldconfig.ui.components.LoadingState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(
    deviceRepository: DeviceRepository,
    ruleRepository: RuleRepository,
    onOpenWeb: (Long) -> Unit,
) {
    var devices by remember { mutableStateOf<List<Device>>(emptyList()) }
    var allRules by remember { mutableStateOf<List<RuleDraft>>(emptyList()) }
    var selectedDeviceId by remember { mutableStateOf<Long?>(null) }
    var rulesLoaded by remember { mutableStateOf(false) }
    var showEditor by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<RuleDraft?>(null) }
    var formDeviceId by remember { mutableStateOf<Long?>(null) }
    var dialogError by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<RuleDraft?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val selectedDevice = devices.firstOrNull { it.id == selectedDeviceId }
    val visibleRules = allRules.filter { selectedDeviceId == null || it.deviceId == selectedDeviceId }

    LaunchedEffect(deviceRepository) {
        deviceRepository.devices.collectLatest { devices = it }
    }

    LaunchedEffect(ruleRepository) {
        ruleRepository.rules.collectLatest {
            allRules = it
            rulesLoaded = true
        }
    }

    LaunchedEffect(devices, selectedDeviceId) {
        if (selectedDeviceId != null && devices.none { it.id == selectedDeviceId }) {
            selectedDeviceId = null
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text("识别规则") },
                actions = {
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
                    editingRule = null
                    formDeviceId = selectedDeviceId
                    dialogError = null
                    showEditor = true
                },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("新增规则") },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            DropdownField(
                value = selectedDeviceId,
                options = listOf<Long?>(null) + devices.map { it.id },
                optionLabel = { id ->
                    if (id == null) "全部设备（含本机草稿）" else devices.firstOrNull { it.id == id }?.name ?: "设备 $id"
                },
                onValueChange = { selectedDeviceId = it },
                label = "当前设备",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            InfoBanner(
                message = "规则草稿仅保存在本机，不会自动下发到相机。",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Text(
                text = if (rulesLoaded) visibleRules.size.toString() + " 条规则草稿" else "正在读取规则",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            error?.let {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    InlineError(message = it, onRetry = { error = null })
                }
            }
            when {
                !rulesLoaded -> LoadingState()
                visibleRules.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth()) {
                    EmptyState(
                        title = "还没有规则草稿",
                        body = "新增一条识别规则，先保存在本机核对参数。",
                        icon = Icons.Outlined.Add,
                        action = {
                            TextButton(onClick = {
                                editingRule = null
                                formDeviceId = selectedDeviceId
                                dialogError = null
                                showEditor = true
                            }) { Text("新增规则") }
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
                    items(visibleRules, key = { it.id }) { rule ->
                        RuleRow(
                            rule = rule,
                            deviceName = if (selectedDeviceId == null) devices.firstOrNull { it.id == rule.deviceId }?.name else null,
                            onEdit = {
                                editingRule = rule
                                formDeviceId = rule.deviceId
                                dialogError = null
                                showEditor = true
                            },
                            onDelete = { deleteTarget = rule },
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        RuleEditorDialog(
            rule = editingRule,
            deviceId = formDeviceId,
            deviceLabel = devices.firstOrNull { it.id == formDeviceId }?.name,
            error = dialogError,
            onDismiss = { showEditor = false; dialogError = null },
            onSave = { updated ->
                scope.launch {
                    dialogError = null
                    try {
                        ruleRepository.save(updated)
                        showEditor = false
                        snackbar.showSnackbar(if (editingRule == null) "规则草稿已新增" else "规则草稿已更新")
                    } catch (e: ValidationException) {
                        dialogError = e.message
                    } catch (e: Exception) {
                        dialogError = e.message ?: "保存失败"
                    }
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除规则草稿？") },
            text = { Text("将删除本机规则“" + target.name + "”。此操作不会修改相机。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            try {
                                ruleRepository.delete(target)
                                deleteTarget = null
                                snackbar.showSnackbar("规则草稿已删除")
                            } catch (e: ValidationException) {
                                error = e.message
                                deleteTarget = null
                            } catch (e: Exception) {
                                error = e.message ?: "删除失败"
                                deleteTarget = null
                            }
                        }
                    },
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun RuleRow(
    rule: RuleDraft,
    deviceName: String?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    HyperCard(
        onClick = onEdit,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(rule.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (rule.enabled) "已启用" else "已停用",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (rule.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "本机草稿",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                Text("车牌宽度：" + rule.minPlateWidth + "–" + rule.maxPlateWidth + " px", style = MaterialTheme.typography.bodySmall)
                Text("触发间隔：" + rule.triggerGapSeconds + " 秒", style = MaterialTheme.typography.bodySmall)
                Text("方向：" + rule.direction.label(), style = MaterialTheme.typography.bodySmall)
                deviceName?.let { Text("设备：" + it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = "删除规则草稿", tint = MaterialTheme.colorScheme.error)
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = "编辑规则草稿", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RuleEditorDialog(
    rule: RuleDraft?,
    deviceId: Long?,
    deviceLabel: String?,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (RuleDraft) -> Unit,
) {
    var name by remember(rule?.id) { mutableStateOf(rule?.name.orEmpty()) }
    var enabled by remember(rule?.id) { mutableStateOf(rule?.enabled ?: true) }
    var minWidth by remember(rule?.id) { mutableStateOf(rule?.minPlateWidth?.toString().orEmpty()) }
    var maxWidth by remember(rule?.id) { mutableStateOf(rule?.maxPlateWidth?.toString().orEmpty()) }
    var triggerGap by remember(rule?.id) { mutableStateOf(rule?.triggerGapSeconds?.toString().orEmpty()) }
    var direction by remember(rule?.id) { mutableStateOf(rule?.direction ?: RuleDirection.ANY) }
    var validation by remember(rule?.id) { mutableStateOf<List<String>>(emptyList()) }

    val save = {
        val issues = buildList {
            val minValue = minWidth.trim().toIntOrNull()
            val maxValue = maxWidth.trim().toIntOrNull()
            val gapValue = triggerGap.trim().toIntOrNull()
            if (minValue == null) add("最小宽度必须是整数")
            if (maxValue == null) add("最大宽度必须是整数")
            if (gapValue == null) add("触发间隔必须是整数")
            if (minValue != null && maxValue != null && gapValue != null) {
                when (val result = Validators.rule(name, minValue, maxValue, gapValue)) {
                    is ValidationResult.Invalid -> addAll(result.issues.map { it.message })
                    ValidationResult.Valid -> Unit
                }
            }
        }
        validation = issues
        if (issues.isEmpty()) {
            val base = rule ?: RuleDraft(
                deviceId = deviceId,
                name = "",
                minPlateWidth = 0,
                maxPlateWidth = 0,
                triggerGapSeconds = 0,
            )
            onSave(
                base.copy(
                    name = name.trim(),
                    enabled = enabled,
                    minPlateWidth = minWidth.trim().toInt(),
                    maxPlateWidth = maxWidth.trim().toInt(),
                    triggerGapSeconds = triggerGap.trim().toInt(),
                    direction = direction,
                ),
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (rule == null) "新增规则草稿" else "编辑规则草稿") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "仅保存到本机草稿，不会自动下发到相机。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                deviceLabel?.let { Text("关联设备：" + it, style = MaterialTheme.typography.bodySmall) }
                error?.let { InlineError(it) }
                if (validation.isNotEmpty()) InlineError(validation.joinToString("；"))
                FormTextField(name, { name = it }, "规则名称")
                SwitchRow(label = "启用规则", checked = enabled, onCheckedChange = { enabled = it })
                NumberField(minWidth, { minWidth = it }, "最小车牌宽度（px）")
                NumberField(maxWidth, { maxWidth = it }, "最大车牌宽度（px）")
                NumberField(triggerGap, { triggerGap = it }, "触发间隔（秒，0–255）")
                DropdownField(
                    value = direction,
                    options = listOf(RuleDirection.ANY, RuleDirection.FORWARD, RuleDirection.BACKWARD, RuleDirection.BOTH),
                    optionLabel = { it.label() },
                    onValueChange = { direction = it },
                    label = "识别方向",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = save) { Text("保存草稿") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { newValue -> if (newValue.all { it.isDigit() }) onValueChange(newValue) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun RuleDirection.label(): String = when (this) {
    RuleDirection.ANY -> "任意"
    RuleDirection.FORWARD -> "正向"
    RuleDirection.BACKWARD -> "反向"
    RuleDirection.BOTH -> "双向"
}

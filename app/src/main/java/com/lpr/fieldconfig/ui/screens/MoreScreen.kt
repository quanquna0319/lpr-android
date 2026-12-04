package com.lpr.fieldconfig.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.BuildConfig
import com.lpr.fieldconfig.data.AppSettings
import com.lpr.fieldconfig.data.SettingsRepository
import com.lpr.fieldconfig.data.ThemeMode
import com.lpr.fieldconfig.data.repository.DeviceRepository
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreScreen(
    deviceRepository: DeviceRepository,
    settingsRepository: SettingsRepository,
    onOpenImportExport: () -> Unit,
    onLoadDemo: suspend () -> Unit,
    onClearData: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val settings by settingsRepository.settings.collectAsState(initial = AppSettings())
    var confirmForget by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = { TopAppBar(title = { Text("更多") }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent)) },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("现场配置工具", style = MaterialTheme.typography.headlineSmall)
            Text(
                "用于登记车牌相机、读取已验证的参数、保存配置草稿，并打开设备原厂网页处理兼容型号。所有写入都以设备返回结果为准。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { message = "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）" }) { Text("关于") }
                Button(onClick = { message = "直接写入仅覆盖已验证接口；不确定的功能请使用设备网页。" }) { Text("使用说明") }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            HorizontalDivider()
            Text("导入 / 导出", style = MaterialTheme.typography.titleMedium)
            Text("导出或导入车牌记录、白名单和配置草稿。", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onOpenImportExport) { Text("打开文件中心") }
            HorizontalDivider()
            Text("外观", style = MaterialTheme.typography.titleMedium)
            Text("主题", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.themeMode == mode,
                        onClick = { scope.launch { settingsRepository.setThemeMode(mode) } },
                        label = { Text(themeLabel(mode)) },
                    )
                }
            }
            SettingsRow(
                title = "跟随壁纸取色",
                body = "Android 12 及以上可使用系统动态颜色；关闭后保持工业蓝主题。",
                checked = settings.dynamicColor,
                onCheckedChange = { enabled -> scope.launch { settingsRepository.setDynamicColor(enabled) } },
            )
            HorizontalDivider()
            Text("演示与维护", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { scope.launch { runCatching { onLoadDemo() }.onSuccess { message = "演示数据已载入" }.onFailure { message = "载入失败：" + (it.message ?: "未知错误") } } }) { Text("载入演示数据") }
                OutlinedButton(onClick = { confirmClear = true }) { Text("清除本地数据") }
            }
            Text(
                "演示数据会新增一台明确标注的示例设备，不会连接真实设备。清除本地数据会删除设备、记录、白名单、规则、草稿和已保存密码。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            Text("隐私与安全", style = MaterialTheme.typography.titleMedium)
            Text(
                "设备密码使用 Android Keystore 加密；应用备份已关闭，导出文件不包含密码。网络请求仅访问你填写的设备地址。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { confirmForget = true }) {
                Icon(Icons.Outlined.Delete, contentDescription = null)
                Text("清除全部密码", modifier = Modifier.padding(start = 8.dp))
            }
            Text(
                "注意：清除后会销毁本应用使用的 Keystore 密钥，设备台账仍保留。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            Text("能力与边界", style = MaterialTheme.typography.titleMedium)
            BoundaryRow("直接参数", "网络、编码、OSD 等仅在接口探测成功后显示为可用。")
            BoundaryRow("本地台账", "车牌记录、白名单、规则与草稿保存在本机，可导入/导出 CSV。")
            BoundaryRow("网页兜底", "设备发现、用户管理、存储、云平台、ETC、升级等使用原厂网页。")
            BoundaryRow("不执行 Windows DLL", "本应用是 Android 原生实现，不加载附件中的 Windows SDK。")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Lock, contentDescription = "安全")
                Icon(Icons.Outlined.Info, contentDescription = "说明")
            }
        }
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("清除全部设备密码？") },
            text = { Text("此操作不可撤销，不会删除设备台账或配置草稿。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        deviceRepository.forgetAllPasswords()
                        confirmForget = false
                        message = "全部设备密码已清除"
                    }
                }) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("取消") } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清除全部本地数据？") },
            text = { Text("设备台账、车牌记录、白名单、规则、配置草稿和已保存密码都将被删除。建议先导出备份。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        confirmClear = false
                        runCatching { onClearData() }
                            .onSuccess { message = "本地数据已清除" }
                            .onFailure { message = "清除失败：" + (it.message ?: "未知错误") }
                    }
                }) { Text("全部清除") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}

private fun themeLabel(mode: ThemeMode): String = when (mode) {
    ThemeMode.SYSTEM -> "跟随系统"
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
}

@Composable
private fun SettingsRow(
    title: String,
    body: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun BoundaryRow(title: String, body: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

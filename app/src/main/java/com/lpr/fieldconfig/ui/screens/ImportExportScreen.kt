package com.lpr.fieldconfig.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.data.CsvRowError
import com.lpr.fieldconfig.data.PlateCsv
import com.lpr.fieldconfig.data.WhitelistCsv
import com.lpr.fieldconfig.data.repository.ConfigRepository
import com.lpr.fieldconfig.data.repository.PlateRepository
import com.lpr.fieldconfig.data.repository.WhitelistRepository
import com.lpr.fieldconfig.domain.ConfigKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportExportScreen(
    plateRepository: PlateRepository,
    whitelistRepository: WhitelistRepository,
    configRepository: ConfigRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var pendingBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingName by remember { mutableStateOf("lpr-export") }
    var importKind by remember { mutableStateOf<ImportKind?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val bytes = pendingBytes
        if (uri != null && bytes != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: error("无法创建文件")
            }.onSuccess { message = "已导出 " + pendingName }.onFailure { message = "导出失败：" + it.message }
        }
        pendingBytes = null
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val kind = importKind
        if (uri != null && kind != null) {
            scope.launch {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error("无法读取文件")
                    when (kind) {
                        ImportKind.WHITELIST -> {
                            val result = WhitelistCsv.import(text)
                            if (result.errors.isNotEmpty()) error(formatErrors(result.errors))
                            whitelistRepository.saveAll(result.rows)
                            "已导入 " + result.rows.size + " 条白名单"
                        }
                        ImportKind.PLATES -> {
                            val result = PlateCsv.import(text)
                            if (result.errors.isNotEmpty()) error(formatErrors(result.errors))
                            plateRepository.saveAll(result.rows)
                            "已导入 " + result.rows.size + " 条车牌记录"
                        }
                        ImportKind.CONFIG -> "已导入 " + importConfigJson(text, configRepository) + " 条配置草稿"
                    }
                }.onSuccess { result: String -> message = result }.onFailure { message = "导入失败：" + (it.message ?: "未知错误") }
            }
        }
        importKind = null
    }

    fun export(name: String, bytes: ByteArray) {
        pendingName = name
        pendingBytes = bytes
        exportLauncher.launch(name)
    }

    fun chooseImport(kind: ImportKind, mimes: Array<String>) {
        importKind = kind
        importLauncher.launch(mimes)
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text("导入 / 导出") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("文件只通过系统文件选择器读写，不申请广泛存储权限。CSV 使用 UTF-8 BOM，便于 Excel 打开。")
            message?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
            Text("车牌记录", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { chooseImport(ImportKind.PLATES, arrayOf("text/csv", "text/comma-separated-values", "application/octet-stream")) }) { Text("导入 CSV") }
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            val rows = plateRepository.records.first()
                            export(timestampName("plate"), PlateCsv.export(rows))
                            "正在导出 " + rows.size + " 条记录"
                        }.onSuccess { message = it }.onFailure { message = "导出失败：" + it.message }
                    }
                }) { Text("导出 CSV") }
            }
            HorizontalDivider()
            Text("白名单", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { chooseImport(ImportKind.WHITELIST, arrayOf("text/csv", "text/comma-separated-values", "application/octet-stream")) }) { Text("导入 CSV") }
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            val rows = whitelistRepository.entries.first()
                            export(timestampName("whitelist"), WhitelistCsv.export(rows))
                            "正在导出 " + rows.size + " 条白名单"
                        }.onSuccess { message = it }.onFailure { message = "导出失败：" + it.message }
                    }
                }) { Text("导出 CSV") }
            }
            HorizontalDivider()
            Text("配置草稿", style = MaterialTheme.typography.titleMedium)
            Text("JSON 只包含参数草稿，不包含设备密码。可导出备份，也可重新导入本应用生成的格式。")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { chooseImport(ImportKind.CONFIG, arrayOf("application/json", "text/plain")) }) { Text("导入 JSON") }
                Button(onClick = {
                    scope.launch {
                        runCatching {
                            val drafts = configRepository.drafts.first()
                            export(timestampName("config").removeSuffix(".csv") + ".json", exportConfigJson(drafts))
                            "正在导出 " + drafts.size + " 条配置草稿"
                        }.onSuccess { message = it }.onFailure { message = "导出失败：" + it.message }
                    }
                }) { Text("导出 JSON") }
            }
        }
    }
}

private enum class ImportKind { WHITELIST, PLATES, CONFIG }

private fun timestampName(prefix: String): String =
    prefix + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date()) + ".csv"

private fun formatErrors(errors: List<CsvRowError>): String =
    errors.take(3).joinToString("；") { "第 " + it.rowNumber + " 行：" + it.message } +
        if (errors.size > 3) "；另有 " + (errors.size - 3) + " 处错误" else ""

private suspend fun importConfigJson(text: String, repository: com.lpr.fieldconfig.data.repository.ConfigRepository): Int {
    val root = Json.parseToJsonElement(text.removePrefix("\uFEFF"))
    val array = root as? kotlinx.serialization.json.JsonArray ?: error("配置 JSON 顶层必须是数组")
    val drafts = array.mapIndexed { index, element ->
        val obj = element as? kotlinx.serialization.json.JsonObject
            ?: error("第 " + (index + 1) + " 条配置必须是对象")
        val payload = obj["payloadJson"]?.jsonPrimitive?.content ?: error("第 " + (index + 1) + " 条缺少 payloadJson")
        Json.parseToJsonElement(payload) as? kotlinx.serialization.json.JsonObject
            ?: error("第 " + (index + 1) + " 条 payloadJson 必须是对象")
        val kind = ConfigKind.entries.firstOrNull { it.name == obj["kind"]?.jsonPrimitive?.content } ?: ConfigKind.OTHER
        val deviceId = obj["deviceId"]?.jsonPrimitive?.longOrNull
        com.lpr.fieldconfig.data.ConfigDraft(deviceId = deviceId, kind = kind, payloadJson = payload)
    }
    return repository.importAll(drafts)
}
private fun exportConfigJson(drafts: List<com.lpr.fieldconfig.data.ConfigDraft>): ByteArray {
    val array = buildJsonArray {
        drafts.forEach { draft ->
            add(buildJsonObject {
                put("deviceId", draft.deviceId)
                put("kind", draft.kind.name)
                put("payloadJson", draft.payloadJson)
                put("updatedAt", draft.updatedAt)
            })
        }
    }
    return array.toString().toByteArray(Charsets.UTF_8)
}

package com.lpr.fieldconfig.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.data.PlateRecord
import com.lpr.fieldconfig.data.WhitelistEntry
import com.lpr.fieldconfig.data.repository.PlateRepository
import com.lpr.fieldconfig.data.repository.WhitelistRepository
import com.lpr.fieldconfig.domain.WhitelistExpiry
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.LoadingState
import com.lpr.fieldconfig.ui.components.StatusChip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordDetailScreen(
    recordId: Long,
    repository: PlateRepository,
    whitelistRepository: WhitelistRepository? = null,
    onBack: () -> Unit,
) {
    var record by remember { mutableStateOf<PlateRecord?>(null) }
    var whitelistMatch by remember { mutableStateOf<WhitelistEntry?>(null) }
    var whitelistChecked by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(recordId) {
        record = repository.get(recordId)
        loaded = true
    }

    // 识别记录与本机白名单做一次命中判断：命中且启用未过期才算白名单车辆；
    // 命中但已过期/已停用也要如实提示，避免现场误判放行。
    LaunchedEffect(record, whitelistRepository) {
        val item = record
        whitelistMatch = if (item != null && whitelistRepository != null) {
            WhitelistExpiry.findEntry(whitelistRepository.entries.first(), item.plate)
        } else {
            null
        }
        whitelistChecked = item != null
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text("车牌记录") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") } },
            )
        },
    ) { padding ->
        if (!loaded) {
            LoadingState()
        } else if (record == null) {
            EmptyState(title = "记录不存在", body = "它可能已被删除。", fill = true)
        } else {
            val item = record!!
            Column(
                Modifier.fillMaxSize().padding(padding).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(item.plate, style = MaterialTheme.typography.displaySmall)
                if (whitelistChecked && whitelistRepository != null) {
                    WhitelistMatchBanner(entry = whitelistMatch, capturedAt = item.capturedAt)
                }
                DetailRow("采集时间", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(item.capturedAt)))
                DetailRow("车牌颜色", item.plateColor.ifBlank { "未记录" })
                DetailRow("车牌类型", item.plateType.ifBlank { "未记录" })
                DetailRow("触发方式", item.triggerType.ifBlank { "未记录" })
                DetailRow("方向", item.direction.orEmpty().ifBlank { "未记录" })
                item.confidence?.let { DetailRow("置信度", String.format(Locale.CHINA, "%.1f%%", it * 100)) }
                item.imageUri?.let { DetailRow("图片", it) }
                if (item.note.isNotBlank()) DetailRow("备注", item.note)
                Text("此记录保存在本机；远程历史查询请使用设备网页。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * 识别记录的白名单命中提示：以记录的采集时间为准判断，
 * 命中有效白名单显示绿色标识；命中但已过期/已停用明确说明原因；未命中则中性提示。
 */
@Composable
private fun WhitelistMatchBanner(entry: WhitelistEntry?, capturedAt: Long) {
    val colors = MaterialTheme.colorScheme
    when {
        entry == null -> StatusChip(
            text = "不在本机白名单中",
            container = colors.secondaryContainer,
            content = colors.onSecondaryContainer,
        )
        !entry.enabled -> StatusChip(
            text = "在白名单中，但已停用",
            container = colors.tertiaryContainer,
            content = colors.onTertiaryContainer,
        )
        WhitelistExpiry.isExpired(entry.expiresAt, capturedAt) -> StatusChip(
            text = "在白名单中，但识别时已过期",
            container = colors.errorContainer,
            content = colors.onErrorContainer,
        )
        else -> StatusChip(
            text = if (entry.expiresAt == null) {
                "白名单车辆 · 长期有效"
            } else {
                "白名单车辆 · " + WhitelistExpiry.daysRemaining(entry.expiresAt, capturedAt) + " 天后到期"
            },
            container = colors.primaryContainer,
            content = colors.onPrimaryContainer,
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

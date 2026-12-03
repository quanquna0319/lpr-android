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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.data.PlateRecord
import com.lpr.fieldconfig.data.repository.PlateRepository
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.LoadingState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordDetailScreen(
    recordId: Long,
    repository: PlateRepository,
    onBack: () -> Unit,
) {
    var record by remember { mutableStateOf<PlateRecord?>(null) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(recordId) {
        record = repository.get(recordId)
        loaded = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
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

@Composable
private fun DetailRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

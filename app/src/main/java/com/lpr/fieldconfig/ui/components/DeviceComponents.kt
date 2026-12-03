package com.lpr.fieldconfig.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.domain.DeviceStatus

@Composable
fun DeviceStatusChip(status: DeviceStatus, modifier: Modifier = Modifier) {
    val (label, container, content) = when (status) {
        DeviceStatus.ONLINE -> Triple("在线", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        DeviceStatus.OFFLINE -> Triple("离线", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        DeviceStatus.CHECKING -> Triple("检测中", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        DeviceStatus.ERROR -> Triple("异常", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        DeviceStatus.UNKNOWN -> Triple("未检测", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    StatusChip(label, container, content)
}

@Composable
fun DeviceSelector(
    devices: List<Device>,
    selectedId: Long?,
    onSelected: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text("当前设备", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            devices.forEach { device ->
                FilterChip(
                    selected = device.id == selectedId,
                    onClick = { onSelected(device.id) },
                    label = { Text(device.name, maxLines = 1) },
                )
            }
        }
    }
}

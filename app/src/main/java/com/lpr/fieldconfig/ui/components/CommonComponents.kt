package com.lpr.fieldconfig.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.ui.theme.hyperClickable
import com.lpr.fieldconfig.ui.theme.neumorphicConvex

/**
 * Hyper 凸起卡片（1.1.6）：新拟态双色浮雕阴影 + 玻璃描边/顶部高光的统一卡片表面，
 * 替代 M3 Card 的 elevation 阴影。可点击时走无涟漪缩放 + 触觉反馈（hyperClickable）。
 * fill 不传时用主题卡片底色；过期/错误等状态卡由调用方传入状态色。
 */
@Composable
fun HyperCard(
    modifier: Modifier = Modifier,
    fill: Color? = null,
    cornerRadius: Dp = 20.dp,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    // hyperClickable 必须在最外层：它的 graphicsLayer 缩放层要包住浮雕阴影与卡面，
    // 否则只有内容缩放、卡面不动。点击热区为整卡边界，不受链顺序影响。
    val pressModifier = if (onClick != null) {
        modifier.hyperClickable(enabled = enabled, onClick = onClick)
    } else {
        modifier
    }
    Box(modifier = pressModifier.neumorphicConvex(cornerRadius = cornerRadius, fill = fill), content = content)
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier = modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        trailing?.invoke()
    }
}

@Composable
fun EmptyState(title: String, body: String, icon: ImageVector = Icons.Outlined.CloudOff, action: @Composable (() -> Unit)? = null, modifier: Modifier = Modifier, fill: Boolean = false) {
    Column(modifier = modifier.fillMaxWidth().let { if (fill) it.fillMaxSize() else it }.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) { Spacer(Modifier.height(12.dp)); action() }
    }
}

@Composable
fun LoadingState(label: String = "正在加载") {
    Row(modifier = Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
        Spacer(Modifier.size(12.dp))
        Text(label)
    }
}

@Composable
fun InlineError(message: String, onRetry: (() -> Unit)? = null) {
    HyperCard(fill = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.size(10.dp))
            Text(message, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            if (onRetry != null) TextButton(onClick = onRetry) { Text("重试") }
        }
    }
}

@Composable
fun InfoBanner(message: String, modifier: Modifier = Modifier) {
    HyperCard(fill = MaterialTheme.colorScheme.secondaryContainer, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.size(10.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@Composable
fun StatusChip(text: String, container: androidx.compose.ui.graphics.Color, content: androidx.compose.ui.graphics.Color) {
    AssistChip(onClick = {}, enabled = false, label = { Text(text) }, colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(disabledContainerColor = container, disabledLabelColor = content))
}

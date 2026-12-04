package com.lpr.fieldconfig.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lpr.fieldconfig.R
import com.lpr.fieldconfig.data.discovery.DiscoveryConfidence
import com.lpr.fieldconfig.data.discovery.DiscoveredCamera
import com.lpr.fieldconfig.data.discovery.LanDiscoveryController
import com.lpr.fieldconfig.data.discovery.LanDiscoveryPhase
import com.lpr.fieldconfig.ui.components.DeviceStatusChip
import com.lpr.fieldconfig.ui.components.HyperCard
import com.lpr.fieldconfig.ui.components.EmptyState
import com.lpr.fieldconfig.ui.components.InfoBanner
import com.lpr.fieldconfig.ui.components.InlineError
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanDiscoveryScreen(
    discovery: LanDiscoveryController,
    onBack: () -> Unit,
) {
    val state by discovery.state.collectAsState()
    val context = LocalContext.current
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var adding by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    DisposableEffect(discovery) {
        onDispose { discovery.stop() }
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                title = { Text(stringResource(R.string.lan_discovery_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoBanner(stringResource(R.string.lan_discovery_notice))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { selected = emptySet(); discovery.start() },
                    enabled = state.phase != LanDiscoveryPhase.SCANNING,
                ) {
                    Text(stringResource(R.string.lan_discovery_start))
                }
                if (state.phase == LanDiscoveryPhase.SCANNING) {
                    OutlinedButton(onClick = { discovery.stop() }) {
                        Text(stringResource(R.string.lan_discovery_stop))
                    }
                }
            }

            if (state.phase == LanDiscoveryPhase.SCANNING) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                state.total?.let { total ->
                    Text(
                        stringResource(R.string.lan_discovery_progress, state.scanned, total, state.candidates.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            state.error?.let { InlineError(it) }
            state.warnings.forEach { warning ->
                Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (state.candidates.isEmpty()) {
                EmptyState(
                    title = if (state.phase == LanDiscoveryPhase.FINISHED) {
                        stringResource(R.string.lan_discovery_no_results)
                    } else {
                        stringResource(R.string.lan_discovery_empty)
                    },
                    body = if (state.phase == LanDiscoveryPhase.FINISHED) {
                        stringResource(R.string.lan_discovery_no_results_body)
                    } else {
                        stringResource(R.string.lan_discovery_empty_body)
                    },
                    action = { TextButton(onClick = onBack) { Text(stringResource(R.string.lan_discovery_manual_fallback)) } },
                    modifier = Modifier.weight(1f),
                    fill = true,
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.candidates, key = { it.key }) { camera ->
                        CandidateCard(
                            camera = camera,
                            checked = camera.key in selected,
                            onCheckedChange = { checked ->
                                selected = if (checked) selected + camera.key else selected - camera.key
                            },
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        val keys = state.candidates.map { it.key }.toSet()
                        selected = if (selected.size == keys.size) emptySet() else keys
                    },
                    enabled = state.candidates.isNotEmpty(),
                ) {
                    Text(
                        if (selected.size == state.candidates.size && state.candidates.isNotEmpty()) {
                            stringResource(R.string.lan_discovery_clear_selection)
                        } else {
                            stringResource(R.string.lan_discovery_select_all)
                        },
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = {
                        scope.launch {
                            adding = true
                            val result = discovery.addToInventory(selected)
                            snackbar.showSnackbar(
                                context.getString(R.string.lan_discovery_added, result.added, result.skipped),
                            )
                            selected = emptySet()
                            adding = false
                        }
                    },
                    enabled = selected.isNotEmpty() && !adding,
                ) {
                    Text(stringResource(R.string.lan_discovery_add_selected, selected.size))
                }
            }
        }
    }
}

@Composable
private fun CandidateCard(
    camera: DiscoveredCamera,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    HyperCard(modifier = Modifier.fillMaxWidth(), fill = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Checkbox(checked = checked, onCheckedChange = onCheckedChange)
            Column(Modifier.weight(1f)) {
                Text(
                    camera.name?.takeIf { it.isNotBlank() } ?: camera.host,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("${camera.host}:${camera.port} · BUS 8131", style = MaterialTheme.typography.bodyMedium)
                camera.firmware?.let { Text(stringResource(R.string.lan_discovery_firmware, it.text), style = MaterialTheme.typography.bodySmall) }
                camera.serial?.let { Text(stringResource(R.string.lan_discovery_serial, it), style = MaterialTheme.typography.bodySmall) }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip(
                        onClick = {},
                        enabled = false,
                        label = {
                            Text(
                                if (camera.confidence == DiscoveryConfidence.CONFIRMED) {
                                    stringResource(R.string.lan_discovery_source_http)
                                } else {
                                    stringResource(R.string.lan_discovery_source_udp)
                                },
                            )
                        },
                    )
                    DeviceStatusChip(
                        status = if (camera.confidence == DiscoveryConfidence.CONFIRMED) {
                            com.lpr.fieldconfig.domain.DeviceStatus.ONLINE
                        } else {
                            com.lpr.fieldconfig.domain.DeviceStatus.UNKNOWN
                        },
                    )
                }
            }
        }
    }
}

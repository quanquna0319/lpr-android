package com.lpr.fieldconfig.ui

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.lpr.fieldconfig.DeviceWebActivity
import com.lpr.fieldconfig.LprApplication
import com.lpr.fieldconfig.data.AppDatabase
import com.lpr.fieldconfig.data.DemoData
import com.lpr.fieldconfig.data.net.VzCredentials
import com.lpr.fieldconfig.data.net.VzHttpClient
import com.lpr.fieldconfig.data.net.VzResult
import com.lpr.fieldconfig.data.discovery.LanDiscoveryControllerImpl
import com.lpr.fieldconfig.ui.navigation.Routes
import com.lpr.fieldconfig.ui.screens.DeviceDetailScreen
import com.lpr.fieldconfig.ui.screens.ImportExportScreen
import com.lpr.fieldconfig.ui.screens.DevicesScreen
import com.lpr.fieldconfig.ui.screens.IoBasicScreen
import com.lpr.fieldconfig.ui.screens.LanDiscoveryScreen
import com.lpr.fieldconfig.ui.screens.ManualScreen
import com.lpr.fieldconfig.ui.screens.MoreScreen
import com.lpr.fieldconfig.ui.screens.NetworkScreen
import com.lpr.fieldconfig.ui.screens.OsdScreen
import com.lpr.fieldconfig.ui.screens.RecognitionScreen
import com.lpr.fieldconfig.ui.screens.RecordDetailScreen
import com.lpr.fieldconfig.ui.screens.RulesScreen
import com.lpr.fieldconfig.ui.screens.VideoScreen
import com.lpr.fieldconfig.ui.screens.WhitelistScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun LprApp() {
    val context = LocalContext.current
    val container = (context.applicationContext as LprApplication).container
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val httpClient = remember { VzHttpClient() }
    val discoveryController = remember(container) { LanDiscoveryControllerImpl(context, container.deviceRepository) }

    fun openWeb(deviceId: Long) {
        CoroutineScope(Dispatchers.IO).launch {
            val device = container.deviceRepository.get(deviceId) ?: return@launch
            context.startActivity(Intent(context, DeviceWebActivity::class.java).apply {
                putExtra(DeviceWebActivity.EXTRA_HOST, device.host)
                putExtra(DeviceWebActivity.EXTRA_PORT, device.httpPort)
            })
        }
    }

    val bottomRoutes = setOf(Routes.DEVICES, Routes.RECOGNITION, Routes.WHITELIST, Routes.RULES, Routes.MORE)

    Scaffold(
        // 透明脚手架：页面背景统一由 HyperMeshBackground 绘制（渐变 + Mesh 光斑）。
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        bottomBar = {
            if (currentRoute in bottomRoutes) {
                NavigationBar(
                    // 玻璃态底栏：半透明表面 + 无色调抬升，让 Mesh 光斑透出。
                    containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    tonalElevation = 0.dp,
                ) {
                    BottomItem(navController, currentRoute, Routes.DEVICES, "设备", Icons.Outlined.Devices)
                    BottomItem(navController, currentRoute, Routes.RECOGNITION, "识别", Icons.Outlined.Visibility)
                    BottomItem(navController, currentRoute, Routes.WHITELIST, "白名单", Icons.Outlined.VerifiedUser)
                    BottomItem(navController, currentRoute, Routes.RULES, "规则", Icons.Outlined.Rule)
                    BottomItem(navController, currentRoute, Routes.MORE, "设置", Icons.Outlined.Settings)
                }
            }
        },
    ) { padding ->
        // 背景层全屏铺满（含状态栏/导航栏区域），内容层再套 Scaffold 内边距，
        // 避免状态栏下方露出窗口背景白条、与应用背景割裂。
        Box(modifier = Modifier.fillMaxSize()) {
            com.lpr.fieldconfig.ui.theme.HyperMeshBackground()
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            NavHost(
                navController = navController,
                startDestination = Routes.DEVICES,
                modifier = Modifier.fillMaxSize(),
            ) {
            composable(Routes.DEVICES) {
                DevicesScreen(
                    repository = container.deviceRepository,
                    onOpenDevice = { id -> navController.navigate(Routes.deviceDetail(id.toString())) },
                    onOpenWeb = ::openWeb,
                    onOpenLanDiscovery = { navController.navigate(Routes.LAN_DISCOVERY) },
                )
            }
            composable(Routes.LAN_DISCOVERY) {
                LanDiscoveryScreen(
                    discovery = discoveryController,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.RECOGNITION) {
                RecognitionScreen(
                    deviceRepository = container.deviceRepository,
                    plateRepository = container.plateRepository,
                    onOpenWeb = ::openWeb,
                    onAddRecord = { id -> navController.navigate(Routes.recordDetail(id.toString())) },
                    onOpenRecord = { id -> navController.navigate(Routes.recordDetail(id.toString())) },
                )
            }
            composable(Routes.WHITELIST) {
                WhitelistScreen(
                    deviceRepository = container.deviceRepository,
                    whitelistRepository = container.whitelistRepository,
                    syncService = container.whitelistSyncService,
                    onOpenWeb = ::openWeb,
                )
            }
            composable(Routes.RULES) {
                RulesScreen(
                    deviceRepository = container.deviceRepository,
                    ruleRepository = container.ruleRepository,
                    onOpenWeb = ::openWeb,
                )
            }
            composable(Routes.MORE) {
                MoreScreen(
                    deviceRepository = container.deviceRepository,
                    settingsRepository = container.settingsRepository,
                    onOpenImportExport = { navController.navigate(Routes.IMPORT_EXPORT) },
                    onLoadDemo = { DemoData.load(container.database) },
                    onClearData = {
                        container.deviceRepository.forgetAllPasswords()
                        AppDatabase.clearAllData(container.database)
                    },
                )
            }
            composable(Routes.IMPORT_EXPORT) {
                ImportExportScreen(
                    plateRepository = container.plateRepository,
                    whitelistRepository = container.whitelistRepository,
                    configRepository = container.configRepository,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.DEVICE_DETAIL) { entry ->
                val id = entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L
                DeviceDetailScreen(
                    deviceId = id,
                    deviceRepository = container.deviceRepository,
                    httpClient = httpClient,
                    onBack = { navController.popBackStack() },
                    onNetwork = { navController.navigate(Routes.network(id.toString())) },
                    onVideo = { navController.navigate(Routes.video(id.toString())) },
                    onOsd = { navController.navigate(Routes.osd(id.toString())) },
                    onIoBasic = { navController.navigate(Routes.io(id.toString())) },
                    onManual = { navController.navigate(Routes.manual(id.toString())) },
                    onOpenWeb = { openWeb(id) },
                    onRestart = {
                        val device = container.deviceRepository.get(id)
                        if (device == null) {
                            VzResult.Failed("设备不存在或已被删除")
                        } else {
                            val password = container.deviceRepository.password(device).orEmpty()
                            httpClient.restart(device, VzCredentials(device.username.orEmpty(), password))
                        }
                    },
                )
            }
            composable(Routes.NETWORK) { entry ->
                NetworkScreen(
                    deviceId = entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L,
                    deviceRepository = container.deviceRepository,
                    configRepository = container.configRepository,
                    httpClient = httpClient,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.VIDEO) { entry ->
                VideoScreen(
                    deviceId = entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L,
                    deviceRepository = container.deviceRepository,
                    configRepository = container.configRepository,
                    httpClient = httpClient,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.OSD) { entry ->
                val id = entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L
                OsdScreen(
                    deviceId = id,
                    deviceRepository = container.deviceRepository,
                    configRepository = container.configRepository,
                    httpClient = httpClient,
                    onBack = { navController.popBackStack() },
                    onOpenWeb = { openWeb(id) },
                )
            }
            composable(Routes.IO) { entry ->
                IoBasicScreen(
                    deviceId = entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L,
                    deviceRepository = container.deviceRepository,
                    configRepository = container.configRepository,
                    onBack = { navController.popBackStack() },
                    onOpenWeb = { openWeb(entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L) },
                )
            }
            composable(Routes.BASIC) { entry ->
                IoBasicScreen(
                    deviceId = entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L,
                    deviceRepository = container.deviceRepository,
                    configRepository = container.configRepository,
                    onBack = { navController.popBackStack() },
                    onOpenWeb = { openWeb(entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L) },
                )
            }
            composable(Routes.RECORD_DETAIL) { entry ->
                RecordDetailScreen(
                    recordId = entry.arguments?.getString("recordId")?.toLongOrNull() ?: 0L,
                    repository = container.plateRepository,
                    whitelistRepository = container.whitelistRepository,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(Routes.MANUAL) { entry ->
                ManualScreen(
                    deviceId = entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L,
                    deviceRepository = container.deviceRepository,
                    configRepository = container.configRepository,
                    httpClient = httpClient,
                    onBack = { navController.popBackStack() },
                    onOpenWeb = { openWeb(entry.arguments?.getString("deviceId")?.toLongOrNull() ?: 0L) },
                )
            }
            }
            }
        }
    }
}

@Composable
private fun RowScope.BottomItem(
    navController: androidx.navigation.NavHostController,
    currentRoute: String?,
    route: String,
    label: String,
    icon: ImageVector,
) {
    val navHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    NavigationBarItem(
        selected = currentRoute == route,
        onClick = {
            // skill 规范：导航切换携带 TextHandleMove 触觉反馈。
            navHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        },
        icon = { Icon(icon, contentDescription = null) },
        label = { Text(label) },
    )
}

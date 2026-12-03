package com.lpr.fieldconfig

import android.os.Bundle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.lpr.fieldconfig.data.AppSettings
import com.lpr.fieldconfig.data.ThemeMode
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import com.lpr.fieldconfig.ui.LprApp
import com.lpr.fieldconfig.ui.theme.LprConfigTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val settings by (application as LprApplication).container.settingsRepository.settings.collectAsState(initial = AppSettings())
            val dark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LprConfigTheme(darkTheme = dark, dynamicColor = settings.dynamicColor) {
                LprApp()
            }
        }
    }
}

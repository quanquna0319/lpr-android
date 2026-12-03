package com.lpr.fieldconfig

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.lpr.fieldconfig.ui.theme.LprConfigTheme

/** Native shell around the camera's existing web configuration, the compatibility fallback. */
class DeviceWebActivity : ComponentActivity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val host = intent.getStringExtra(EXTRA_HOST).orEmpty()
        val port = intent.getIntExtra(EXTRA_PORT, 80)
        if (host.isBlank()) {
            finish()
            return
        }
        val url = "http://$host:$port/"
        val initialUri = android.net.Uri.parse(url)
        fun effectivePort(uri: android.net.Uri): Int =
            if (uri.port >= 0) uri.port else if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
        fun isSameDeviceOrigin(next: android.net.Uri): Boolean =
            next.scheme.equals(initialUri.scheme, ignoreCase = true) &&
                next.host.equals(initialUri.host, ignoreCase = true) &&
                effectivePort(next) == effectivePort(initialUri)
        setContent {
            LprConfigTheme {
                DeviceWebPage(
                    url = url,
                    title = "设备网页 · $host",
                    isAllowedUrl = { isSameDeviceOrigin(it) },
                    onBack = { finish() },
                )
            }
        }
    }

    companion object {
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceWebPage(
    url: String,
    title: String,
    isAllowedUrl: (android.net.Uri) -> Boolean,
    onBack: () -> Unit,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") } },
                actions = { IconButton(onClick = { webView?.reload() }) { Icon(Icons.Outlined.Refresh, contentDescription = "刷新") } },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        webView = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val next = request?.url ?: return true
                                if (!next.scheme.equals("http", ignoreCase = true) &&
                                    !next.scheme.equals("https", ignoreCase = true)
                                ) return true
                                if (!isAllowedUrl(next)) {
                                    android.widget.Toast.makeText(
                                        view?.context,
                                        "已阻止离开当前设备地址的导航",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                    return true
                                }
                                return false
                            }

                            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                loading = false
                            }
                        }
                        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
                        loadUrl(url)
                    }
                },
            )
            if (loading) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier)
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

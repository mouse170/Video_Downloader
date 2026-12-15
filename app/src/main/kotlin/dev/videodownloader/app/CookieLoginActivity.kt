package dev.videodownloader.app

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.videodownloader.app.core.CookieStatus
import dev.videodownloader.app.ui.theme.VideoDownloaderTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class CookieLoginActivity : ComponentActivity() {

    private val cookieStore get() = (application as VideoDownloaderApp).container.cookieStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            VideoDownloaderTheme(dynamicColor = true) {
                val scope = rememberCoroutineScope()
                CookieLoginScreen(
                    onClose = { finish() },
                    onInspectLive = { cookieStore.inspectLiveWebViewCookies() },
                    onSave = {
                        scope.launch {
                            val saved = cookieStore.saveFromWebView()
                            if (saved.hasAnySession) {
                                val platforms = buildList {
                                    if (saved.hasInstagramSession) add("Instagram")
                                    if (saved.hasThreadsSession) add("Threads")
                                    if (saved.hasFacebookSession) add("Facebook")
                                }.joinToString("、")
                                Toast.makeText(
                                    this@CookieLoginActivity,
                                    "已成功儲存 $platforms 登入 Cookie（共 ${saved.totalCookieCount} 筆）",
                                    Toast.LENGTH_LONG
                                ).show()
                                finish()
                            } else {
                                Toast.makeText(
                                    this@CookieLoginActivity,
                                    "尚未偵測到登入憑證（缺少 sessionid），請先於網頁完成登入後再儲存",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CookieLoginScreen(
    onClose: () -> Unit,
    onInspectLive: () -> CookieStatus,
    onSave: () -> Unit
) {
    var selectedPlatform by remember { mutableStateOf("instagram") }
    var currentUrlText by remember { mutableStateOf("https://www.instagram.com/accounts/login/") }
    var loadErrorText by remember { mutableStateOf<String?>(null) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var liveStatus by remember { mutableStateOf(onInspectLive()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Poll CookieManager every 1.5s because Instagram/Threads are SPAs whose login may not trigger onPageFinished
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500L)
            runCatching { CookieManager.getInstance().flush() }
            liveStatus = onInspectLive()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("登入取得 Cookie") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, contentDescription = "關閉")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            loadErrorText = null
                            webViewRef?.reload()
                        }
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "重新整理")
                    }
                    TextButton(onClick = onSave) {
                        Text(if (liveStatus.hasAnySession) "儲存 Cookie ✓" else "儲存 Cookie")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = selectedPlatform == "instagram",
                    onClick = {
                        selectedPlatform = "instagram"
                        loadErrorText = null
                        val url = "https://www.instagram.com/accounts/login/"
                        currentUrlText = url
                        webViewRef?.loadUrl(url)
                    },
                    label = { Text("Instagram") }
                )
                FilterChip(
                    selected = selectedPlatform == "threads",
                    onClick = {
                        selectedPlatform = "threads"
                        loadErrorText = null
                        val url = "https://www.threads.com/login"
                        currentUrlText = url
                        webViewRef?.loadUrl(url)
                    },
                    label = { Text("Threads") }
                )
                FilterChip(
                    selected = selectedPlatform == "facebook",
                    onClick = {
                        selectedPlatform = "facebook"
                        loadErrorText = null
                        val url = "https://m.facebook.com/login/"
                        currentUrlText = url
                        webViewRef?.loadUrl(url)
                    },
                    label = { Text("Facebook") }
                )
            }

            // Live session detection banner
            Surface(
                color = if (liveStatus.hasAnySession) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (liveStatus.hasAnySession) {
                                Icons.Rounded.CheckCircle
                            } else {
                                Icons.Rounded.ErrorOutline
                            },
                            contentDescription = null,
                            tint = if (liveStatus.hasAnySession) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        val statusText = if (liveStatus.hasAnySession) {
                            val detected = buildList {
                                if (liveStatus.hasInstagramSession) add("Instagram")
                                if (liveStatus.hasThreadsSession) add("Threads")
                                if (liveStatus.hasFacebookSession) add("Facebook")
                            }.joinToString("、")
                            "已偵測到 $detected 登入憑證，請點右上角「儲存 Cookie」"
                        } else {
                            "尚未偵測到登入憑證，請於下方網頁完成登入"
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (liveStatus.hasAnySession) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = loadErrorText ?: currentUrlText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (loadErrorText != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        webViewRef = this

                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.userAgentString = WebSettings.getDefaultUserAgent(ctx).replace("; wv", "")

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val target = request?.url ?: return false
                                val scheme = target.scheme?.lowercase().orEmpty()
                                if (scheme != "http" && scheme != "https") {
                                    // Block native app deep links (instagram://, intent://, barcelona://)
                                    return true
                                }
                                currentUrlText = target.toString()
                                return false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (!url.isNullOrBlank()) currentUrlText = url
                                CookieManager.getInstance().flush()
                                liveStatus = onInspectLive()
                            }

                            override fun doUpdateVisitedHistory(
                                view: WebView?,
                                url: String?,
                                isReload: Boolean
                            ) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                if (!url.isNullOrBlank()) currentUrlText = url
                                CookieManager.getInstance().flush()
                                liveStatus = onInspectLive()
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                super.onReceivedError(view, request, error)
                                if (request?.isForMainFrame == true) {
                                    loadErrorText = "載入失敗 (${error?.errorCode})：${error?.description}"
                                }
                            }
                        }

                        loadUrl("https://www.instagram.com/accounts/login/")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }
    }
}

package dev.videodownloader.app.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.videodownloader.app.core.CookieStatus
import dev.videodownloader.app.domain.model.AppSettings
import dev.videodownloader.app.domain.model.VideoQualityPreset
import dev.videodownloader.app.domain.model.YtdlpChannel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    cookieStatus: CookieStatus,
    ytdlpVersion: String,
    isUpdatingCore: Boolean,
    coreUpdateMessage: String?,
    onSelectVideoQuality: (VideoQualityPreset) -> Unit,
    onSelectMaxConcurrent: (Int) -> Unit,
    onToggleUseCookies: (Boolean) -> Unit,
    onSelectChannel: (YtdlpChannel) -> Unit,
    onUpdateCore: () -> Unit,
    onInspectLiveCookies: () -> CookieStatus,
    onSaveWebViewCookies: ((CookieStatus) -> Unit) -> Unit,
    onClearCookies: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showCookieDialog by remember { mutableStateOf(false) }

    if (showCookieDialog) {
        CookieWebViewDialog(
            onDismiss = { showCookieDialog = false },
            onInspectLive = onInspectLiveCookies,
            onSave = {
                onSaveWebViewCookies { saved ->
                    if (saved.hasAnySession) {
                        val platforms = buildList {
                            if (saved.hasInstagramSession) add("Instagram")
                            if (saved.hasThreadsSession) add("Threads")
                        }.joinToString("、")
                        Toast.makeText(
                            context,
                            "已成功儲存 $platforms 登入 Cookie（共 ${saved.totalCookieCount} 筆）",
                            Toast.LENGTH_LONG
                        ).show()
                        showCookieDialog = false
                    } else {
                        Toast.makeText(
                            context,
                            "尚未偵測到登入憑證（缺少 sessionid），請先在網頁完成帳號登入後再點擊儲存",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SettingsCard(title = "下載預設規格") {
                Text(
                    text = "預設影片畫質上限",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VideoQualityPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = settings.defaultVideoQuality == preset,
                            onClick = { onSelectVideoQuality(preset) },
                            label = { Text(preset.displayName) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "同時下載任務上限（避免 FFmpeg 過載）",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 3).forEach { count ->
                        FilterChip(
                            selected = settings.maxConcurrentDownloads == count,
                            onClick = { onSelectMaxConcurrent(count) },
                            label = { Text("$count 筆") }
                        )
                    }
                }
            }
        }

        item {
            SettingsCard(title = "yt-dlp 解析核心熱更新") {
                Text(
                    text = "目前版本：$ytdlpVersion",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YtdlpChannel.entries.forEach { channel ->
                        FilterChip(
                            selected = settings.ytdlpChannel == channel,
                            onClick = { onSelectChannel(channel) },
                            label = { Text(channel.displayName) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onUpdateCore,
                    enabled = !isUpdatingCore,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isUpdatingCore) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.height(18.dp).width(18.dp)
                        )
                    } else {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (isUpdatingCore) "更新中..." else "立即檢查並更新 yt-dlp 核心")
                }
                if (!coreUpdateMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = coreUpdateMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            SettingsCard(title = "Instagram / Threads 選配 Cookie") {
                Text(
                    text = "預設全程免登入。僅當 IG 或 Threads 觸發未登入限流時啟用；Cookie 透過 Android Keystore 加密存於本機，不會上傳外部伺服器。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))

                // Clear per-platform session status badges
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SessionStatusRow(
                            label = "Instagram 登入憑證",
                            connected = cookieStatus.hasInstagramSession
                        )
                        SessionStatusRow(
                            label = "Threads 登入憑證",
                            connected = cookieStatus.hasThreadsSession
                        )
                        if (cookieStatus.totalCookieCount > 0) {
                            val timeText = cookieStatus.lastUpdatedAt?.let {
                                SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(it))
                            }
                            Text(
                                text = buildString {
                                    append("已加密儲存 ${cookieStatus.totalCookieCount} 筆 Cookie")
                                    if (timeText != null) append("（更新於 $timeText）")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "解析 IG / Threads 時帶入本機 Cookie",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = settings.useCookiesWhenAvailable,
                        onCheckedChange = onToggleUseCookies
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { showCookieDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Cookie, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("開啟登入視窗")
                    }
                    OutlinedButton(
                        onClick = {
                            onClearCookies()
                            Toast.makeText(context, "已清除所有本機 Cookie", Toast.LENGTH_SHORT).show()
                        },
                        enabled = cookieStatus.hasSavedFile,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("一鍵清除")
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionStatusRow(
    label: String,
    connected: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (connected) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = "$label：${if (connected) "已取得 (sessionid)" else "未登入"}",
            style = MaterialTheme.typography.bodySmall,
            color = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

private const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CookieWebViewDialog(
    onDismiss: () -> Unit,
    onInspectLive: () -> CookieStatus,
    onSave: () -> Unit
) {
    var targetUrl by remember { mutableStateOf("https://www.instagram.com/accounts/login/") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var liveStatus by remember { mutableStateOf(onInspectLive()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("登入取得本機 Cookie") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "關閉")
                        }
                    },
                    actions = {
                        IconButton(onClick = { webViewRef?.reload() }) {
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
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = targetUrl.contains("instagram.com"),
                        onClick = {
                            targetUrl = "https://www.instagram.com/accounts/login/"
                            webViewRef?.loadUrl(targetUrl)
                        },
                        label = { Text("Instagram") }
                    )
                    FilterChip(
                        selected = targetUrl.contains("threads."),
                        onClick = {
                            targetUrl = "https://www.threads.com/login"
                            webViewRef?.loadUrl(targetUrl)
                        },
                        label = { Text("Threads") }
                    )
                }

                // Live detection banner so user immediately sees whether login cookie succeeded
                Surface(
                    color = if (liveStatus.hasAnySession) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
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
                        val bannerText = if (liveStatus.hasAnySession) {
                            val detected = buildList {
                                if (liveStatus.hasInstagramSession) add("Instagram")
                                if (liveStatus.hasThreadsSession) add("Threads")
                            }.joinToString("、")
                            "已偵測到 $detected 登入狀態，請點右上角「儲存 Cookie」"
                        } else {
                            "尚未偵測到登入狀態，請於下方網頁完成帳號登入"
                        }
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (liveStatus.hasAnySession) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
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
                            webViewRef = this
                            val cookieManager = CookieManager.getInstance()
                            cookieManager.setAcceptCookie(true)
                            cookieManager.setAcceptThirdPartyCookies(this, true)

                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.userAgentString = MOBILE_CHROME_UA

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
                                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                    // Stay inside WebView for http/https; block native app deep links (instagram://, intent://)
                                    return scheme != "http" && scheme != "https"
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    CookieManager.getInstance().flush()
                                    liveStatus = onInspectLive()
                                }
                            }

                            loadUrl(targetUrl)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

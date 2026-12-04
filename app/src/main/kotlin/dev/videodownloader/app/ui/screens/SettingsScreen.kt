package dev.videodownloader.app.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.DeleteOutline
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import dev.videodownloader.app.domain.model.AppSettings
import dev.videodownloader.app.domain.model.AudioFormat
import dev.videodownloader.app.domain.model.VideoQualityPreset
import dev.videodownloader.app.domain.model.YtdlpChannel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    hasSavedCookies: Boolean,
    ytdlpVersion: String,
    isUpdatingCore: Boolean,
    coreUpdateMessage: String?,
    onSelectVideoQuality: (VideoQualityPreset) -> Unit,
    onSelectAudioFormat: (AudioFormat) -> Unit,
    onSelectMaxConcurrent: (Int) -> Unit,
    onToggleUseCookies: (Boolean) -> Unit,
    onSelectChannel: (YtdlpChannel) -> Unit,
    onUpdateCore: () -> Unit,
    onSaveWebViewCookies: ((Boolean) -> Unit) -> Unit,
    onClearCookies: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showCookieDialog by remember { mutableStateOf(false) }

    if (showCookieDialog) {
        CookieWebViewDialog(
            onDismiss = { showCookieDialog = false },
            onSave = {
                onSaveWebViewCookies { ok ->
                    if (ok) {
                        Toast.makeText(context, "已加密儲存本機 Cookie", Toast.LENGTH_SHORT).show()
                        showCookieDialog = false
                    } else {
                        Toast.makeText(context, "尚未偵測到有效的登入 Cookie，請先完成登入", Toast.LENGTH_SHORT).show()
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
                    text = "預設純音訊格式",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AudioFormat.entries.forEach { format ->
                        FilterChip(
                            selected = settings.defaultAudioFormat == format,
                            onClick = { onSelectAudioFormat(format) },
                            label = { Text(format.displayName) }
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
                    text = "預設全程免登入。僅當 IG 或 Threads 觸發未登入限流時啟用；Cookie 透過 Android Keystore 加密存於本機，不會上傳外部伺服器。為降低帳號風控，建議避免高頻批次下載。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "狀態：${if (hasSavedCookies) "已儲存本機 Cookie" else "尚未儲存"}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "解析 IG / Threads 時帶入本機 Cookie",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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
                        enabled = hasSavedCookies,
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

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CookieWebViewDialog(
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    var currentUrl by remember { mutableStateOf("https://www.instagram.com/accounts/login/") }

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
                        TextButton(onClick = onSave) {
                            Text("儲存 Cookie")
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = currentUrl.contains("instagram.com"),
                        onClick = { currentUrl = "https://www.instagram.com/accounts/login/" },
                        label = { Text("Instagram") }
                    )
                    FilterChip(
                        selected = currentUrl.contains("threads."),
                        onClick = { currentUrl = "https://www.threads.net/login" },
                        label = { Text("Threads") }
                    )
                }

                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            val cookieManager = CookieManager.getInstance()
                            cookieManager.setAcceptCookie(true)
                            cookieManager.setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = WebViewClient()
                            loadUrl(currentUrl)
                        }
                    },
                    update = { webView ->
                        if (webView.url != currentUrl && webView.tag != currentUrl) {
                            webView.tag = currentUrl
                            webView.loadUrl(currentUrl)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

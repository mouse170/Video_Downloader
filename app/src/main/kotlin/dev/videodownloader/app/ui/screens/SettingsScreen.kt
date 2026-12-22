package dev.videodownloader.app.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.videodownloader.app.BuildConfig
import dev.videodownloader.app.CookieLoginActivity
import dev.videodownloader.app.core.AppUpdateManager
import dev.videodownloader.app.core.CookieStatus
import dev.videodownloader.app.core.GitHubReleaseInfo
import dev.videodownloader.app.domain.model.AppSettings
import dev.videodownloader.app.domain.model.VideoQualityPreset
import dev.videodownloader.app.domain.model.YtdlpChannel
import dev.videodownloader.app.ui.AppUpdateUiState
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
    appUpdateState: AppUpdateUiState,
    onSelectVideoQuality: (VideoQualityPreset) -> Unit,
    onSelectMaxConcurrent: (Int) -> Unit,
    onToggleUseCookies: (Boolean) -> Unit,
    onSelectChannel: (YtdlpChannel) -> Unit,
    onUpdateCore: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onDownloadAppUpdate: (GitHubReleaseInfo) -> Unit,
    onClearCookies: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SettingsCard(title = "App 版本與 GitHub 更新") {
                Text(
                    text = "目前版本：v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "更新來源：github.com/${AppUpdateManager.REPO_SLUG}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))

                when (appUpdateState) {
                    AppUpdateUiState.Checking -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "正在向 GitHub Releases 檢查最新版本...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    is AppUpdateUiState.Downloading -> {
                        LinearProgressIndicator(
                            progress = { appUpdateState.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "正在下載 ${appUpdateState.release.apkName} (${(appUpdateState.progress * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    is AppUpdateUiState.Available -> {
                        Text(
                            text = "發現新版本：${appUpdateState.release.tagName}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (appUpdateState.release.releaseNotes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = appUpdateState.release.releaseNotes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = { onDownloadAppUpdate(appUpdateState.release) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("下載並安裝 ${appUpdateState.release.tagName}")
                        }
                    }

                    is AppUpdateUiState.ReadyToInstall -> {
                        Text(
                            text = "已下載完成：${appUpdateState.release.tagName}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "APK 已準備就緒，點選下方按鈕即可直接安裝。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = { onDownloadAppUpdate(appUpdateState.release) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.SystemUpdate, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("立即安裝 ${appUpdateState.release.tagName}")
                        }
                    }

                    is AppUpdateUiState.UpToDate -> {
                        Text(
                            text = "目前已是最新版本（v${appUpdateState.currentVersion}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    is AppUpdateUiState.Error -> {
                        Text(
                            text = appUpdateState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    AppUpdateUiState.Idle -> Unit
                }

                if (appUpdateState !is AppUpdateUiState.Checking &&
                    appUpdateState !is AppUpdateUiState.Downloading
                ) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onCheckAppUpdate,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.SystemUpdate, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("檢查 GitHub 更新")
                        }
                        TextButton(
                            onClick = {
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://github.com/${AppUpdateManager.REPO_SLUG}/releases")
                                )
                                runCatching { context.startActivity(intent) }
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Releases")
                        }
                    }
                }
            }
        }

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
            SettingsCard(title = "Facebook / IG / Threads 選配 Cookie") {
                Text(
                    text = "預設全程免登入。僅當 FB、IG 或 Threads 觸發未登入限制或需存取限友內容時啟用；Cookie 透過 Android Keystore 加密存於本機。",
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
                        SessionStatusRow(
                            label = "Facebook 登入憑證",
                            connected = cookieStatus.hasFacebookSession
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
                        text = "解析 FB / IG / Threads 時帶入本機 Cookie",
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
                        onClick = {
                            context.startActivity(Intent(context, CookieLoginActivity::class.java))
                        },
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

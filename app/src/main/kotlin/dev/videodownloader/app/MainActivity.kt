package dev.videodownloader.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.videodownloader.app.ui.AppUpdateUiState
import dev.videodownloader.app.ui.MainViewModel
import dev.videodownloader.app.ui.components.FormatPickerSheet
import dev.videodownloader.app.ui.screens.HistoryScreen
import dev.videodownloader.app.ui.screens.QueueScreen
import dev.videodownloader.app.ui.screens.SettingsScreen
import dev.videodownloader.app.ui.theme.VideoDownloaderTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory((application as VideoDownloaderApp).container)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* User decision handled silently; foreground service still functions */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()

        setContent {
            VideoDownloaderTheme(dynamicColor = true) {
                MainAppScaffold(
                    viewModel = viewModel,
                    onNotifyEnqueued = {
                        Toast.makeText(this, "已加入背景下載佇列", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainAppScaffold(
    viewModel: MainViewModel,
    onNotifyEnqueued: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val urlInput by viewModel.urlInput.collectAsStateWithLifecycle()
    val probeState by viewModel.probeState.collectAsStateWithLifecycle()
    val activeTasks by viewModel.activeTasks.collectAsStateWithLifecycle()
    val historyTasks by viewModel.historyTasks.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val cookieStatus by viewModel.cookieStatus.collectAsStateWithLifecycle()
    val ytdlpVersion by viewModel.ytdlpVersion.collectAsStateWithLifecycle()
    val isUpdatingCore by viewModel.isUpdatingCore.collectAsStateWithLifecycle()
    val coreUpdateMessage by viewModel.coreUpdateMessage.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val launchApkUpdate: (dev.videodownloader.app.core.GitHubReleaseInfo) -> Unit = { release ->
        viewModel.downloadAndInstallAppUpdate(
            release = release,
            onLaunchIntent = { installIntent ->
                runCatching { context.startActivity(installIntent) }
                    .onFailure {
                        Toast.makeText(context, "無法啟動系統安裝程式", Toast.LENGTH_SHORT).show()
                    }
            },
            onNeedsInstallPermission = { settingsIntent ->
                Toast.makeText(
                    context,
                    "請先開啟「安裝未知應用程式」權限，授權後再點一次安裝",
                    Toast.LENGTH_LONG
                ).show()
                runCatching { context.startActivity(settingsIntent) }
            }
        )
    }

    LaunchedEffect(appUpdateState) {
        when (val state = appUpdateState) {
            is AppUpdateUiState.UpToDate -> {
                Toast.makeText(context, "目前已是最新版本 (v${state.currentVersion})", Toast.LENGTH_SHORT).show()
            }
            is AppUpdateUiState.Error -> {
                Toast.makeText(context, state.message, Toast.LENGTH_SHORT).show()
            }
            else -> Unit
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (selectedTab) {
                            0 -> "Video Downloader"
                            1 -> "下載紀錄"
                            else -> "設定"
                        }
                    )
                },
                actions = {
                    IconButton(onClick = { viewModel.reopenOrCheckAppUpdate() }) {
                        if (appUpdateState is AppUpdateUiState.Checking ||
                            appUpdateState is AppUpdateUiState.Downloading
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            BadgedBox(
                                badge = {
                                    if (appUpdateState is AppUpdateUiState.Available ||
                                        appUpdateState is AppUpdateUiState.ReadyToInstall
                                    ) {
                                        Badge()
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = "檢查 App 更新"
                                )
                            }
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (activeTasks.isNotEmpty()) {
                                    Badge { Text("${activeTasks.size}") }
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = "下載佇列")
                        }
                    },
                    label = { Text("佇列") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.History, contentDescription = "下載紀錄") },
                    label = { Text("紀錄") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "設定") },
                    label = { Text("設定") }
                )
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            0 -> QueueScreen(
                urlInput = urlInput,
                activeTasks = activeTasks,
                settings = settings,
                onUrlChange = viewModel::onUrlInputChanged,
                onProbeClick = { viewModel.probeUrl() },
                onQuickDownloadClick = { viewModel.quickDownloadDefault(onEnqueued = onNotifyEnqueued) },
                onCancelTask = viewModel::cancelTask,
                modifier = Modifier.padding(innerPadding)
            )

            1 -> HistoryScreen(
                historyTasks = historyTasks,
                onRetryTask = viewModel::retryTask,
                onDeleteTask = viewModel::deleteTask,
                onClearHistory = viewModel::clearHistory,
                modifier = Modifier.padding(innerPadding)
            )

            else -> SettingsScreen(
                settings = settings,
                cookieStatus = cookieStatus,
                ytdlpVersion = ytdlpVersion,
                isUpdatingCore = isUpdatingCore,
                coreUpdateMessage = coreUpdateMessage,
                appUpdateState = appUpdateState,
                onSelectVideoQuality = viewModel::setDefaultVideoQuality,
                onSelectMaxConcurrent = viewModel::setMaxConcurrentDownloads,
                onToggleUseCookies = viewModel::setUseCookies,
                onSelectChannel = viewModel::setYtdlpChannel,
                onUpdateCore = viewModel::updateYtdlpCore,
                onCheckAppUpdate = { viewModel.checkForAppUpdate(silent = false) },
                onDownloadAppUpdate = launchApkUpdate,
                onClearCookies = viewModel::clearCookies,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }

    FormatPickerSheet(
        probeState = probeState,
        settings = settings,
        onDismiss = viewModel::dismissProbeSheet,
        onQuickDefaultDownload = { url ->
            viewModel.quickDownloadDefault(url, onEnqueued = onNotifyEnqueued)
        },
        onSelectFormat = { url, probe, option ->
            viewModel.enqueueFormatOption(url, probe, option, onEnqueued = onNotifyEnqueued)
        },
        onSelectCarouselItems = { probe, selectedIndices ->
            viewModel.enqueueSelectedCarouselItems(probe, selectedIndices, onEnqueued = onNotifyEnqueued)
        },
        onRetryProbe = { url -> viewModel.probeUrl(url) }
    )

    val availableUpdate = appUpdateState as? AppUpdateUiState.Available
    if (availableUpdate != null && availableUpdate.showDialog) {
        AlertDialog(
            onDismissRequest = viewModel::dismissUpdateDialog,
            title = { Text("發現新版本 ${availableUpdate.release.tagName}") },
            text = {
                Text(
                    availableUpdate.release.releaseNotes.ifBlank {
                        "GitHub 已發布新版本（${availableUpdate.release.apkName}），是否立即下載並更新？"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.dismissUpdateDialog()
                        launchApkUpdate(availableUpdate.release)
                    }
                ) {
                    Text("立即更新")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissUpdateDialog) {
                    Text("稍後")
                }
            }
        )
    }

    val downloadingUpdate = appUpdateState as? AppUpdateUiState.Downloading
    if (downloadingUpdate != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在下載更新 ${downloadingUpdate.release.tagName}") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    LinearProgressIndicator(
                        progress = { downloadingUpdate.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "${downloadingUpdate.release.apkName}（${(downloadingUpdate.progress * 100).toInt()}%）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {}
        )
    }

    val readyUpdate = appUpdateState as? AppUpdateUiState.ReadyToInstall
    if (readyUpdate != null && readyUpdate.showDialog) {
        AlertDialog(
            onDismissRequest = viewModel::dismissUpdateDialog,
            title = { Text("更新檔已下載完成 ${readyUpdate.release.tagName}") },
            text = {
                Text("${readyUpdate.release.apkName} 已準備就緒，是否立即開啟安裝程式？")
            },
            confirmButton = {
                TextButton(
                    onClick = { launchApkUpdate(readyUpdate.release) }
                ) {
                    Text("立即安裝")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissUpdateDialog) {
                    Text("稍後")
                }
            }
        )
    }
}

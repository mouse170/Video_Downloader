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
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
                onSelectVideoQuality = viewModel::setDefaultVideoQuality,
                onSelectMaxConcurrent = viewModel::setMaxConcurrentDownloads,
                onToggleUseCookies = viewModel::setUseCookies,
                onSelectChannel = viewModel::setYtdlpChannel,
                onUpdateCore = viewModel::updateYtdlpCore,
                onInspectLiveCookies = viewModel::inspectLiveWebViewCookies,
                onSaveWebViewCookies = viewModel::saveCookiesFromWebView,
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
}

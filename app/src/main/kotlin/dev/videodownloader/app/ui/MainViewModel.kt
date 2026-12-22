package dev.videodownloader.app.ui

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.yausername.youtubedl_android.YoutubeDL
import dev.videodownloader.app.AppContainer
import dev.videodownloader.app.BuildConfig
import dev.videodownloader.app.core.AppUpdateCheckResult
import dev.videodownloader.app.core.CookieStatus
import dev.videodownloader.app.core.GitHubReleaseInfo
import dev.videodownloader.app.domain.model.AppSettings
import dev.videodownloader.app.domain.model.DownloadTask
import dev.videodownloader.app.domain.model.MediaCategory
import dev.videodownloader.app.domain.model.MediaFormatOption
import dev.videodownloader.app.domain.model.MediaProbeResult
import dev.videodownloader.app.domain.model.UrlParser
import dev.videodownloader.app.domain.model.VideoQualityPreset
import dev.videodownloader.app.domain.model.YtdlpChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ProbeUiState {
    data object Idle : ProbeUiState
    data class Loading(val url: String) : ProbeUiState
    data class Ready(val result: MediaProbeResult) : ProbeUiState
    data class Error(val url: String, val message: String, val needsCookieHint: Boolean) : ProbeUiState
}

sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState
    data object Checking : AppUpdateUiState
    data class UpToDate(val currentVersion: String) : AppUpdateUiState
    data class Available(val release: GitHubReleaseInfo, val showDialog: Boolean = true) : AppUpdateUiState
    data class Downloading(val release: GitHubReleaseInfo, val progress: Float) : AppUpdateUiState
    data class ReadyToInstall(
        val release: GitHubReleaseInfo,
        val apkFile: java.io.File,
        val showDialog: Boolean = true
    ) : AppUpdateUiState
    data class Error(val message: String) : AppUpdateUiState
}

class MainViewModel(private val container: AppContainer) : ViewModel() {

    val activeTasks: StateFlow<List<DownloadTask>> = container.downloadRepository.activeTasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val historyTasks: StateFlow<List<DownloadTask>> = container.downloadRepository.historyTasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<AppSettings> = container.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val cookieStatus: StateFlow<CookieStatus> = container.cookieStore.cookieStatus

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _probeState = MutableStateFlow<ProbeUiState>(ProbeUiState.Idle)
    val probeState: StateFlow<ProbeUiState> = _probeState.asStateFlow()

    private val _ytdlpVersion = MutableStateFlow("載入中...")
    val ytdlpVersion: StateFlow<String> = _ytdlpVersion.asStateFlow()

    private val _coreUpdateMessage = MutableStateFlow<String?>(null)
    val coreUpdateMessage: StateFlow<String?> = _coreUpdateMessage.asStateFlow()

    private val _isUpdatingCore = MutableStateFlow(false)
    val isUpdatingCore: StateFlow<Boolean> = _isUpdatingCore.asStateFlow()

    private val _appUpdateState = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val appUpdateState: StateFlow<AppUpdateUiState> = _appUpdateState.asStateFlow()

    init {
        refreshCoreVersion()
        checkForAppUpdate(silent = true)
    }

    fun onUrlInputChanged(text: String) {
        _urlInput.value = text
    }

    fun dismissProbeSheet() {
        _probeState.value = ProbeUiState.Idle
    }

    fun probeUrl(rawInput: String = _urlInput.value) {
        val url = UrlParser.extractUrl(rawInput)
        if (url == null) {
            _probeState.value = ProbeUiState.Error(
                url = rawInput,
                message = "請輸入有效的影片網址（支援 YouTube、Instagram、Threads）。",
                needsCookieHint = false
            )
            return
        }

        _urlInput.value = url
        _probeState.value = ProbeUiState.Loading(url)

        viewModelScope.launch {
            runCatching {
                val useCookies = settings.value.useCookiesWhenAvailable
                container.extractorEngine.probeUrl(url, useCookies)
            }.onSuccess { result ->
                _probeState.value = ProbeUiState.Ready(result)
            }.onFailure { err ->
                val rawMsg = err.message.orEmpty().ifBlank { "解析失敗，請確認連結是否公開有效。" }
                val clean = rawMsg.lineSequence().lastOrNull { it.isNotBlank() } ?: rawMsg
                _probeState.value = ProbeUiState.Error(
                    url = url,
                    message = clean.take(260),
                    needsCookieHint = container.extractorEngine.isLikelyCookieOrRateLimitError(rawMsg)
                )
            }
        }
    }

    fun quickDownloadDefault(rawInput: String = _urlInput.value, onEnqueued: () -> Unit = {}) {
        val url = UrlParser.extractUrl(rawInput) ?: return
        val currentSettings = settings.value
        val currentProbe = (_probeState.value as? ProbeUiState.Ready)?.result?.takeIf { it.url == url }
        viewModelScope.launch {
            container.downloadRepository.enqueueDownload(
                url = url,
                probe = currentProbe,
                mediaCategory = currentProbe?.mediaCategory ?: MediaCategory.VIDEO,
                qualityPreset = currentSettings.defaultVideoQuality
            )
            _urlInput.value = ""
            _probeState.value = ProbeUiState.Idle
            onEnqueued()
        }
    }

    fun enqueueFormatOption(
        url: String,
        probe: MediaProbeResult?,
        option: MediaFormatOption,
        onEnqueued: () -> Unit = {}
    ) {
        val currentSettings = settings.value
        viewModelScope.launch {
            container.downloadRepository.enqueueDownload(
                url = url,
                probe = probe,
                mediaCategory = option.mediaCategory,
                qualityPreset = option.qualityPreset ?: currentSettings.defaultVideoQuality,
                selectedFormatId = option.rawFormatId
            )
            _urlInput.value = ""
            _probeState.value = ProbeUiState.Idle
            onEnqueued()
        }
    }

    fun enqueueSelectedCarouselItems(
        probe: MediaProbeResult,
        selectedIndices: Set<Int>,
        onEnqueued: () -> Unit = {}
    ) {
        if (selectedIndices.isEmpty()) return
        val selectedItems = probe.carouselItems.filter { it.index in selectedIndices }
        val videoCount = selectedItems.count { !it.isImage }
        val photoCount = selectedItems.count { it.isImage }
        val category = when {
            videoCount > 0 && photoCount > 0 -> MediaCategory.MIXED
            photoCount > 0 -> MediaCategory.PHOTO
            else -> MediaCategory.VIDEO
        }
        val encoded = dev.videodownloader.app.core.ThreadsExtractor.encodeSelectedIndices(selectedIndices)
        viewModelScope.launch {
            container.downloadRepository.enqueueDownload(
                url = probe.url,
                probe = probe,
                mediaCategory = category,
                qualityPreset = VideoQualityPreset.BEST,
                selectedFormatId = encoded
            )
            _urlInput.value = ""
            _probeState.value = ProbeUiState.Idle
            onEnqueued()
        }
    }

    fun retryTask(taskId: String) {
        viewModelScope.launch { container.downloadRepository.retryTask(taskId) }
    }

    fun cancelTask(taskId: String) {
        container.downloadRepository.cancelTask(taskId)
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch { container.downloadRepository.deleteTask(taskId) }
    }

    fun clearHistory() {
        viewModelScope.launch { container.downloadRepository.clearHistory() }
    }

    fun setDefaultVideoQuality(preset: VideoQualityPreset) {
        viewModelScope.launch { container.settingsRepository.setDefaultVideoQuality(preset) }
    }

    fun setMaxConcurrentDownloads(count: Int) {
        viewModelScope.launch { container.settingsRepository.setMaxConcurrentDownloads(count) }
    }

    fun setUseCookies(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setUseCookiesWhenAvailable(enabled) }
    }

    fun setYtdlpChannel(channel: YtdlpChannel) {
        viewModelScope.launch { container.settingsRepository.setYtdlpChannel(channel) }
    }

    fun refreshCoreVersion() {
        viewModelScope.launch {
            _ytdlpVersion.value = runCatching { container.extractorEngine.getVersion() }
                .getOrDefault("尚未初始化")
        }
    }

    fun updateYtdlpCore() {
        if (_isUpdatingCore.value) return
        _isUpdatingCore.value = true
        _coreUpdateMessage.value = "正在檢查並更新 yt-dlp 核心..."
        viewModelScope.launch {
            runCatching {
                container.extractorEngine.updateCore(settings.value.ytdlpChannel)
            }.onSuccess { status ->
                _coreUpdateMessage.value = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "yt-dlp 核心已更新至最新版本"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "目前已是最新版本"
                    null -> "更新完成"
                }
                refreshCoreVersion()
            }.onFailure { err ->
                _coreUpdateMessage.value = "更新失敗：${err.message ?: "請檢查網路連線"}"
            }
            _isUpdatingCore.value = false
        }
    }

    fun inspectLiveWebViewCookies(): CookieStatus {
        return container.cookieStore.inspectLiveWebViewCookies()
    }

    fun saveCookiesFromWebView(onResult: (CookieStatus) -> Unit) {
        viewModelScope.launch {
            val status = container.cookieStore.saveFromWebView()
            onResult(status)
        }
    }

    fun clearCookies() {
        viewModelScope.launch { container.cookieStore.clearCookies() }
    }

    fun checkForAppUpdate(silent: Boolean = false) {
        if (_appUpdateState.value is AppUpdateUiState.Checking ||
            _appUpdateState.value is AppUpdateUiState.Downloading
        ) return

        if (!silent) {
            _appUpdateState.value = AppUpdateUiState.Checking
        }

        viewModelScope.launch {
            when (val result = container.appUpdateManager.checkForUpdate(BuildConfig.VERSION_NAME)) {
                is AppUpdateCheckResult.UpdateAvailable -> {
                    _appUpdateState.value = AppUpdateUiState.Available(result.release, showDialog = true)
                }
                is AppUpdateCheckResult.UpToDate -> {
                    _appUpdateState.value = if (silent) {
                        AppUpdateUiState.Idle
                    } else {
                        AppUpdateUiState.UpToDate(result.currentVersion)
                    }
                }
                is AppUpdateCheckResult.Error -> {
                    _appUpdateState.value = if (silent) {
                        AppUpdateUiState.Idle
                    } else {
                        AppUpdateUiState.Error(result.message)
                    }
                }
            }
        }
    }

    fun dismissUpdateDialog() {
        when (val current = _appUpdateState.value) {
            is AppUpdateUiState.Available -> {
                _appUpdateState.value = current.copy(showDialog = false)
            }
            is AppUpdateUiState.ReadyToInstall -> {
                _appUpdateState.value = current.copy(showDialog = false)
            }
            else -> Unit
        }
    }

    fun reopenOrCheckAppUpdate() {
        when (val current = _appUpdateState.value) {
            is AppUpdateUiState.Available -> {
                _appUpdateState.value = current.copy(showDialog = true)
            }
            is AppUpdateUiState.ReadyToInstall -> {
                _appUpdateState.value = current.copy(showDialog = true)
            }
            is AppUpdateUiState.Checking, is AppUpdateUiState.Downloading -> Unit
            else -> checkForAppUpdate(silent = false)
        }
    }

    fun installReadyApk(
        release: GitHubReleaseInfo,
        apkFile: java.io.File,
        onLaunchIntent: (Intent) -> Unit,
        onNeedsInstallPermission: (Intent) -> Unit
    ) {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            downloadAndInstallAppUpdate(release, onLaunchIntent, onNeedsInstallPermission)
            return
        }
        if (!container.appUpdateManager.canRequestPackageInstalls()) {
            _appUpdateState.value = AppUpdateUiState.ReadyToInstall(release, apkFile, showDialog = false)
            onNeedsInstallPermission(container.appUpdateManager.buildUnknownSourcesSettingsIntent())
        } else {
            _appUpdateState.value = AppUpdateUiState.ReadyToInstall(release, apkFile, showDialog = false)
            onLaunchIntent(container.appUpdateManager.buildInstallIntent(apkFile))
        }
    }

    fun downloadAndInstallAppUpdate(
        release: GitHubReleaseInfo,
        onLaunchIntent: (Intent) -> Unit,
        onNeedsInstallPermission: (Intent) -> Unit
    ) {
        if (_appUpdateState.value is AppUpdateUiState.Downloading) return

        // If APK is already downloaded and valid, skip straight to install
        container.appUpdateManager.getCachedApk(release)?.let { cachedApk ->
            installReadyApk(release, cachedApk, onLaunchIntent, onNeedsInstallPermission)
            return
        }

        _appUpdateState.value = AppUpdateUiState.Downloading(release, 0f)

        viewModelScope.launch {
            runCatching {
                container.appUpdateManager.downloadApk(release) { progress ->
                    _appUpdateState.value = AppUpdateUiState.Downloading(release, progress)
                }
            }.onSuccess { apkFile ->
                installReadyApk(release, apkFile, onLaunchIntent, onNeedsInstallPermission)
            }.onFailure { err ->
                _appUpdateState.value = AppUpdateUiState.Error(err.message ?: "更新檔下載失敗")
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(container) as T
        }
    }
}

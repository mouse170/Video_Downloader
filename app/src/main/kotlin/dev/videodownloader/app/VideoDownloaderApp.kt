package dev.videodownloader.app

import android.app.Application
import dev.videodownloader.app.core.AppUpdateManager
import dev.videodownloader.app.core.CookieStore
import dev.videodownloader.app.core.ExtractorEngine
import dev.videodownloader.app.core.MediaStoreSaver
import dev.videodownloader.app.data.DownloadRepository
import dev.videodownloader.app.data.local.DownloadDatabase
import dev.videodownloader.app.data.local.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(app: Application) {
    val database: DownloadDatabase = DownloadDatabase.create(app)
    val settingsRepository: SettingsRepository = SettingsRepository(app)
    val cookieStore: CookieStore = CookieStore(app)
    val mediaStoreSaver: MediaStoreSaver = MediaStoreSaver(app)
    val extractorEngine: ExtractorEngine = ExtractorEngine(app, cookieStore)
    val downloadRepository: DownloadRepository = DownloadRepository(app, database.downloadDao())
    val appUpdateManager: AppUpdateManager = AppUpdateManager(app)
}

class VideoDownloaderApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            container.database.downloadDao().recoverInterruptedTasks()
        }
    }
}

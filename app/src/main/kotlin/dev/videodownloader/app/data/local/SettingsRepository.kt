package dev.videodownloader.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.videodownloader.app.domain.model.AppSettings
import dev.videodownloader.app.domain.model.AudioFormat
import dev.videodownloader.app.domain.model.VideoQualityPreset
import dev.videodownloader.app.domain.model.YtdlpChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_VIDEO_QUALITY = stringPreferencesKey("default_video_quality")
        val DEFAULT_AUDIO_FORMAT = stringPreferencesKey("default_audio_format")
        val MAX_CONCURRENT_DOWNLOADS = intPreferencesKey("max_concurrent_downloads")
        val USE_COOKIES = booleanPreferencesKey("use_cookies_when_available")
        val YTDLP_CHANNEL = stringPreferencesKey("ytdlp_channel")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            defaultVideoQuality = prefs[Keys.DEFAULT_VIDEO_QUALITY]
                ?.let { runCatching { VideoQualityPreset.valueOf(it) }.getOrNull() }
                ?: VideoQualityPreset.P1080,
            defaultAudioFormat = prefs[Keys.DEFAULT_AUDIO_FORMAT]
                ?.let { runCatching { AudioFormat.valueOf(it) }.getOrNull() }
                ?: AudioFormat.M4A,
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT_DOWNLOADS] ?: 2).coerceIn(1, 3),
            useCookiesWhenAvailable = prefs[Keys.USE_COOKIES] ?: true,
            ytdlpChannel = prefs[Keys.YTDLP_CHANNEL]
                ?.let { runCatching { YtdlpChannel.valueOf(it) }.getOrNull() }
                ?: YtdlpChannel.STABLE
        )
    }

    suspend fun currentSettings(): AppSettings = settingsFlow.first()

    suspend fun setDefaultVideoQuality(preset: VideoQualityPreset) {
        context.settingsDataStore.edit { it[Keys.DEFAULT_VIDEO_QUALITY] = preset.name }
    }

    suspend fun setDefaultAudioFormat(format: AudioFormat) {
        context.settingsDataStore.edit { it[Keys.DEFAULT_AUDIO_FORMAT] = format.name }
    }

    suspend fun setMaxConcurrentDownloads(count: Int) {
        context.settingsDataStore.edit { it[Keys.MAX_CONCURRENT_DOWNLOADS] = count.coerceIn(1, 3) }
    }

    suspend fun setUseCookiesWhenAvailable(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.USE_COOKIES] = enabled }
    }

    suspend fun setYtdlpChannel(channel: YtdlpChannel) {
        context.settingsDataStore.edit { it[Keys.YTDLP_CHANNEL] = channel.name }
    }
}

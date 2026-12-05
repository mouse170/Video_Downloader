package dev.videodownloader.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.videodownloader.app.domain.model.UrlParser
import dev.videodownloader.app.ui.MainViewModel
import dev.videodownloader.app.ui.components.FormatPickerSheet
import dev.videodownloader.app.ui.theme.VideoDownloaderTheme

class ShareReceiverActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory((application as VideoDownloaderApp).container)
    }

    private var pendingUrl by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val extractedUrl = extractUrlFromIntent(intent)
        if (extractedUrl == null) {
            Toast.makeText(this, "未在分享內容中偵測到有效影片或照片網址", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        pendingUrl = extractedUrl

        setContent {
            VideoDownloaderTheme(dynamicColor = true) {
                val probeState by viewModel.probeState.collectAsStateWithLifecycle()
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val activeUrl = pendingUrl

                LaunchedEffect(activeUrl) {
                    if (!activeUrl.isNullOrBlank()) {
                        viewModel.probeUrl(activeUrl)
                    }
                }

                FormatPickerSheet(
                    probeState = probeState,
                    settings = settings,
                    onDismiss = {
                        viewModel.dismissProbeSheet()
                        finish()
                    },
                    onQuickDefaultDownload = { url ->
                        viewModel.quickDownloadDefault(url) {
                            Toast.makeText(this, "已加入背景下載佇列", Toast.LENGTH_SHORT).show()
                            finish()
                        }
                    },
                    onSelectFormat = { url, probe, option ->
                        viewModel.enqueueFormatOption(url, probe, option) {
                            Toast.makeText(this, "已加入背景下載佇列（${option.label}）", Toast.LENGTH_SHORT).show()
                            finish()
                        }
                    },
                    onSelectCarouselItems = { probe, selectedIndices ->
                        viewModel.enqueueSelectedCarouselItems(probe, selectedIndices) {
                            Toast.makeText(this, "已加入下載佇列（共 ${selectedIndices.size} 項）", Toast.LENGTH_SHORT).show()
                            finish()
                        }
                    },
                    onRetryProbe = { url ->
                        viewModel.probeUrl(url)
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val extractedUrl = extractUrlFromIntent(intent)
        if (extractedUrl == null) {
            Toast.makeText(this, "未在分享內容中偵測到有效影片或照片網址", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        pendingUrl = extractedUrl
    }

    private fun extractUrlFromIntent(intent: Intent?): String? {
        if (intent == null) return null
        val candidateText = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            else -> intent.dataString
        } ?: intent.dataString
        return UrlParser.extractUrl(candidateText)
    }
}

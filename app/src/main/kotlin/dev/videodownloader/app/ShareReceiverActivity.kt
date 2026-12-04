package dev.videodownloader.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.videodownloader.app.domain.model.UrlParser
import dev.videodownloader.app.ui.MainViewModel
import dev.videodownloader.app.ui.components.FormatPickerSheet
import dev.videodownloader.app.ui.theme.VideoDownloaderTheme

class ShareReceiverActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory((application as VideoDownloaderApp).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedText = intent?.takeIf { it.action == Intent.ACTION_SEND }
            ?.getStringExtra(Intent.EXTRA_TEXT)
        val extractedUrl = UrlParser.extractUrl(sharedText)

        if (extractedUrl == null) {
            Toast.makeText(this, "未在分享內容中偵測到有效影片網址", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContent {
            VideoDownloaderTheme(dynamicColor = true) {
                val probeState by viewModel.probeState.collectAsStateWithLifecycle()
                val settings by viewModel.settings.collectAsStateWithLifecycle()

                LaunchedEffect(extractedUrl) {
                    viewModel.probeUrl(extractedUrl)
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
}

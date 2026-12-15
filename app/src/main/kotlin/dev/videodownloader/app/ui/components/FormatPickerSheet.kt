package dev.videodownloader.app.ui.components

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.videodownloader.app.CookieLoginActivity
import dev.videodownloader.app.domain.model.AppSettings
import dev.videodownloader.app.domain.model.CarouselMediaItem
import dev.videodownloader.app.domain.model.MediaCategory
import dev.videodownloader.app.domain.model.MediaFormatOption
import dev.videodownloader.app.domain.model.MediaProbeResult
import dev.videodownloader.app.domain.model.UrlParser
import dev.videodownloader.app.domain.model.VideoQualityPreset
import dev.videodownloader.app.ui.ProbeUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormatPickerSheet(
    probeState: ProbeUiState,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onQuickDefaultDownload: (String) -> Unit,
    onSelectFormat: (String, MediaProbeResult?, MediaFormatOption) -> Unit,
    onSelectCarouselItems: (MediaProbeResult, Set<Int>) -> Unit,
    onRetryProbe: (String) -> Unit
) {
    if (probeState is ProbeUiState.Idle) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            when (probeState) {
                is ProbeUiState.Loading -> {
                    val platform = UrlParser.detectPlatform(probeState.url)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AssistChip(onClick = {}, label = { Text(platform.displayName) })
                        Text(
                            text = "正在解析影片與照片...",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = probeState.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = { onQuickDefaultDownload(probeState.url) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (settings.defaultVideoQuality == VideoQualityPreset.BEST) {
                                "不等解析，直接下載原始檔案"
                            } else {
                                "不等解析，依設定 (${settings.defaultVideoQuality.displayName}) 下載"
                            }
                        )
                    }
                }

                is ProbeUiState.Error -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = "媒體解析失敗",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = probeState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (probeState.needsCookieHint) {
                        val context = LocalContext.current
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "提示：Facebook、Instagram 或 Threads 需要登入 Cookie 才能讀取此貼文。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        context.startActivity(Intent(context, CookieLoginActivity::class.java))
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("前往登入 Cookie")
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onRetryProbe(probeState.url) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("重新解析")
                        }
                        Button(
                            onClick = { onQuickDefaultDownload(probeState.url) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("直接嘗試下載")
                        }
                    }
                }

                is ProbeUiState.Ready -> {
                    val media = probeState.result
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!media.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = media.thumbnailUrl,
                                contentDescription = media.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 96.dp, height = 64.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = media.platform.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = media.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subtitle = buildList {
                                media.uploader?.let { add(it) }
                                media.durationSeconds?.let { add(formatDuration(it)) }
                            }.joinToString(" · ")
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    if (media.carouselItems.size > 1) {
                        CarouselMultiSelectSection(
                            media = media,
                            onDownloadSelected = { selected ->
                                onSelectCarouselItems(media, selected)
                            }
                        )
                    } else {
                        Button(
                            onClick = { onQuickDefaultDownload(media.url) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when (media.mediaCategory) {
                                    MediaCategory.PHOTO -> "立即下載原圖照片"
                                    MediaCategory.MIXED -> "立即下載全部影片與照片"
                                    MediaCategory.VIDEO -> if (settings.defaultVideoQuality == VideoQualityPreset.BEST) {
                                        "立即下載原始檔案"
                                    } else {
                                        "依設定 (${settings.defaultVideoQuality.displayName}) 立即下載"
                                    }
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "或選擇指定格式",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        media.formatOptions.forEach { option ->
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clickable { onSelectFormat(media.url, media, option) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        imageVector = when (option.mediaCategory) {
                                            MediaCategory.PHOTO -> Icons.Rounded.Image
                                            MediaCategory.MIXED -> Icons.Rounded.Collections
                                            MediaCategory.VIDEO -> Icons.Rounded.HighQuality
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = option.label,
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = option.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = "下載",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                ProbeUiState.Idle -> Unit
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CarouselMultiSelectSection(
    media: MediaProbeResult,
    onDownloadSelected: (Set<Int>) -> Unit
) {
    val allIndices = remember(media.url, media.carouselItems.size) {
        media.carouselItems.map { it.index }.toSet()
    }
    val videoIndices = remember(media.url, media.carouselItems.size) {
        media.carouselItems.filter { !it.isImage }.map { it.index }.toSet()
    }
    val photoIndices = remember(media.url, media.carouselItems.size) {
        media.carouselItems.filter { it.isImage }.map { it.index }.toSet()
    }
    var selectedIndices by remember(media.url, media.carouselItems.size) {
        mutableStateOf(allIndices)
    }
    val allSelected = selectedIndices.size == allIndices.size

    HorizontalDivider()
    Spacer(modifier = Modifier.height(8.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "勾選要下載的內容 (${selectedIndices.size}/${allIndices.size})",
            style = MaterialTheme.typography.titleSmall
        )
        TextButton(
            onClick = {
                selectedIndices = if (allSelected) emptySet() else allIndices
            }
        ) {
            Text(if (allSelected) "取消全選" else "全選")
        }
    }

    if (videoIndices.isNotEmpty() && photoIndices.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 6.dp)
        ) {
            FilterChip(
                selected = selectedIndices == allIndices,
                onClick = { selectedIndices = allIndices },
                label = { Text("全部 (${allIndices.size})") }
            )
            FilterChip(
                selected = selectedIndices == videoIndices,
                onClick = { selectedIndices = videoIndices },
                label = { Text("只選影片 (${videoIndices.size})") }
            )
            FilterChip(
                selected = selectedIndices == photoIndices,
                onClick = { selectedIndices = photoIndices },
                label = { Text("只選照片 (${photoIndices.size})") }
            )
        }
    }

    Spacer(modifier = Modifier.height(6.dp))

    // Render 3-column grid inside the verticalScroll sheet
    val rows = remember(media.carouselItems) { media.carouselItems.chunked(3) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowItems.forEach { item ->
                    val isSelected = item.index in selectedIndices
                    CarouselSelectableTile(
                        item = item,
                        isSelected = isSelected,
                        onToggle = {
                            selectedIndices = if (isSelected) {
                                selectedIndices - item.index
                            } else {
                                selectedIndices + item.index
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(3 - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(16.dp))

    Button(
        onClick = { onDownloadSelected(selectedIndices) },
        enabled = selectedIndices.isNotEmpty(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(Icons.Rounded.Download, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            if (selectedIndices.isEmpty()) {
                "請至少勾選 1 個項目"
            } else {
                "下載已選取項目 (${selectedIndices.size}/${allIndices.size})"
            }
        )
    }
}

@Composable
private fun CarouselSelectableTile(
    item: CarouselMediaItem,
    isSelected: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(
                width = if (isSelected) 2.5.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onToggle)
    ) {
        if (!item.thumbnailUrl.isNullOrBlank()) {
            AsyncImage(
                model = item.thumbnailUrl,
                contentDescription = "項目 ${item.index + 1}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Subtle dim overlay when unselected
        if (!isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
            )
        }

        // Top-left media type + index pill
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(5.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.65f))
                .padding(horizontal = 5.dp, vertical = 2.dp)
        ) {
            Icon(
                imageVector = if (item.isImage) Icons.Rounded.Image else Icons.Rounded.Videocam,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = "${item.index + 1}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White
            )
        }

        // Top-right selection indicator
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(5.dp)
                .clip(CircleShape)
                .background(
                    if (isSelected) Color.White else Color.Black.copy(alpha = 0.45f)
                )
        ) {
            Icon(
                imageVector = if (isSelected) {
                    Icons.Rounded.CheckCircle
                } else {
                    Icons.Rounded.RadioButtonUnchecked
                },
                contentDescription = if (isSelected) "已選取" else "未選取",
                tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

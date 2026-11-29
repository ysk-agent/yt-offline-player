package dev.moriya.ytplayer.ui

import android.graphics.Bitmap
import android.os.Build
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.moriya.ytplayer.data.LibraryRepository
import dev.moriya.ytplayer.data.VideoEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LibraryScreen(
    videos: List<VideoEntity>,
    channels: List<String>,
    onVideoClick: (VideoEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedChannel by remember { mutableStateOf<String?>(null) }
    val shown = remember(videos, selectedChannel) {
        if (selectedChannel == null) videos else videos.filter { it.channel == selectedChannel }
    }
    Column(modifier.fillMaxSize()) {
        Text(
            "YT Player",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp),
        )
        if (channels.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    FilterChip(
                        selected = selectedChannel == null,
                        onClick = { selectedChannel = null },
                        label = { Text("すべて") },
                    )
                }
                items(channels) { channel ->
                    FilterChip(
                        selected = selectedChannel == channel,
                        onClick = { selectedChannel = channel },
                        label = { Text(channel) },
                    )
                }
            }
        }
        if (shown.isEmpty()) {
            Text(
                "Movies/YT Offline に動画がありません",
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown, key = { it.mediaId }) { video ->
                VideoRow(video, onClick = { onVideoClick(video) })
            }
        }
    }
}

@Composable
private fun VideoRow(video: VideoEntity, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(12.dp, 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Thumbnail(video.mediaId)
        Column(Modifier.weight(1f)) {
            Text(
                video.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = listOfNotNull(
                video.channel,
                video.uploadDate?.let { formatUploadDate(it) },
                formatDuration(video.durationMs),
                if (video.positionMs > 5_000) "途中まで再生" else null,
            ).joinToString(" · ")
            Text(
                sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun Thumbnail(mediaId: Long) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, mediaId) {
        value = withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= 29) {
                runCatching {
                    context.contentResolver.loadThumbnail(
                        LibraryRepository.contentUri(mediaId), Size(320, 180), null
                    )
                }.getOrNull()
            } else {
                null
            }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(
            bmp.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.width(128.dp).height(72.dp),
            contentScale = ContentScale.Crop,
        )
    } else {
        Column(Modifier.width(128.dp).height(72.dp)) {}
    }
}

fun formatDuration(ms: Long): String {
    if (ms <= 0) return ""
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** upload_date arrives as YYYYMMDD (yt-dlp) or an ISO date; show as-is unless YYYYMMDD. */
fun formatUploadDate(raw: String): String =
    if (raw.length == 8 && raw.all { it.isDigit() }) {
        "${raw.substring(0, 4)}/${raw.substring(4, 6)}/${raw.substring(6, 8)}"
    } else {
        raw
    }

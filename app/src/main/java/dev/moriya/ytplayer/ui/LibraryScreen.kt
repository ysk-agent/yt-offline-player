package dev.moriya.ytplayer.ui

import android.graphics.Bitmap
import android.os.Build
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.moriya.ytplayer.data.LibraryRepository
import dev.moriya.ytplayer.data.VideoEntity

@Composable
fun LibraryScreen(
    videos: List<VideoEntity>,
    channels: List<String>,
    selectedChannel: String?,
    onChannelChange: (String?) -> Unit,
    onVideoClick: (VideoEntity) -> Unit,
    modifier: Modifier = Modifier,
    likedIds: Set<Long> = emptySet(),
    tags: List<String> = emptyList(),
    selectedTag: String? = null,
    onTagChange: (String?) -> Unit = {},
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    onPlayRandom: () -> Unit = {},
) {
    val channel = selectedChannel
    val shown = videos

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "YT Player",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 19.sp, fontWeight = FontWeight.Bold,
                ),
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 4.dp),
            )
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = onPlayRandom,
                enabled = videos.isNotEmpty(),
                modifier = Modifier.padding(top = 14.dp),
            ) {
                Text("ランダム再生")
            }
        }
        Text(
            "${videos.size} 本の動画",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
        )
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("タイトル・チャンネルで検索") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                FilterChip(
                    selected = channel == null,
                    onClick = { onChannelChange(null) },
                    label = { Text("すべて") },
                )
            }
            items(channels) { ch ->
                FilterChip(
                    selected = channel == ch,
                    onClick = { onChannelChange(ch) },
                    label = { Text(ch, maxLines = 1) },
                )
            }
        }
        if (tags.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 6.dp),
            ) {
                item {
                    FilterChip(
                        selected = selectedTag == null,
                        onClick = { onTagChange(null) },
                        label = { Text("タグ: すべて") },
                    )
                }
                items(tags) { tag ->
                    FilterChip(
                        selected = selectedTag == tag,
                        onClick = { onTagChange(tag) },
                        label = { Text(tag, maxLines = 1) },
                    )
                }
            }
        }
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (channel == null && selectedTag == null && query.isBlank()) {
                        "Movies/YT Offline に動画がありません"
                    } else {
                        "条件に合う動画がありません"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(shown, key = { it.mediaId }) { video ->
                    VideoRow(video, liked = video.mediaId in likedIds) {
                        onVideoClick(video)
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoRow(video: VideoEntity, liked: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        VideoThumbnail(video)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                video.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            val sub = buildList {
                video.channel?.let { add(it) }
                formatUploadDate(video.uploadDate)?.let { add(it) }
            }.joinToString(" ・ ")
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (video.positionMs > 5_000 || liked) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (video.positionMs > 5_000) {
                        Text(
                            "途中まで再生",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (liked) {
                        if (video.positionMs > 5_000) Spacer(Modifier.width(8.dp))
                        Icon(
                            Icons.Filled.Favorite,
                            contentDescription = "like",
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoThumbnail(video: VideoEntity) {
    val context = LocalContext.current
    val thumb by produceState<Bitmap?>(null, video.mediaId) {
        value = if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                context.contentResolver.loadThumbnail(
                    LibraryRepository.contentUri(video.mediaId),
                    Size(320, 180),
                    null,
                )
            }.getOrNull()
        } else {
            null
        }
    }
    Box(
        Modifier.size(128.dp, 72.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val bmp = thumb
        if (bmp != null) {
            Image(
                bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (video.durationMs > 0) {
            Surface(
                color = Color.Black.copy(alpha = 0.85f),
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
            ) {
                Text(
                    formatDuration(video.durationMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        // Watched-position bar along the thumbnail's bottom edge.
        if (video.durationMs > 0 && video.positionMs > 0 &&
            video.positionMs < video.durationMs - 2_000
        ) {
            val frac = video.positionMs.toFloat() / video.durationMs
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp)
                    .background(Color.White.copy(alpha = 0.35f)),
            ) {
                Box(
                    Modifier.fillMaxWidth(frac).height(3.dp)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** meta.json upload_date is YYYYMMDD. */
private fun formatUploadDate(raw: String?): String? {
    if (raw == null || raw.length != 8 || !raw.all { it.isDigit() }) return raw
    return "${raw.substring(0, 4)}/${raw.substring(4, 6)}/${raw.substring(6, 8)}"
}

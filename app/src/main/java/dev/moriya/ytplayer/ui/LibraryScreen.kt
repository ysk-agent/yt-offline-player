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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
    shelf: List<VideoEntity> = emptyList(),
    onMarkWatched: (VideoEntity) -> Unit = {},
    onResetProgress: (VideoEntity) -> Unit = {},
    onRefresh: () -> Unit = {},
    isRefreshing: Boolean = false,
    watchedOnly: Boolean = false,
    onWatchedOnlyChange: (Boolean) -> Unit = {},
    likedOnly: Boolean = false,
    onLikedOnlyChange: (Boolean) -> Unit = {},
    deletableCount: Int = 0,
    onDeleteWatchedUnliked: () -> Unit = {},
) {
    val channel = selectedChannel
    val shown = videos

    // Explicit list state, hoisted here and never recreated, so a
    // refresh (which only changes the Room-backed list) cannot reset
    // the scroll position. Items already carry stable keys (mediaId).
    val listState = rememberLazyListState()
    val shelfVisible = shelf.isNotEmpty() && channel == null &&
        selectedTag == null && query.isBlank() &&
        !watchedOnly && !likedOnly
    var showDeleteConfirm by remember { mutableStateOf(false) }

    // Anchor preservation across a refresh: when items are inserted
    // or removed ahead of the viewport (a newly downloaded video
    // sorts to the top), LazyListState's index alone would show a
    // different item. Capture the first visible item's key at the
    // moment refresh is triggered, and after the refresh completes
    // scroll back to that same key with the same offset.
    var pendingAnchorKey by remember { mutableStateOf<Any?>(null) }
    var pendingAnchorOffset by remember { mutableStateOf(0) }

    fun currentItemKeys(): List<Any> = buildList {
        if (shelfVisible) add("shelf")
        shown.forEach { add(it.mediaId) }
    }

    fun triggerRefresh() {
        val keys = currentItemKeys()
        pendingAnchorKey = keys.getOrNull(listState.firstVisibleItemIndex)
        pendingAnchorOffset = listState.firstVisibleItemScrollOffset
        onRefresh()
    }

    LaunchedEffect(isRefreshing) {
        if (!isRefreshing && pendingAnchorKey != null) {
            // Let the Room flow deliver the refreshed list first.
            kotlinx.coroutines.delay(80)
            val anchor = pendingAnchorKey
            pendingAnchorKey = null
            if (anchor != null && !listState.isScrollInProgress) {
                val newIndex = currentItemKeys().indexOf(anchor)
                if (newIndex >= 0 &&
                    (newIndex != listState.firstVisibleItemIndex ||
                        listState.firstVisibleItemScrollOffset != pendingAnchorOffset)
                ) {
                    listState.scrollToItem(newIndex, pendingAnchorOffset)
                }
            }
        }
    }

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
            IconButton(
                onClick = { triggerRefresh() },
                enabled = !isRefreshing,
                modifier = Modifier.padding(top = 14.dp),
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = "更新",
                    )
                }
            }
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
        // Watched / favorites toggles, independent of channel,
        // tag and text (Yosuke, 2026-12-22). Favorites are the
        // like signal; there is no separate favorite flag.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = watchedOnly,
                onClick = { onWatchedOnlyChange(!watchedOnly) },
                label = { Text("視聴済み") },
            )
            FilterChip(
                selected = likedOnly,
                onClick = { onLikedOnlyChange(!likedOnly) },
                label = { Text("お気に入り") },
            )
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
        // Bulk delete: the visible list's watched, not-liked
        // items (Yosuke, 2026-12-22). The count is live; the
        // actual file removal runs through the system delete
        // request in MainActivity, after this confirmation.
        if (deletableCount > 0) {
            TextButton(
                onClick = { showDeleteConfirm = true },
                modifier = Modifier.padding(start = 8.dp),
            ) {
                Text(
                    "視聴済みでお気に入りでない ${deletableCount}本を削除",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (showDeleteConfirm) {
            AlertDialog(
                onDismissRequest = { showDeleteConfirm = false },
                title = { Text("動画を削除しますか") },
                text = {
                    Text(
                        "今の表示条件に合う、視聴済みでお気に入りでない " +
                            "${deletableCount}本の動画ファイルを削除します。" +
                            "元に戻せません。",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showDeleteConfirm = false
                        onDeleteWatchedUnliked()
                    }) {
                        Text("削除する", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteConfirm = false }) {
                        Text("キャンセル")
                    }
                },
            )
        }
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (channel == null && selectedTag == null && query.isBlank() &&
                        !watchedOnly && !likedOnly
                    ) {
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
                state = listState,
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                // The resume shelf leads the list when no filter is
                // active (batch 3 H1: the list is a resume shelf).
                if (shelfVisible) {
                    item(key = "shelf") {
                        ShelfSection(
                            shelf = shelf,
                            onVideoClick = onVideoClick,
                            onMarkWatched = onMarkWatched,
                            onResetProgress = onResetProgress,
                        )
                    }
                }
                items(shown, key = { it.mediaId }) { video ->
                    VideoRow(video, liked = video.mediaId in likedIds) {
                        onVideoClick(video)
                    }
                }
            }
        }
    }
}

/** The "continue watching" shelf: in-progress items, newest first. */
@Composable
private fun ShelfSection(
    shelf: List<VideoEntity>,
    onVideoClick: (VideoEntity) -> Unit,
    onMarkWatched: (VideoEntity) -> Unit,
    onResetProgress: (VideoEntity) -> Unit,
) {
    Text(
        "続きから",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp),
    )
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(bottom = 8.dp),
    ) {
        items(shelf, key = { it.mediaId }) { video ->
            ShelfCard(
                video = video,
                onClick = { onVideoClick(video) },
                onMarkWatched = { onMarkWatched(video) },
                onResetProgress = { onResetProgress(video) },
            )
        }
    }
}

@Composable
private fun ShelfCard(
    video: VideoEntity,
    onClick: () -> Unit,
    onMarkWatched: () -> Unit,
    onResetProgress: () -> Unit,
) {
    Column(
        Modifier.width(200.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        ShelfThumbnail(video)
        Spacer(Modifier.height(6.dp))
        Text(
            video.title,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Bold,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        video.channel?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (video.durationMs > 0) {
            Text(
                "あと ${formatDuration(video.durationMs - video.positionMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Row {
            TextButton(onClick = onMarkWatched) { Text("視聴済み") }
            TextButton(onClick = onResetProgress) { Text("最初から") }
        }
    }
}

@Composable
private fun ShelfThumbnail(video: VideoEntity) {
    val context = LocalContext.current
    val thumb by produceState<Bitmap?>(null, video.mediaId) {
        value = if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                context.contentResolver.loadThumbnail(
                    LibraryRepository.contentUri(video.mediaId),
                    Size(400, 225),
                    null,
                )
            }.getOrNull()
        } else {
            null
        }
    }
    Box(
        Modifier.size(184.dp, 104.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface),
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
        if (video.durationMs > 0 && video.positionMs > 0) {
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
            val showProgress = !video.watched && video.positionMs > 5_000
            if (showProgress || liked || video.watched) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (video.watched) {
                        Text(
                            "視聴済み",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (showProgress) {
                        Text(
                            "途中まで再生",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (liked) {
                        if (video.watched || showProgress) {
                            Spacer(Modifier.width(8.dp))
                        }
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
        if (!video.watched && video.durationMs > 0 && video.positionMs > 0 &&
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

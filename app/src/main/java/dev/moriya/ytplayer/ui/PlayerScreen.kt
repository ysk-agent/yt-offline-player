package dev.moriya.ytplayer.ui

import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.ui.PlayerView
import dev.moriya.ytplayer.data.LibraryRepository
import dev.moriya.ytplayer.data.VideoEntity
import kotlinx.coroutines.delay

private val SPEED_PRESETS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

/**
 * Player screen. The Player is the MediaController to PlaybackService,
 * so leaving this screen (back, home, screen off) keeps the audio
 * running; PiP is entered from MainActivity.onUserLeaveHint while this
 * screen is open.
 */
@Composable
fun PlayerScreen(
    video: VideoEntity,
    player: Player?,
    inPip: Boolean,
    onBack: () -> Unit,
    onSavePosition: (Long, Long) -> Unit,
    onPipContextChanged: (open: Boolean, width: Int, height: Int) -> Unit,
) {
    // Start (or switch to) this video once the controller is connected.
    LaunchedEffect(player, video.mediaId) {
        val p = player ?: return@LaunchedEffect
        if (p.currentMediaItem?.mediaId != video.mediaId.toString()) {
            val item = MediaItem.Builder()
                .setMediaId(video.mediaId.toString())
                .setUri(LibraryRepository.contentUri(video.mediaId))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(video.title)
                        .setArtist(video.channel)
                        .build()
                )
                .build()
            p.setMediaItem(item)
            if (video.positionMs > 5_000) p.seekTo(video.positionMs)
            p.prepare()
            p.playWhenReady = true
        }
    }

    // Leaving the screen saves the position but never stops playback.
    DisposableEffect(player, video.mediaId) {
        onDispose {
            val p = player
            if (p != null && p.currentMediaItem?.mediaId == video.mediaId.toString()) {
                val pos = p.currentPosition
                val dur = p.duration
                onSavePosition(video.mediaId, if (dur > 0 && pos >= dur - 2_000) 0 else pos)
            }
            onPipContextChanged(false, 0, 0)
        }
    }

    if (player == null) {
        Text("プレイヤーに接続しています…", modifier = Modifier.padding(16.dp))
        return
    }

    var isPlaying by remember { mutableStateOf(player.isPlaying) }
    var positionMs by remember { mutableLongStateOf(video.positionMs) }
    var durationMs by remember { mutableLongStateOf(video.durationMs) }
    var speed by remember { mutableFloatStateOf(player.playbackParameters.speed) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubPos by remember { mutableFloatStateOf(0f) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    onPipContextChanged(true, videoSize.width, videoSize.height)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) onSavePosition(video.mediaId, 0)
            }
        }
        player.addListener(listener)
        val size = player.videoSize
        if (size.width > 0) onPipContextChanged(true, size.width, size.height)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player) {
        while (true) {
            if (!scrubbing) {
                positionMs = player.currentPosition
                if (player.duration > 0) durationMs = player.duration
            }
            // Chip selection follows the player's actual speed, so a
            // setPlaybackSpeed call that the session drops can never
            // leave the UI claiming a speed that is not in effect.
            speed = player.playbackParameters.speed
            delay(500)
        }
    }

    LaunchedEffect(player) {
        while (true) {
            delay(10_000)
            if (player.currentMediaItem?.mediaId == video.mediaId.toString()) {
                onSavePosition(video.mediaId, player.currentPosition)
            }
        }
    }

    if (inPip) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        return
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
        Row(Modifier.fillMaxWidth()) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
            }
            Column(Modifier.padding(top = 8.dp)) {
                Text(video.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                video.channel?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = {
                if (player.isPlaying) player.pause() else player.play()
            }) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "一時停止" else "再生",
                )
            }
            Text(
                formatDuration(if (scrubbing) scrubPos.toLong() else positionMs),
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            Slider(
                value = if (scrubbing) scrubPos else positionMs.toFloat(),
                onValueChange = {
                    scrubbing = true
                    scrubPos = it
                },
                onValueChangeFinished = {
                    player.seekTo(scrubPos.toLong())
                    positionMs = scrubPos.toLong()
                    scrubbing = false
                },
                valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(),
                modifier = Modifier.weight(1f),
            )
            Text(
                formatDuration(durationMs),
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        LazyRow(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(SPEED_PRESETS) { preset ->
                FilterChip(
                    selected = speed == preset,
                    onClick = { player.setPlaybackSpeed(preset) },
                    label = { Text(if (preset == 1.0f) "1x" else "${preset}x") },
                )
            }
        }
        Text(
            "戻る・ホーム・画面消灯でも再生は続きます（バックグラウンド再生）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp, 8.dp),
        )
    }
}

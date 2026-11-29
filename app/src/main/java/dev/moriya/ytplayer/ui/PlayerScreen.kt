package dev.moriya.ytplayer.ui

import android.graphics.Rect
import android.view.ViewGroup
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.ui.PlayerView
import dev.moriya.ytplayer.data.LibraryRepository
import dev.moriya.ytplayer.data.VideoEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Rate steps cycled by the speed button and the PiP speed action. */
val RATE_STEPS = listOf(1.0f, 1.5f, 1.8f, 2.0f)

fun nextRate(current: Float): Float =
    RATE_STEPS.firstOrNull { it > current + 0.001f } ?: RATE_STEPS.first()

/** yt-client style rate label: 1.0 -> "1", 1.5 -> "1.5". */
fun formatRate(rate: Float): String =
    if (rate == rate.toLong().toFloat()) rate.toLong().toString() else rate.toString()

/** Wall-clock time of day, for the projected end-of-playback. */
private fun formatClock(epochMs: Long): String =
    java.text.SimpleDateFormat("H:mm", java.util.Locale.US)
        .format(java.util.Date(epochMs))

private fun mediaItemFor(entity: VideoEntity): MediaItem = MediaItem.Builder()
    .setMediaId(entity.mediaId.toString())
    .setUri(LibraryRepository.contentUri(entity.mediaId))
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(entity.title)
            .setArtist(entity.channel)
            .build()
    )
    .build()

/**
 * Player screen. Playback runs on the MediaController to
 * PlaybackService, so leaving this screen keeps the audio running.
 *
 * The whole visible library list is handed to the player as a queue,
 * so when a video ends the next one starts automatically. The queue
 * order follows [directionDown]: down = the item below in the library
 * list, up = the item above; toggling rebuilds the queue around the
 * current video at its current position.
 *
 * Audio-only mode disables the video track (the note button, or the
 * PiP minimize action): only the audio is decoded and the surface is
 * replaced by a note placeholder.
 */
@Composable
fun PlayerScreen(
    video: VideoEntity,
    queue: List<VideoEntity>,
    directionDown: Boolean,
    onDirectionChange: (Boolean) -> Unit,
    audioOnly: Boolean,
    onAudioOnlyChange: (Boolean) -> Unit,
    onEnterPip: () -> Unit,
    liked: Boolean,
    likedCount: Int,
    onSetLiked: (Boolean, Long, Double) -> Unit,
    events: List<dev.moriya.ytplayer.data.SignalEventEntity>,
    onEnsureCandidates: (VideoEntity) -> Unit,
    onSelectTag: (VideoEntity, String, Int, String?) -> Unit,
    onAddFreeTag: (VideoEntity, String) -> Unit,
    onRemoveAutoTag: (VideoEntity, String) -> Unit,
    onRemoveManualTag: (VideoEntity, String) -> Unit,
    player: Player?,
    inPip: Boolean,
    onBack: () -> Unit,
    onSavePosition: (Long, Long) -> Unit,
    onPipContextChanged: (Boolean, Int, Int) -> Unit,
    onSourceRectChanged: (Rect) -> Unit,
) {
    var currentId by remember { mutableLongStateOf(video.mediaId) }
    val current = queue.firstOrNull { it.mediaId == currentId } ?: video

    fun orderedQueue(down: Boolean): List<VideoEntity> =
        if (down) queue else queue.reversed()

    fun loadQueue(p: Player, entry: VideoEntity, down: Boolean, startPosMs: Long) {
        val ordered = orderedQueue(down)
        val index = ordered.indexOfFirst { it.mediaId == entry.mediaId }
            .coerceAtLeast(0)
        val wasPlayWhenReady = p.playWhenReady
        p.setMediaItems(ordered.map(::mediaItemFor), index, startPosMs)
        p.prepare()
        p.playWhenReady = wasPlayWhenReady || p.playWhenReady
    }

    // Start (or switch to) the tapped video, as a queue.
    LaunchedEffect(player, video.mediaId) {
        val p = player ?: return@LaunchedEffect
        if (p.currentMediaItem?.mediaId != video.mediaId.toString()) {
            currentId = video.mediaId
            loadQueue(
                p, video, directionDown,
                if (video.positionMs > 5_000) video.positionMs else 0,
            )
            p.playWhenReady = true
        }
    }

    // Audio-only mode disables the video track entirely.
    LaunchedEffect(player, audioOnly) {
        val p = player ?: return@LaunchedEffect
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly)
            .build()
    }

    // Tag candidates are generated (and recorded as presented) the
    // first time a video is opened.
    LaunchedEffect(currentId) {
        onEnsureCandidates(current)
    }

    if (player == null) {
        Text("プレイヤーに接続しています…", modifier = Modifier.padding(16.dp))
        return
    }

    var isPlaying by remember { mutableStateOf(player.isPlaying) }
    var positionMs by remember { mutableLongStateOf(video.positionMs) }
    var durationMs by remember { mutableLongStateOf(video.durationMs) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(player.playbackParameters.speed) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubPos by remember { mutableFloatStateOf(0f) }
    var showTagSheet by remember { mutableStateOf(false) }

    // Tag state for the video on screen, derived from the event log.
    val videoEvents = events.filter {
        it.videoKey == dev.moriya.ytplayer.data.videoKeyOf(current)
    }
    val tagState = dev.moriya.ytplayer.data.deriveTags(
        videoEvents,
        dev.moriya.ytplayer.data.Tagger.AUTO_THRESHOLD,
        dev.moriya.ytplayer.data.Tagger.MODEL,
    )
    val presentedId = videoEvents.lastOrNull {
        it.type == "candidates_presented"
    }?.eventId

    // --- Video-surface gestures (docs/ux-adoption-plan.md v0.1.9) ---
    var pillDir by remember { mutableIntStateOf(0) }
    var pillTotal by remember { mutableIntStateOf(0) }
    var pillStamp by remember { mutableLongStateOf(0L) }
    var boostActive by remember { mutableStateOf(false) }
    var boostBaseSpeed by remember { mutableFloatStateOf(1f) }
    var chromeVisible by remember { mutableStateOf(true) }
    var chromeStamp by remember { mutableLongStateOf(0L) }

    LaunchedEffect(pillStamp) {
        if (pillStamp > 0L) {
            delay(900)
            pillDir = 0
            pillTotal = 0
        }
    }
    LaunchedEffect(currentId) {
        chromeVisible = true
        pillDir = 0
    }
    // Landscape chrome lifecycle: fade ~3 s after the last
    // interaction, only while playing and not scrubbing.
    LaunchedEffect(chromeVisible, chromeStamp, isPlaying, scrubbing) {
        if (chromeVisible && isPlaying && !scrubbing) {
            delay(3_000)
            chromeVisible = false
        }
    }

    fun touchChrome() {
        chromeVisible = true
        chromeStamp = System.currentTimeMillis()
    }

    fun doubleTapSeek(forward: Boolean) {
        val dir = if (forward) 1 else -1
        val now = System.currentTimeMillis()
        pillTotal = if (pillDir == dir && now - pillStamp < 900) {
            pillTotal + 10
        } else {
            10
        }
        pillDir = dir
        pillStamp = now
        val pos = player.currentPosition
        val dur = player.duration
        val target = if (dur > 0) {
            (pos + dir * 10_000).coerceIn(0, dur)
        } else {
            (pos + dir * 10_000).coerceAtLeast(0)
        }
        player.seekTo(target)
        touchChrome()
    }

    fun setBoost(on: Boolean) {
        if (on && !boostActive) {
            boostActive = true
            boostBaseSpeed = player.playbackParameters.speed
            player.setPlaybackSpeed(2.0f)
        } else if (!on && boostActive) {
            boostActive = false
            player.setPlaybackSpeed(boostBaseSpeed)
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing && player.currentMediaItem?.mediaId == currentId.toString()) {
                    val pos = player.currentPosition
                    val dur = player.duration
                    onSavePosition(
                        currentId,
                        if (dur > 0 && pos >= dur - 2_000) 0 else pos,
                    )
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    onPipContextChanged(true, videoSize.width, videoSize.height)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val newId = mediaItem?.mediaId?.toLongOrNull() ?: return
                if (newId == currentId) return
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    // The previous video played to its end.
                    onSavePosition(currentId, 0)
                }
                currentId = newId
                // Resume the newly started video where it left off.
                val entry = queue.firstOrNull { it.mediaId == newId }
                positionMs = entry?.positionMs ?: 0
                if (entry != null && entry.positionMs > 5_000) {
                    player.seekTo(entry.positionMs)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) onSavePosition(currentId, 0)
            }
        }
        player.addListener(listener)
        val size = player.videoSize
        if (size.width > 0) onPipContextChanged(true, size.width, size.height)
        player.currentMediaItem?.mediaId?.toLongOrNull()?.let { currentId = it }
        onDispose {
            // Leaving the screen saves the position but never stops playback.
            if (player.currentMediaItem?.mediaId == currentId.toString()) {
                val pos = player.currentPosition
                val dur = player.duration
                onSavePosition(currentId, if (dur > 0 && pos >= dur - 2_000) 0 else pos)
            }
            player.removeListener(listener)
            onPipContextChanged(false, 0, 0)
        }
    }

    LaunchedEffect(player) {
        while (true) {
            if (!scrubbing) {
                positionMs = player.currentPosition
                if (player.duration > 0) durationMs = player.duration
            }
            bufferedMs = player.bufferedPosition
            // The speed display follows the player's actual speed, so the
            // UI can only claim a speed that is really in effect.
            speed = player.playbackParameters.speed
            delay(500)
        }
    }

    LaunchedEffect(player) {
        while (true) {
            delay(10_000)
            if (player.currentMediaItem?.mediaId == currentId.toString()) {
                onSavePosition(currentId, player.currentPosition)
            }
        }
    }

    if (inPip) {
        // PiP surface: video only, plus a progress bar along the bottom
        // edge and the remaining/total time above its right end. PiP has
        // no seek bar (the platform only allows button actions), so the
        // position is conveyed visually by the bar.
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            PlayerSurface(player, Modifier.fillMaxSize())
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    if (durationMs > 0) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(4.dp),
                        ) {
                            Text(
                                "-${formatDuration((durationMs - positionMs).coerceAtLeast(0))}" +
                                    " / ${formatDuration(durationMs)}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                val frac = if (durationMs > 0) {
                    (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Box(
                    Modifier.fillMaxWidth().height(3.dp)
                        .background(Color.White.copy(alpha = 0.3f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(frac).height(3.dp)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
        return
    }

    val sourceRectModifier = Modifier.onGloballyPositioned { coords ->
        val pos = coords.positionInWindow()
        onSourceRectChanged(
            Rect(
                pos.x.toInt(), pos.y.toInt(),
                (pos.x + coords.size.width).toInt(),
                (pos.y + coords.size.height).toInt(),
            )
        )
    }

    @Composable
    fun controls() {
        SeekBar(
            positionMs = if (scrubbing) scrubPos.toLong() else positionMs,
            durationMs = durationMs,
            bufferedMs = bufferedMs,
            onScrubChange = { target ->
                scrubbing = true
                scrubPos = target
            },
            onScrubFinished = { target ->
                player.seekTo(target)
                positionMs = target
                scrubbing = false
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Audio-only and PiP sit in the left thumb's arc —
            // not at the very edge, which is hard to operate, but
            // ~20-30% in from the left (Yosuke, 2026-11-30,
            // correcting his first "left end" wording; batch-3 H2).
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(140.dp))
                IconButton(onClick = { onAudioOnlyChange(!audioOnly) }) {
                    Icon(
                        Icons.Filled.MusicNote,
                        contentDescription = "音声のみ",
                        tint = if (audioOnly) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
                IconButton(onClick = onEnterPip, enabled = !audioOnly) {
                    Icon(Icons.Filled.PictureInPictureAlt, contentDescription = "PiP")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { player.seekToPreviousMediaItem() }) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "前の動画")
                }
                IconButton(onClick = {
                    if (player.isPlaying) player.pause() else player.play()
                }) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "一時停止" else "再生",
                    )
                }
                IconButton(onClick = { player.seekToNextMediaItem() }) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "次の動画")
                }
                Text(
                    "${formatDuration(if (scrubbing) scrubPos.toLong() else positionMs)}" +
                        " / ${formatDuration(durationMs)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = {
                val next = !directionDown
                onDirectionChange(next)
                loadQueue(player, current, next, player.currentPosition)
            }) {
                Text(
                    if (directionDown) "次: 下方向" else "次: 上方向",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            TextButton(onClick = { player.setPlaybackSpeed(nextRate(speed)) }) {
                Text(
                    "速度 ${formatRate(speed)}x",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }

    @Composable
    fun portraitControls() {
        SeekBar(
            positionMs = if (scrubbing) scrubPos.toLong() else positionMs,
            durationMs = durationMs,
            bufferedMs = bufferedMs,
            onScrubChange = { target ->
                scrubbing = true
                scrubPos = target
            },
            onScrubFinished = { target ->
                player.seekTo(target)
                positionMs = target
                scrubbing = false
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Audio-only and PiP first, inset from the edge into
            // the left thumb's arc (~20-30% from the left; the
            // very edge is hard to operate — Yosuke, 2026-11-30).
            Spacer(Modifier.width(36.dp))
            IconButton(
                onClick = { onAudioOnlyChange(!audioOnly) },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    Icons.Filled.MusicNote,
                    contentDescription = "音声のみ",
                    tint = if (audioOnly) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            IconButton(
                onClick = onEnterPip,
                enabled = !audioOnly,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Filled.PictureInPictureAlt, contentDescription = "PiP")
            }
            IconButton(
                onClick = { player.seekToPreviousMediaItem() },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "前の動画")
            }
            IconButton(
                onClick = { if (player.isPlaying) player.pause() else player.play() },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "一時停止" else "再生",
                )
            }
            IconButton(
                onClick = { player.seekToNextMediaItem() },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Filled.SkipNext, contentDescription = "次の動画")
            }
            Text(
                formatDuration(if (scrubbing) scrubPos.toLong() else positionMs),
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { player.setPlaybackSpeed(nextRate(speed)) }) {
                Text(
                    "速度 ${formatRate(speed)}x",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            // Landscape: the video fills the screen and the controls are
            // overlaid at the bottom inside the safe area. (The portrait
            // column layout overflows a landscape screen, which used to
            // push the seek bar into the system gesture area.)
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (audioOnly) {
                    AudioOnlySurface(Modifier.fillMaxSize())
                } else {
                    PlayerSurface(player, Modifier.fillMaxSize().then(sourceRectModifier))
                    GestureOverlay(
                        onTap = { touchChrome() },
                        onDoubleTapSeek = { doubleTapSeek(it) },
                        onBoostChange = { setBoost(it) },
                        modifier = Modifier.fillMaxSize(),
                    )
                    SeekPill(pillDir, pillTotal)
                    BoostBanner(boostActive)
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = chromeVisible,
                    enter = androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.fadeOut(),
                    modifier = Modifier.align(Alignment.TopStart),
                ) {
                    Row(
                        Modifier.windowInsetsPadding(WindowInsets.systemBars),
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "戻る",
                                tint = Color.White,
                            )
                        }
                        Text(
                            current.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = chromeVisible,
                    enter = androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    Column(
                        Modifier.fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.55f))
                            .windowInsetsPadding(WindowInsets.systemBars)
                            .padding(vertical = 2.dp),
                    ) {
                        controls()
                    }
                }
            }
        } else {
            // Portrait: zones ordered by update frequency, slowest first
            // (docs/vertical-player-ui.md). Zone 1 = stable context,
            // zone 2 = the video below centre, zone 3 = seek + one row
            // of controls at the bottom. The subtitle band belongs
            // between zones 2 and 3 once a subtitle source exists.
            val ordered = orderedQueue(directionDown)
            val queueIndex = ordered.indexOfFirst { it.mediaId == currentId }
            val nextUp = if (queueIndex >= 0) ordered.getOrNull(queueIndex + 1) else null
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
                Column(
                    Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                ) {
                    Row(Modifier.fillMaxWidth()) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "戻る",
                            )
                        }
                    }
                    Text(
                        current.title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 3,
                    )
                    val metaLine = listOfNotNull(
                        current.channel,
                        current.uploadDate?.let { d ->
                            if (d.length == 8) {
                                "${d.substring(0, 4)}/${d.substring(4, 6)}/${d.substring(6, 8)}"
                            } else {
                                d
                            }
                        },
                        if (durationMs > 0) formatDuration(durationMs) else null,
                    ).joinToString(" · ")
                    if (metaLine.isNotEmpty()) {
                        Text(
                            metaLine,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                    // Whole-video position map.
                    val mapFrac = if (durationMs > 0) {
                        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Box(
                        Modifier.fillMaxWidth().height(6.dp)
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant,
                                RoundedCornerShape(3.dp),
                            ),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(mapFrac).height(6.dp)
                                .background(
                                    MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(3.dp),
                                ),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            if (durationMs > 0) {
                                val remainMs =
                                    (durationMs - positionMs).coerceAtLeast(0)
                                val base = "-${formatDuration(remainMs)}" +
                                    " / ${formatDuration(durationMs)}"
                                if (isPlaying && speed > 0f) {
                                    // Projected end of playback: stable
                                    // while playing, moves only on
                                    // pause / seek / speed change.
                                    val endsAt = System.currentTimeMillis() +
                                        (remainMs / speed).toLong()
                                    base + " · 終了 " + formatClock(endsAt)
                                } else {
                                    base
                                }
                            } else {
                                ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (queueIndex >= 0) {
                            Text(
                                "${queueIndex + 1} / ${ordered.size}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "次: ${nextUp?.title ?: "（なし）"}",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            val next = !directionDown
                            onDirectionChange(next)
                            loadQueue(player, current, next, player.currentPosition)
                        }) {
                            Text(
                                if (directionDown) "下方向" else "上方向",
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                onSetLiked(
                                    !liked,
                                    positionMs,
                                    if (durationMs > 0) {
                                        positionMs.toDouble() / durationMs
                                    } else {
                                        0.0
                                    },
                                )
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                if (liked) Icons.Filled.Favorite
                                else Icons.Filled.FavoriteBorder,
                                contentDescription = "like",
                                tint = if (liked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        Text(
                            if (liked) "like済み · 全体で ${likedCount} 件" else "like",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { showTagSheet = true }) {
                            Text("タグ編集", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                    if (tagState.active.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            tagState.manual.forEach { tag ->
                                TagChipView(tag = tag, auto = false)
                            }
                            tagState.auto.forEach { tag ->
                                TagChipView(tag = tag, auto = true)
                            }
                        }
                    }
                }
                if (audioOnly) {
                    AudioOnlySurface(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                } else {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                        PlayerSurface(
                            player,
                            Modifier.fillMaxSize().then(sourceRectModifier),
                        )
                        GestureOverlay(
                            onTap = { },
                            onDoubleTapSeek = { doubleTapSeek(it) },
                            onBoostChange = { setBoost(it) },
                            modifier = Modifier.fillMaxSize(),
                        )
                        SeekPill(pillDir, pillTotal)
                        BoostBanner(boostActive)
                    }
                }
                portraitControls()
            }
        }
    }

    if (showTagSheet) {
        TagSheet(
            tagState = tagState,
            onSelectCandidate = { tag, rank ->
                onSelectTag(current, tag, rank, presentedId)
            },
            onAddFreeTag = { tag -> onAddFreeTag(current, tag) },
            onRemoveAutoTag = { tag -> onRemoveAutoTag(current, tag) },
            onRemoveManualTag = { tag -> onRemoveManualTag(current, tag) },
            onDismiss = { showTagSheet = false },
        )
    }
}

@Composable
private fun TagChipView(
    tag: String,
    auto: Boolean,
    onRemove: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (auto) {
            Color.Transparent
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
        border = if (auto) {
            androidx.compose.foundation.BorderStroke(
                1.dp, MaterialTheme.colorScheme.outline,
            )
        } else {
            null
        },
    ) {
        Row(
            Modifier.padding(start = 8.dp, end = if (onRemove != null) 2.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tag,
                style = MaterialTheme.typography.labelMedium,
                color = if (auto) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
            )
            if (auto) {
                Text(
                    " 自動",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(22.dp)) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "外す",
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TagSheet(
    tagState: dev.moriya.ytplayer.data.DerivedTags,
    onSelectCandidate: (String, Int) -> Unit,
    onAddFreeTag: (String) -> Unit,
    onRemoveAutoTag: (String) -> Unit,
    onRemoveManualTag: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState()
    var freeText by remember { mutableStateOf("") }
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .padding(bottom = 40.dp),
        ) {
            Text("タグ", style = MaterialTheme.typography.titleMedium)
            if (tagState.active.isEmpty()) {
                Text(
                    "まだタグがありません",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                Column(
                    Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    tagState.manual.forEach { tag ->
                        TagChipView(tag = tag, auto = false) {
                            onRemoveManualTag(tag)
                        }
                    }
                    tagState.auto.forEach { tag ->
                        TagChipView(tag = tag, auto = true) {
                            onRemoveAutoTag(tag)
                        }
                    }
                }
            }
            val offered = tagState.candidates.filter {
                it.tag !in tagState.active && it.tag !in tagState.removed
            }
            if (offered.isNotEmpty()) {
                Text(
                    "候補",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
                )
                Row(
                    Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    offered.forEach { c ->
                        val rank = tagState.candidates.indexOfFirst {
                            it.tag == c.tag
                        } + 1
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.clickable {
                                onSelectCandidate(c.tag, rank)
                            },
                        ) {
                            Text(
                                "${c.tag} ${(c.score * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(
                                    horizontal = 8.dp, vertical = 4.dp,
                                ),
                            )
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.OutlinedTextField(
                    value = freeText,
                    onValueChange = { freeText = it },
                    label = { Text("自由入力") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    val t = freeText.trim()
                    if (t.isNotEmpty()) {
                        onAddFreeTag(t)
                        freeText = ""
                    }
                }) {
                    Text("追加")
                }
            }
            if (tagState.removed.isNotEmpty()) {
                Text(
                    "解除した自動タグ: ${tagState.removed.joinToString("、")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

/**
 * Pointer layer over the video: double-tap on the left/right third
 * seeks ∓/±10 s (accumulating, see SeekPill); a press held past
 * ~350 ms boosts playback until release; a plain tap reports via
 * onTap (landscape uses it to reveal the chrome).
 */
@Composable
private fun GestureOverlay(
    onTap: () -> Unit,
    onDoubleTapSeek: (Boolean) -> Unit,
    onBoostChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Box(
        modifier.pointerInput(Unit) {
            detectTapGestures(
                onTap = { onTap() },
                onDoubleTap = { offset ->
                    val third = size.width / 3f
                    when {
                        offset.x < third -> onDoubleTapSeek(false)
                        offset.x > third * 2 -> onDoubleTapSeek(true)
                    }
                },
                onPress = {
                    val job = scope.launch {
                        delay(350)
                        onBoostChange(true)
                    }
                    tryAwaitRelease()
                    job.cancel()
                    onBoostChange(false)
                },
            )
        },
    )
}

/** The accumulated double-tap seek total, shown on the tapped side. */
@Composable
private fun BoxScope.SeekPill(dir: Int, totalSec: Int) {
    if (dir == 0) return
    Surface(
        color = Color.Black.copy(alpha = 0.6f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .align(if (dir < 0) Alignment.CenterStart else Alignment.CenterEnd)
            .padding(horizontal = 28.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (dir < 0) Icons.Filled.Replay10 else Icons.Filled.Forward10,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "${totalSec}秒",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** Shown while a long-press speed boost is active. */
@Composable
private fun BoxScope.BoostBanner(active: Boolean) {
    if (!active) return
    Surface(
        color = Color.Black.copy(alpha = 0.6f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
    ) {
        Text(
            "2x — 長押し中",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun AudioOnlySurface(modifier: Modifier = Modifier) {
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "音声のみ",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PlayerSurface(player: Player, modifier: Modifier = Modifier) {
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
        modifier = modifier,
    )
}

/**
 * Seek bar with a buffered-position layer under the played layer.
 * Tap or drag to seek; the parent shows the scrub position in its time
 * label while scrubbing.
 */
@Composable
private fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    onScrubChange: (Float) -> Unit,
    onScrubFinished: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dur = durationMs.coerceAtLeast(1)
    val frac = (positionMs.toFloat() / dur).coerceIn(0f, 1f)
    val bufFrac = (bufferedMs.toFloat() / dur).coerceIn(0f, 1f)
    val latestPos by rememberUpdatedState(positionMs)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val bufferedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val playedColor = MaterialTheme.colorScheme.primary

    Canvas(
        modifier.height(28.dp)
            .pointerInput(dur) {
                detectTapGestures { off ->
                    val target = (off.x / size.width * dur).coerceIn(0f, dur.toFloat())
                    onScrubChange(target)
                    onScrubFinished(target.toLong())
                }
            }
            .pointerInput(dur) {
                detectHorizontalDragGestures(
                    onDragStart = { off ->
                        onScrubChange((off.x / size.width * dur).coerceIn(0f, dur.toFloat()))
                    },
                    onHorizontalDrag = { change, _ ->
                        onScrubChange(
                            (change.position.x / size.width * dur).coerceIn(0f, dur.toFloat())
                        )
                    },
                    onDragEnd = { onScrubFinished(latestPos) },
                    onDragCancel = { onScrubFinished(latestPos) },
                )
            },
    ) {
        val trackH = 4.dp.toPx()
        val cy = size.height / 2
        val radius = CornerRadius(trackH / 2, trackH / 2)
        drawRoundRect(trackColor, Offset(0f, cy - trackH / 2), Size(size.width, trackH), radius)
        if (bufFrac > 0f) {
            drawRoundRect(
                bufferedColor, Offset(0f, cy - trackH / 2),
                Size(size.width * bufFrac, trackH), radius,
            )
        }
        if (frac > 0f) {
            drawRoundRect(
                playedColor, Offset(0f, cy - trackH / 2),
                Size(size.width * frac, trackH), radius,
            )
        }
        drawCircle(playedColor, radius = 6.dp.toPx(), center = Offset(size.width * frac, cy))
    }
}

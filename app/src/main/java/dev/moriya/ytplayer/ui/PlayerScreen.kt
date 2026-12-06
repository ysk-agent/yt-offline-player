package dev.moriya.ytplayer.ui

import android.graphics.Bitmap
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.ViewGroup
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.PlaylistPlay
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
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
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
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
    likedIds: Set<Long>,
    onSetLiked: (VideoEntity, Boolean, Long, Double) -> Unit,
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
    onMarkWatched: (Long) -> Unit,
    onPipContextChanged: (Boolean, Int, Int) -> Unit,
    onSourceRectChanged: (Rect) -> Unit,
) {
    var currentId by remember { mutableLongStateOf(video.mediaId) }
    val current = queue.firstOrNull { it.mediaId == currentId } ?: video
    // Like state follows the CURRENT video, not the one the player
    // was opened with: deriving it from the start video left the
    // heart showing (and recording against) the first video after
    // a transition (Yosuke's report, 2026-12-01).
    val liked = current.mediaId in likedIds
    val likedCount = likedIds.size
    // The live play order (mediaIds), mirroring the player's
    // timeline. The queue sheet edits this; loadQueue resets it.
    var queueOrder by remember { mutableStateOf<List<Long>>(emptyList()) }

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
        queueOrder = ordered.map { it.mediaId }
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

    // Adopt the player's existing timeline (a restored session, or
    // returning via the mini bar) when no queue was loaded here.
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        if (queueOrder.isEmpty() && p.mediaItemCount > 0) {
            queueOrder = (0 until p.mediaItemCount).mapNotNull {
                p.getMediaItemAt(it).mediaId.toLongOrNull()
            }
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
    var showQueue by remember { mutableStateOf(false) }
    // Autoplay countdown (batch 3 H5: never an ambush). The toggle
    // persists in the same prefs file the service uses for speed.
    val uiContext = LocalContext.current
    var autoplayCountdown by remember {
        mutableStateOf(
            uiContext.getSharedPreferences("ytplayer", android.content.Context.MODE_PRIVATE)
                .getBoolean("autoplay_countdown", true)
        )
    }
    // Silence skipping (Yosuke, 2026-11-30): the toggle lives
    // in the queue sheet next to the autoplay toggle, persists
    // in the same prefs, and flips the service's audio
    // processor live through SilenceSkip.
    var silenceSkip by remember {
        mutableStateOf(
            uiContext.getSharedPreferences("ytplayer", android.content.Context.MODE_PRIVATE)
                .getBoolean("silence_skip", true)
        )
    }
    // Silence thresholds (Yosuke, 2026-12-01): how long a
    // stretch must stay quiet before it is cut, and how quiet
    // counts as silence. Both persist in the same prefs; a
    // change rebuilds the service's player with the new
    // processor parameters via SilenceSkip.reconfigure().
    var silenceMinMs by remember {
        mutableLongStateOf(
            uiContext.getSharedPreferences("ytplayer", android.content.Context.MODE_PRIVATE)
                .getLong("silence_min_ms", 1_500L)
        )
    }
    var silenceLevel by remember {
        mutableIntStateOf(
            // The stored value may still be a v0.2.12 absolute
            // PCM level; SilenceParams maps it to a margin.
            dev.moriya.ytplayer.player.SilenceParams.marginDbForStored(
                uiContext.getSharedPreferences(
                    "ytplayer", android.content.Context.MODE_PRIVATE,
                ).getInt("silence_level", 1024),
            )
        )
    }
    // One switch for silence skipping, shared by the player
    // screen's own button and the queue sheet's toggle so both
    // always show and change the same state.
    val applySilenceSkip: (Boolean) -> Unit = { enabled ->
        silenceSkip = enabled
        uiContext.getSharedPreferences(
            "ytplayer", android.content.Context.MODE_PRIVATE,
        ).edit().putBoolean("silence_skip", enabled).apply()
        dev.moriya.ytplayer.player.SilenceSkip.setEnabled(enabled)
    }
    var countdownNextId by remember { mutableStateOf<Long?>(null) }
    var countdownLeft by remember { mutableFloatStateOf(0f) }
    var countdownArmedFor by remember { mutableLongStateOf(-1L) }
    var countdownSuppressedFor by remember { mutableLongStateOf(-1L) }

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

    // --- Slide-to-seek on the video itself (Yosuke, 2026-11-30) ---
    // Sensitivity: a full-width drag covers 25% of the duration,
    // clamped to 30-300 s per full width so neither short nor
    // very long videos become extreme.
    var slideTargetMs by remember { mutableStateOf<Long?>(null) }
    var slideDeltaMs by remember { mutableLongStateOf(0L) }
    var slideStartMs by remember { mutableLongStateOf(0L) }
    var slideMsPerPx by remember { mutableFloatStateOf(0f) }

    fun slideBegin(widthPx: Int) {
        slideStartMs = player.currentPosition
        val dur = player.duration
        slideMsPerPx = if (dur > 0 && widthPx > 0) {
            val fullWidthMs = (dur * 0.25).coerceIn(30_000.0, 300_000.0)
            (fullWidthMs / widthPx).toFloat()
        } else {
            0f
        }
        slideTargetMs = slideStartMs
        slideDeltaMs = 0L
        touchChrome()
    }

    fun slideDrag(totalDxPx: Float) {
        if (slideMsPerPx <= 0f) return
        val dur = player.duration
        val raw = (slideStartMs + totalDxPx * slideMsPerPx).toLong()
        val target = if (dur > 0) raw.coerceIn(0, dur) else raw.coerceAtLeast(0)
        slideTargetMs = target
        slideDeltaMs = target - slideStartMs
    }

    fun slideEnd(commit: Boolean) {
        if (commit) {
            slideTargetMs?.let {
                player.seekTo(it)
                positionMs = it
            }
        }
        slideTargetMs = null
        slideDeltaMs = 0L
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing && player.currentMediaItem?.mediaId == currentId.toString()) {
                    val pos = player.currentPosition
                    val dur = player.duration
                    if (dur > 0 && pos >= dur - 2_000) {
                        // Paused within the last 2 s: counts as finished.
                        onSavePosition(currentId, 0)
                        onMarkWatched(currentId)
                    } else {
                        onSavePosition(currentId, pos)
                    }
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
                    onMarkWatched(currentId)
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
                if (state == Player.STATE_ENDED) {
                    onSavePosition(currentId, 0)
                    onMarkWatched(currentId)
                }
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
                if (dur > 0 && pos >= dur - 2_000) {
                    onSavePosition(currentId, 0)
                    onMarkWatched(currentId)
                } else {
                    onSavePosition(currentId, pos)
                }
            }
            player.removeListener(listener)
            onPipContextChanged(false, 0, 0)
        }
    }

    val inPipLatest by rememberUpdatedState(inPip)

    // Smooth seek bar: position follows the frame clock instead
    // of the 500 ms poll below (which made the thumb jump in
    // half-second steps — 900 ms of content per step at 1.8x).
    // MediaController.currentPosition interpolates locally, so
    // per-frame reads are smooth and cheap. The loop suspends
    // on its own when no frames are produced (backgrounded).
    LaunchedEffect(player) {
        while (true) {
            withFrameMillis { }
            if (!scrubbing) {
                positionMs = player.currentPosition
            }
            bufferedMs = player.bufferedPosition
        }
    }

    LaunchedEffect(player) {
        while (true) {
            if (!scrubbing && player.duration > 0) durationMs = player.duration
            // The speed display follows the player's actual speed, so the
            // UI can only claim a speed that is really in effect.
            speed = player.playbackParameters.speed
            // Autoplay countdown: arm once the video is well into its
            // body, fire in the last moment, so the transition is
            // announced with time to cancel instead of an ambush.
            // Near the end the loop polls faster: at 500 ms steps a
            // 1.8x playback advances 900 ms of content per poll and
            // can jump clear over the 700 ms fire window (observed
            // on device: the countdown was skipped entirely).
            var pollMs = 500L
            if (autoplayCountdown && !inPipLatest && countdownNextId == null) {
                val idx = queueOrder.indexOf(currentId)
                val dur = player.duration
                val remain = if (dur > 0) dur - player.currentPosition else -1L
                if (idx >= 0 && idx < queueOrder.size - 1 && player.isPlaying) {
                    if (remain in 1..15_000) pollMs = 100L
                    if (remain > 5_000) countdownArmedFor = currentId
                    if (remain in 1..700 && countdownArmedFor == currentId &&
                        countdownSuppressedFor != currentId
                    ) {
                        player.pause()
                        countdownNextId = queueOrder[idx + 1]
                        countdownLeft = 5f
                    }
                }
            }
            delay(pollMs)
        }
    }

    // The countdown itself: reaching zero starts the next video.
    LaunchedEffect(countdownNextId) {
        val target = countdownNextId ?: return@LaunchedEffect
        if (target == currentId) {
            countdownNextId = null
            return@LaunchedEffect
        }
        while (countdownLeft > 0f) {
            delay(100)
            countdownLeft -= 0.1f
        }
        countdownNextId = null
        val idx = queueOrder.indexOf(target)
        if (idx >= 0) {
            player.seekTo(idx, 0)
            player.play()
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

    // Countdown actions, shared by the portrait and landscape cards.
    val countdownPlayNow: () -> Unit = {
        val target = countdownNextId
        countdownNextId = null
        if (target != null) {
            val idx = queueOrder.indexOf(target)
            if (idx >= 0) {
                player.seekTo(idx, 0)
                player.play()
            }
        }
    }
    val countdownCancel: () -> Unit = {
        countdownSuppressedFor = currentId
        countdownNextId = null
    }
    val countdownNext = countdownNextId?.let { id ->
        queue.firstOrNull { it.mediaId == id }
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
                IconButton(onClick = { applySilenceSkip(!silenceSkip) }) {
                    Icon(
                        Icons.Filled.VolumeOff,
                        contentDescription = "無音カット",
                        tint = if (silenceSkip) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
                IconButton(onClick = { showQueue = true }) {
                    Icon(Icons.Filled.PlaylistPlay, contentDescription = "キュー")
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
                onClick = { applySilenceSkip(!silenceSkip) },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    Icons.Filled.VolumeOff,
                    contentDescription = "無音カット",
                    tint = if (silenceSkip) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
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
                        onSlideBegin = { slideBegin(it) },
                        onSlideDrag = { slideDrag(it) },
                        onSlideEnd = { slideEnd(it) },
                        modifier = Modifier.fillMaxSize(),
                    )
                    SeekPill(pillDir, pillTotal)
                    BoostBanner(boostActive)
                    val slideT = slideTargetMs
                    if (slideT != null) {
                        SeekHud(
                            slideT, slideDeltaMs,
                            LibraryRepository.contentUri(current.mediaId),
                        )
                    } else if (scrubbing) {
                        SeekHud(
                            scrubPos.toLong(), null,
                            LibraryRepository.contentUri(current.mediaId),
                        )
                    }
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
                if (countdownNext != null) {
                    Box(
                        Modifier.align(Alignment.BottomCenter)
                            .padding(bottom = 120.dp),
                    ) {
                        CountdownCard(
                            nextTitle = countdownNext.title,
                            secondsLeft = countdownLeft,
                            onPlayNow = countdownPlayNow,
                            onCancel = countdownCancel,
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
            val effectiveOrder = queueOrder.ifEmpty {
                ordered.map { it.mediaId }
            }
            val queueIndex = effectiveOrder.indexOf(currentId)
            val nextUp = if (queueIndex >= 0) {
                effectiveOrder.getOrNull(queueIndex + 1)
                    ?.let { id -> queue.firstOrNull { it.mediaId == id } }
            } else {
                null
            }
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
                                "${queueIndex + 1} / ${effectiveOrder.size}",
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
                        TextButton(onClick = { showQueue = true }) {
                            Text(
                                "キュー",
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
                                    current,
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
                            onSlideBegin = { slideBegin(it) },
                            onSlideDrag = { slideDrag(it) },
                            onSlideEnd = { slideEnd(it) },
                            modifier = Modifier.fillMaxSize(),
                        )
                        SeekPill(pillDir, pillTotal)
                        BoostBanner(boostActive)
                        val slideT = slideTargetMs
                        if (slideT != null) {
                            SeekHud(
                                slideT, slideDeltaMs,
                                LibraryRepository.contentUri(current.mediaId),
                            )
                        } else if (scrubbing) {
                            SeekHud(
                                scrubPos.toLong(), null,
                                LibraryRepository.contentUri(current.mediaId),
                            )
                        }
                    }
                }
                portraitControls()
                if (countdownNext != null) {
                    CountdownCard(
                        nextTitle = countdownNext.title,
                        secondsLeft = countdownLeft,
                        onPlayNow = countdownPlayNow,
                        onCancel = countdownCancel,
                    )
                }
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

    if (showQueue) {
        QueueSheet(
            order = queueOrder.ifEmpty {
                orderedQueue(directionDown).map { it.mediaId }
            },
            entities = queue.associateBy { it.mediaId },
            currentId = currentId,
            autoplayCountdown = autoplayCountdown,
            onAutoplayChange = { enabled ->
                autoplayCountdown = enabled
                uiContext.getSharedPreferences(
                    "ytplayer", android.content.Context.MODE_PRIVATE,
                ).edit().putBoolean("autoplay_countdown", enabled).apply()
            },
            silenceSkip = silenceSkip,
            onSilenceSkipChange = applySilenceSkip,
            silenceMinMs = silenceMinMs,
            onSilenceMinChange = { ms ->
                silenceMinMs = ms
                uiContext.getSharedPreferences(
                    "ytplayer", android.content.Context.MODE_PRIVATE,
                ).edit().putLong("silence_min_ms", ms).apply()
                dev.moriya.ytplayer.player.SilenceSkip.reconfigure()
            },
            silenceLevel = silenceLevel,
            onSilenceLevelChange = { level ->
                silenceLevel = level
                uiContext.getSharedPreferences(
                    "ytplayer", android.content.Context.MODE_PRIVATE,
                ).edit().putInt("silence_level", level).apply()
                dev.moriya.ytplayer.player.SilenceSkip.reconfigure()
            },
            onJump = { id ->
                val idx = queueOrder.indexOf(id)
                if (idx >= 0) {
                    player.seekTo(idx, 0)
                    player.play()
                }
                showQueue = false
            },
            onRemove = { id ->
                val idx = queueOrder.indexOf(id)
                if (idx >= 0) {
                    player.removeMediaItem(idx)
                    queueOrder = queueOrder - id
                    if (id == currentId) {
                        currentId = queueOrder.getOrNull(idx)
                            ?: queueOrder.lastOrNull() ?: currentId
                    }
                }
            },
            onMove = { from, to ->
                player.moveMediaItem(from, to)
                queueOrder = queueOrder.toMutableList().apply {
                    add(to, removeAt(from))
                }
            },
            onDismiss = { showQueue = false },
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

/** The announced next video, with time to cancel (batch 3 H5). */
@Composable
private fun CountdownCard(
    nextTitle: String,
    secondsLeft: Float,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                "次の動画まで ${kotlin.math.ceil(secondsLeft).toInt()} 秒",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                nextTitle,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier.fillMaxWidth().height(4.dp)
                    .padding(top = 2.dp)
                    .background(
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        RoundedCornerShape(2.dp),
                    ),
            ) {
                Box(
                    Modifier.fillMaxWidth(
                        (secondsLeft / 5f).coerceIn(0f, 1f),
                    ).height(4.dp)
                        .background(
                            MaterialTheme.colorScheme.primary,
                            RoundedCornerShape(2.dp),
                        ),
                )
            }
            Row {
                TextButton(onClick = onPlayNow) { Text("今すぐ再生") }
                TextButton(onClick = onCancel) { Text("キャンセル") }
            }
        }
    }
}

/**
 * The queue as a physical list (batch 3 H5): drag the handle to
 * reorder, swipe a row away to remove it, tap to jump. The header
 * carries the autoplay-countdown toggle. Every edit goes straight
 * to the player's timeline, and the service persists the result.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(
    order: List<Long>,
    entities: Map<Long, VideoEntity>,
    currentId: Long,
    autoplayCountdown: Boolean,
    onAutoplayChange: (Boolean) -> Unit,
    silenceSkip: Boolean,
    onSilenceSkipChange: (Boolean) -> Unit,
    silenceMinMs: Long,
    onSilenceMinChange: (Long) -> Unit,
    silenceLevel: Int,
    onSilenceLevelChange: (Int) -> Unit,
    onJump: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState()
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "キュー (${order.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Text("自動再生", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = autoplayCountdown,
                onCheckedChange = onAutoplayChange,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "無音区間をスキップ",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = silenceSkip,
                onCheckedChange = onSilenceSkipChange,
            )
        }
        if (silenceSkip) {
            Text(
                "無音とみなす長さ",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            )
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                dev.moriya.ytplayer.player.SilenceParams.DURATION_OPTIONS
                    .forEach { (ms, label) ->
                        androidx.compose.material3.FilterChip(
                            selected = silenceMinMs == ms,
                            onClick = { onSilenceMinChange(ms) },
                            label = { Text(label) },
                        )
                    }
            }
            Text(
                "無音とみなすしきい値（ノイズフロア相対）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            )
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                dev.moriya.ytplayer.player.SilenceParams.MARGIN_OPTIONS
                    .forEach { (level, label) ->
                        androidx.compose.material3.FilterChip(
                            selected = silenceLevel == level,
                            onClick = { onSilenceLevelChange(level) },
                            label = { Text(label) },
                        )
                    }
            }
        }
        val listState = rememberLazyListState()
        val orderLatest by rememberUpdatedState(order)
        var draggingId by remember { mutableStateOf<Long?>(null) }
        var dragAccum by remember { mutableFloatStateOf(0f) }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                vertical = 8.dp,
            ),
        ) {
            items(order, key = { it }) { id ->
                val entity = entities[id]
                val isCurrent = id == currentId
                val dismissState =
                    androidx.compose.material3.rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            if (value ==
                                androidx.compose.material3.SwipeToDismissBoxValue.EndToStart
                            ) {
                                onRemove(id)
                                true
                            } else {
                                false
                            }
                        },
                    )
                androidx.compose.material3.SwipeToDismissBox(
                    state = dismissState,
                    enableDismissFromStartToEnd = false,
                    backgroundContent = {
                        Box(
                            Modifier.fillMaxSize()
                                .background(Color(0xFF7A2E2E)),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Text(
                                "削除",
                                color = Color.White,
                                modifier = Modifier.padding(end = 16.dp),
                            )
                        }
                    },
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .then(
                                if (isCurrent) {
                                    Modifier.background(
                                        MaterialTheme.colorScheme.primary
                                            .copy(alpha = 0.15f),
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .then(
                                if (draggingId == id) {
                                    Modifier.zIndex(1f).graphicsLayer {
                                        translationY = dragAccum
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .clickable { onJump(id) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.DragHandle,
                            contentDescription = "並び替え",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.pointerInput(id) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        draggingId = id
                                        dragAccum = 0f
                                    },
                                    onDragEnd = {
                                        draggingId = null
                                        dragAccum = 0f
                                    },
                                    onDragCancel = {
                                        draggingId = null
                                        dragAccum = 0f
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragAccum += amount.y
                                        val info = listState.layoutInfo
                                        val mine = info.visibleItemsInfo
                                            .firstOrNull { it.key == id }
                                        if (mine != null) {
                                            val center = mine.offset +
                                                dragAccum + mine.size / 2f
                                            val target = info.visibleItemsInfo
                                                .firstOrNull { item ->
                                                    item.key != id &&
                                                        center >= item.offset &&
                                                        center < item.offset + item.size
                                                }
                                            if (target != null) {
                                                val from =
                                                    orderLatest.indexOf(id)
                                                val to = orderLatest.indexOf(
                                                    target.key as Long,
                                                )
                                                if (from >= 0 && to >= 0 &&
                                                    from != to
                                                ) {
                                                    onMove(from, to)
                                                    dragAccum -=
                                                        (target.offset - mine.offset)
                                                            .toFloat()
                                                }
                                            }
                                        }
                                    },
                                )
                            },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                entity?.title ?: "(不明)",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = listOfNotNull(
                                entity?.channel,
                                entity?.durationMs?.takeIf { it > 0 }
                                    ?.let { formatDuration(it) },
                            ).joinToString(" · ")
                            if (sub.isNotEmpty()) {
                                Text(
                                    sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (isCurrent) {
                            Text(
                                "再生中",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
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
 * Pointer layer over the video. One unified gesture machine keeps
 * the four gestures from misfiring into each other:
 *
 * - Movement past the touch slop claims the gesture: horizontal
 *   dominance starts a slide-seek (any pending or active boost
 *   is cancelled); vertical dominance kills the gesture (there
 *   is deliberately no vertical slide).
 * - A press that stays put for ~350 ms boosts playback until
 *   release; if it starts moving after boosting, the boost ends
 *   and the slide takes over.
 * - A short stationary tap is a tap (onTap fires after the
 *   double-tap window, ~300 ms); two taps inside the window are
 *   a double tap: left/right third seeks ∓/±10 s (accumulating,
 *   see SeekPill), middle third is a no-op.
 */
@Composable
private fun GestureOverlay(
    onTap: () -> Unit,
    onDoubleTapSeek: (Boolean) -> Unit,
    onBoostChange: (Boolean) -> Unit,
    onSlideBegin: (widthPx: Int) -> Unit,
    onSlideDrag: (totalDxPx: Float) -> Unit,
    onSlideEnd: (commit: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Box(
        modifier.pointerInput(Unit) {
            var lastTapUptime = 0L
            var pendingTap: Job? = null
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var mode = 0 // 0 undecided, 1 slide-seek, 2 dead (vertical)
                var boostFired = false
                var released = false
                var upUptime = 0L
                val boostJob = scope.launch {
                    delay(350)
                    if (mode == 0) {
                        boostFired = true
                        onBoostChange(true)
                    }
                }
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: break
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    if (mode == 0 &&
                        (abs(dx) > viewConfiguration.touchSlop ||
                            abs(dy) > viewConfiguration.touchSlop)
                    ) {
                        mode = if (abs(dx) > abs(dy)) 1 else 2
                        boostJob.cancel()
                        if (mode == 1) {
                            if (boostFired) {
                                onBoostChange(false)
                                boostFired = false
                            }
                            onSlideBegin(size.width)
                        }
                    }
                    if (mode == 1) onSlideDrag(dx)
                    if (!change.pressed) {
                        released = true
                        upUptime = change.uptimeMillis
                        break
                    }
                }
                boostJob.cancel()
                if (boostFired) onBoostChange(false)
                when {
                    mode == 1 -> onSlideEnd(released)
                    mode == 2 -> Unit
                    released && upUptime - down.uptimeMillis <= 300 -> {
                        if (pendingTap?.isActive == true &&
                            upUptime - lastTapUptime <= 300
                        ) {
                            pendingTap?.cancel()
                            lastTapUptime = 0L
                            val third = size.width / 3f
                            when {
                                down.position.x < third ->
                                    onDoubleTapSeek(false)
                                down.position.x > third * 2 ->
                                    onDoubleTapSeek(true)
                            }
                        } else {
                            lastTapUptime = upUptime
                            pendingTap = scope.launch {
                                delay(300)
                                onTap()
                            }
                        }
                    }
                }
            }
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

/**
 * Heads-up display while seeking by slide or by the seek bar:
 * the frame at the target position (when one could be read),
 * the target time, and — for slide-seek — the signed delta
 * from where the drag started.
 */
@Composable
private fun BoxScope.SeekHud(targetMs: Long, deltaMs: Long?, uri: Uri) {
    val frame = rememberFrameBitmap(uri, targetMs)
    Column(
        Modifier.align(Alignment.Center)
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (frame != null) {
            Image(
                frame.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(176.dp, 99.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.height(6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                formatDuration(targetMs),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
            )
            if (deltaMs != null && deltaMs != 0L) {
                Spacer(Modifier.width(8.dp))
                Text(
                    (if (deltaMs > 0) "+" else "−") +
                        formatDuration(abs(deltaMs)),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

/**
 * The frame at a position, read with MediaMetadataRetriever.
 * Requests are keyed by whole seconds and briefly delayed, so a
 * fast drag supersedes stale reads instead of queueing them;
 * the previous frame stays on screen while the next one loads.
 */
@Composable
private fun rememberFrameBitmap(uri: Uri, positionMs: Long): Bitmap? {
    val context = LocalContext.current
    val frame by produceState<Bitmap?>(null, uri, positionMs / 1_000) {
        delay(80)
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    retriever.getFrameAtTime(
                        positionMs * 1_000,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    )
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()
        }
        if (loaded != null) value = loaded
    }
    return frame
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

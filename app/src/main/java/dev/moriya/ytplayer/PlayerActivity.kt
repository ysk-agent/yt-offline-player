package dev.moriya.ytplayer

import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import dev.moriya.ytplayer.player.PipBridge
import dev.moriya.ytplayer.player.PipLog
import dev.moriya.ytplayer.player.PlayerConnection
import dev.moriya.ytplayer.ui.AppColors
import dev.moriya.ytplayer.ui.LibraryViewModel
import dev.moriya.ytplayer.ui.PlayerScreen
import dev.moriya.ytplayer.ui.formatRate
import dev.moriya.ytplayer.ui.nextRate

/**
 * The player activity, stacked over [MainActivity] (the library)
 * in the same task. Back from here enters PiP: because the
 * library activity is underneath in the task, the library is
 * what shows behind the PiP window (with a single activity the
 * whole task backgrounded and the launcher showed instead —
 * Yosuke's bug report, 2026-11-30). Expanding the PiP brings
 * this activity back to the full player (the final form
 * confirmed with Yosuke via the UX track, 2026-11-30).
 */
class PlayerActivity : ComponentActivity() {

    private val viewModel: LibraryViewModel by viewModels()
    private lateinit var connection: PlayerConnection

    private var controller by mutableStateOf<Player?>(null)
    private var inPip by mutableStateOf(false)
    private var audioOnly by mutableStateOf(false)

    // Set when the media notification's PiP action brought this
    // activity forward: enter PiP as soon as the player surface
    // is ready (see maybeEnterPip).
    private var enterPipRequested = false

    // What to play, from the launching intent (refreshable via
    // onNewIntent when another video is tapped in the library
    // while this activity sits in PiP).
    private var startId by mutableLongStateOf(-1L)
    private var queueIds by mutableStateOf<List<Long>>(emptyList())
    private var directionDown by mutableStateOf(true)

    // PiP context reported by PlayerScreen (main thread only).
    private var playerScreenOpen = false
    private var videoWidth = 0
    private var videoHeight = 0
    private var videoRect = Rect()

    /** Handles the PiP window's action buttons. */
    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val p = controller ?: return
            when (intent.action) {
                ACTION_PIP_TOGGLE -> if (p.isPlaying) p.pause() else p.play()
                ACTION_PIP_PREV -> p.seekToPrevious()
                ACTION_PIP_NEXT -> p.seekToNext()
                ACTION_PIP_REWIND10 ->
                    p.seekTo((p.currentPosition - 10_000L).coerceAtLeast(0L))
                ACTION_PIP_FORWARD10 -> {
                    val target = p.currentPosition + 10_000L
                    val duration = p.duration
                    p.seekTo(if (duration > 0) target.coerceAtMost(duration) else target)
                }
                ACTION_PIP_SPEED -> p.setPlaybackSpeed(nextRate(p.playbackParameters.speed))
                ACTION_PIP_MINIMIZE -> {
                    // Minimize = audio-only mode: the video track is
                    // disabled (PlayerScreen applies it) and the task
                    // goes to the background, closing the PiP window
                    // while the audio keeps playing.
                    audioOnly = true
                    updatePipParams()
                    moveTaskToBack(true)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readIntent(intent)
        // The media notification's PiP action reaches the living
        // activity through here (PlaybackService falls back to a
        // foreground launch + EXTRA_ENTER_PIP when no handler is
        // registered).
        PipBridge.enterPipHandler = { enterPipNow() }
        connection = PlayerConnection(this)
        connection.connect { c ->
            controller = c
            c.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) = updatePipParams()
                override fun onPlaybackParametersChanged(params: PlaybackParameters) =
                    updatePipParams()
                override fun onMediaItemTransition(
                    mediaItem: androidx.media3.common.MediaItem?,
                    reason: Int,
                ) = updatePipParams()
            })
            maybeEnterPip()
        }
        ContextCompat.registerReceiver(
            this,
            pipReceiver,
            IntentFilter().apply {
                addAction(ACTION_PIP_TOGGLE)
                addAction(ACTION_PIP_PREV)
                addAction(ACTION_PIP_NEXT)
                addAction(ACTION_PIP_REWIND10)
                addAction(ACTION_PIP_FORWARD10)
                addAction(ACTION_PIP_SPEED)
                addAction(ACTION_PIP_MINIMIZE)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            MaterialTheme(colorScheme = AppColors) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    PlayerRoot(
                        viewModel = viewModel,
                        player = controller,
                        inPip = inPip,
                        startId = startId,
                        queueIds = queueIds,
                        directionDown = directionDown,
                        onDirectionChange = { directionDown = it },
                        audioOnly = audioOnly,
                        onAudioOnlyChange = { value ->
                            audioOnly = value
                            updatePipParams()
                        },
                        onEnterPip = { enterPipNow() },
                        onBack = { backToLibrary() },
                        onPipContextChanged = { open, w, h ->
                            if (open != playerScreenOpen ||
                                w != videoWidth || h != videoHeight
                            ) {
                                PipLog.i("pipContext: open=$open video=${w}x$h",
                                )
                            }
                            playerScreenOpen = open
                            videoWidth = w
                            videoHeight = h
                            updatePipParams()
                            maybeEnterPip()
                        },
                        onSourceRectChanged = { rect ->
                            videoRect = rect
                            updatePipParams()
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent) {
        startId = intent.getLongExtra(EXTRA_START_ID, -1L)
        queueIds = intent.getLongArrayExtra(EXTRA_QUEUE_IDS)?.toList() ?: emptyList()
        directionDown = intent.getBooleanExtra(EXTRA_DIRECTION_DOWN, true)
        if (intent.getBooleanExtra(EXTRA_ENTER_PIP, false)) {
            enterPipRequested = true
        }
    }

    override fun onResume() {
        super.onResume()
        maybeEnterPip()
    }

    /** Honour a notification-PiP launch once everything PiP
     *  entry needs (controller, player surface) is in place. */
    private fun maybeEnterPip() {
        if (!enterPipRequested) return
        PipLog.i("maybeEnterPip: controller=${controller != null} " +
                "screenOpen=$playerScreenOpen",
        )
        if (controller == null || !playerScreenOpen) return
        if (enterPipNow()) enterPipRequested = false
    }

    override fun finish() {
        // Report the direction toggle back to the library.
        setResult(
            RESULT_OK,
            Intent().putExtra(EXTRA_DIRECTION_DOWN, directionDown),
        )
        super.finish()
    }

    override fun onDestroy() {
        PipBridge.enterPipHandler = null
        runCatching { unregisterReceiver(pipReceiver) }
        if (isFinishing) connection.disconnect()
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PipLog.i("onUserLeaveHint: sdk=${Build.VERSION.SDK_INT} " +
                "screenOpen=$playerScreenOpen audioOnly=$audioOnly " +
                "item=${controller?.currentMediaItem != null} inPip=$inPip",
        )
        // On Android 12+ the params' autoEnterEnabled handles this.
        if (Build.VERSION.SDK_INT >= 31) return
        val p = controller
        if (playerScreenOpen && p != null && p.currentMediaItem != null && !audioOnly) {
            runCatching { enterPictureInPictureMode(buildPipParams()) }
        }
    }

    /**
     * Back from the player: enter PiP with the library behind
     * it. If PiP is not available (audio-only, nothing loaded),
     * just finish back to the library.
     */
    private fun backToLibrary() {
        val p = controller
        PipLog.i("backToLibrary: item=${p?.currentMediaItem != null} " +
                "audioOnly=$audioOnly inPip=$inPip",
        )
        // The library lives in its own task (the v0.1.12
        // activity split), and nothing guaranteed it was the
        // task behind this one: Yosuke reproduced the back
        // path landing on another app with the PiP floating
        // over it, the library task gone entirely (its
        // resultTo read t-1). Bring the library forward
        // explicitly before entering PiP or finishing, so
        // "back" always lands on the list.
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
            ),
        )
        PipLog.i("backToLibrary: library brought forward")
        if (p?.currentMediaItem != null && !audioOnly) {
            if (!enterPipNow()) {
                PipLog.i("backToLibrary: PiP entry failed -> finish()")
                finish()
            }
        } else {
            PipLog.i("backToLibrary: PiP not applicable -> finish()")
            finish()
        }
    }

    /** Enter PiP right away (the player's PiP button, back-to-library). */
    private fun enterPipNow(): Boolean {
        val p = controller
        if (p == null) {
            PipLog.i("enterPipNow: controller is null -> false")
            return false
        }
        if (p.currentMediaItem == null) {
            PipLog.i("enterPipNow: no current media item -> false")
            return false
        }
        if (audioOnly) {
            PipLog.i("enterPipNow: audioOnly -> false")
            return false
        }
        val result = runCatching {
            enterPictureInPictureMode(buildPipParams())
        }
        result.exceptionOrNull()?.let {
            PipLog.w("enterPipNow: enterPictureInPictureMode threw", it)
        }
        PipLog.i("enterPipNow: result=${result.getOrDefault(false)} " +
                "screenOpen=$playerScreenOpen " +
                "video=${videoWidth}x$videoHeight rect=$videoRect " +
                "playing=${p.isPlaying} state=${p.playbackState}",
        )
        return result.getOrDefault(false)
    }

    private fun pipPendingIntent(action: String, requestCode: Int): android.app.PendingIntent =
        android.app.PendingIntent.getBroadcast(
            this,
            requestCode,
            Intent(action).setPackage(packageName),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                android.app.PendingIntent.FLAG_IMMUTABLE,
        )

    /** PiP params: aspect ratio, source rect, auto-enter, and
     *  the menu actions. The seek buttons exist because the PiP
     *  window's touches belong to the system (tap = menu,
     *  double-tap = resize), so the double-tap seek zones of
     *  the full player cannot work in PiP; menu actions are
     *  the only route (2026-12-05).
     *
     *  The number of actions is capped per device
     *  (getMaxNumPictureInPictureActions; extras are silently
     *  truncated), so the set grows monotonically with the
     *  runtime cap, in the priority order Yosuke set: the
     *  current trio first (play/pause, the speed button whose
     *  icon is the current rate drawn as text — the yt-client
     *  design — and minimize to audio-only; cap 3 keeps
     *  exactly these, his correction 2026-12-06), then -10s,
     *  +10s, prev, next as slots allow. */
    private fun buildPipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        if (videoWidth > 0 && videoHeight > 0) {
            builder.setAspectRatio(
                Rational(videoWidth.coerceIn(1, 2390), videoHeight.coerceIn(1, 1000))
            )
        }
        if (videoRect.width() > 0 && videoRect.height() > 0) {
            builder.setSourceRectHint(videoRect)
        }
        val p = controller
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setAutoEnterEnabled(
                playerScreenOpen && p != null && p.currentMediaItem != null && !audioOnly
            )
        }
        if (p != null) {
            val playing = p.isPlaying
            val toggle = RemoteAction(
                Icon.createWithResource(
                    this,
                    if (playing) android.R.drawable.ic_media_pause
                    else android.R.drawable.ic_media_play,
                ),
                if (playing) "一時停止" else "再生",
                if (playing) "一時停止" else "再生",
                pipPendingIntent(ACTION_PIP_TOGGLE, 1),
            )
            val speed = p.playbackParameters.speed
            val speedAction = RemoteAction(
                Icon.createWithBitmap(textIconBitmap("${formatRate(speed)}x")),
                "速度 ${formatRate(speed)}x",
                "速度 ${formatRate(speed)}x",
                pipPendingIntent(ACTION_PIP_SPEED, 2),
            )
            val rewind = RemoteAction(
                Icon.createWithBitmap(textIconBitmap("-10")),
                "10秒戻る",
                "10秒戻る",
                pipPendingIntent(ACTION_PIP_REWIND10, 4),
            )
            val forward = RemoteAction(
                Icon.createWithBitmap(textIconBitmap("+10")),
                "10秒進む",
                "10秒進む",
                pipPendingIntent(ACTION_PIP_FORWARD10, 5),
            )
            val minimize = RemoteAction(
                Icon.createWithBitmap(minimizeIconBitmap()),
                "音声のみ",
                "音声のみ",
                pipPendingIntent(ACTION_PIP_MINIMIZE, 3),
            )
            val prev = RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_previous),
                "前の動画",
                "前の動画",
                pipPendingIntent(ACTION_PIP_PREV, 6),
            )
            val next = RemoteAction(
                Icon.createWithResource(this, android.R.drawable.ic_media_next),
                "次の動画",
                "次の動画",
                pipPendingIntent(ACTION_PIP_NEXT, 7),
            )
            val actions = when (maxNumPictureInPictureActions) {
                in 0..3 -> listOf(toggle, speedAction, minimize)
                4 -> listOf(rewind, toggle, speedAction, minimize)
                5 -> listOf(rewind, toggle, forward, speedAction, minimize)
                6 -> listOf(prev, rewind, toggle, forward, speedAction, minimize)
                else -> listOf(
                    prev, rewind, toggle, forward, next, speedAction, minimize,
                )
            }
            builder.setActions(actions)
        }
        return builder.build()
    }

    /** A bold underscore glyph (the minimize action's icon). */
    private fun minimizeIconBitmap(): Bitmap {
        val size = 144
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
        }
        canvas.drawRect(size * 0.22f, size * 0.62f, size * 0.78f, size * 0.72f, paint)
        return bmp
    }

    private fun updatePipParams() {
        if (!playerScreenOpen) return
        runCatching { setPictureInPictureParams(buildPipParams()) }
            .onFailure {
                PipLog.w("updatePipParams: setPictureInPictureParams threw", it)
            }
        if (Build.VERSION.SDK_INT >= 31) {
            PipLog.d("updatePipParams: autoEnter=" +
                    "${controller?.currentMediaItem != null && !audioOnly} " +
                    "video=${videoWidth}x$videoHeight",
            )
        }
    }

    /** A label drawn as text on a transparent bitmap (PiP action icon). */
    private fun textIconBitmap(label: String): Bitmap {
        val size = 144
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            textSize = size * 0.44f
            val w = measureText(label)
            if (w > size * 0.94f) textSize *= (size * 0.94f) / w
        }
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(label, size / 2f, y, paint)
        return bmp
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        PipLog.i("onPictureInPictureModeChanged: inPip=$isInPictureInPictureMode")
    }

    companion object {
        // Debug logging for the PiP-entry investigation
        // (Yosuke, 2026-11-30) lives in player/PipLog.kt —
        // plain Log calls are stripped by the release build.

        const val EXTRA_START_ID = "dev.moriya.ytplayer.extra.START_ID"
        const val EXTRA_QUEUE_IDS = "dev.moriya.ytplayer.extra.QUEUE_IDS"
        const val EXTRA_DIRECTION_DOWN = "dev.moriya.ytplayer.extra.DIRECTION_DOWN"
        const val EXTRA_ENTER_PIP = "dev.moriya.ytplayer.extra.ENTER_PIP"

        private const val ACTION_PIP_TOGGLE = "dev.moriya.ytplayer.action.PIP_TOGGLE"
        private const val ACTION_PIP_PREV = "dev.moriya.ytplayer.action.PIP_PREV"
        private const val ACTION_PIP_NEXT = "dev.moriya.ytplayer.action.PIP_NEXT"
        private const val ACTION_PIP_REWIND10 = "dev.moriya.ytplayer.action.PIP_REWIND10"
        private const val ACTION_PIP_FORWARD10 = "dev.moriya.ytplayer.action.PIP_FORWARD10"
        private const val ACTION_PIP_SPEED = "dev.moriya.ytplayer.action.PIP_SPEED"
        private const val ACTION_PIP_MINIMIZE = "dev.moriya.ytplayer.action.PIP_MINIMIZE"

        fun intent(
            context: Context,
            startId: Long,
            queueIds: List<Long>,
            directionDown: Boolean,
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(EXTRA_START_ID, startId)
            putExtra(EXTRA_QUEUE_IDS, queueIds.toLongArray())
            putExtra(EXTRA_DIRECTION_DOWN, directionDown)
        }
    }
}

@Composable
private fun PlayerRoot(
    viewModel: LibraryViewModel,
    player: Player?,
    inPip: Boolean,
    startId: Long,
    queueIds: List<Long>,
    directionDown: Boolean,
    onDirectionChange: (Boolean) -> Unit,
    audioOnly: Boolean,
    onAudioOnlyChange: (Boolean) -> Unit,
    onEnterPip: () -> Unit,
    onBack: () -> Unit,
    onPipContextChanged: (Boolean, Int, Int) -> Unit,
    onSourceRectChanged: (Rect) -> Unit,
) {
    // The system back button takes the same path as the player's
    // back arrow: PiP over the library.
    BackHandler { onBack() }

    val videos by viewModel.videos.collectAsState()
    val likedIds by viewModel.likedMediaIds.collectAsState()
    val signalEvents by viewModel.signalEvents.collectAsState()

    val queue = remember(videos, queueIds) {
        queueIds.mapNotNull { id -> videos.firstOrNull { it.mediaId == id } }
    }
    val entry = queue.firstOrNull { it.mediaId == startId } ?: return

    PlayerScreen(
        video = entry,
        queue = queue,
        directionDown = directionDown,
        onDirectionChange = onDirectionChange,
        audioOnly = audioOnly,
        onAudioOnlyChange = onAudioOnlyChange,
        onEnterPip = onEnterPip,
        likedIds = likedIds,
        onSetLiked = { entity, value, pos, frac ->
            viewModel.setLiked(entity, pos, frac, value)
        },
        events = signalEvents,
        onEnsureCandidates = { entity -> viewModel.ensureCandidates(entity) },
        onSelectTag = { entity, tag, rank, presentedId ->
            viewModel.selectTag(entity, tag, rank, presentedId)
        },
        onAddFreeTag = { entity, tag -> viewModel.addFreeTag(entity, tag) },
        onRemoveAutoTag = { entity, tag -> viewModel.removeAutoTag(entity, tag) },
        onRemoveManualTag = { entity, tag ->
            viewModel.removeManualTag(entity, tag)
        },
        player = player,
        inPip = inPip,
        onBack = onBack,
        onSavePosition = { id, pos -> viewModel.savePosition(id, pos) },
        onMarkWatched = { id -> viewModel.markWatched(id) },
        onPipContextChanged = onPipContextChanged,
        onSourceRectChanged = onSourceRectChanged,
    )
}

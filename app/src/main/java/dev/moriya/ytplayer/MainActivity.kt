package dev.moriya.ytplayer

import android.Manifest
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.app.PendingIntent
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import dev.moriya.ytplayer.data.VideoEntity
import dev.moriya.ytplayer.player.PlayerConnection
import dev.moriya.ytplayer.ui.AppColors
import dev.moriya.ytplayer.ui.LibraryScreen
import dev.moriya.ytplayer.ui.formatRate
import dev.moriya.ytplayer.ui.nextRate
import dev.moriya.ytplayer.ui.LibraryViewModel
import dev.moriya.ytplayer.ui.PlayerScreen

class MainActivity : ComponentActivity() {

    private val viewModel: LibraryViewModel by viewModels()
    private lateinit var connection: PlayerConnection

    private var controller by mutableStateOf<Player?>(null)
    private var inPip by mutableStateOf(false)
    private var audioOnly by mutableStateOf(false)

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
        connection = PlayerConnection(this)
        connection.connect { c ->
            controller = c
            c.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) = updatePipParams()
                override fun onPlaybackParametersChanged(params: PlaybackParameters) =
                    updatePipParams()
            })
        }
        ContextCompat.registerReceiver(
            this,
            pipReceiver,
            IntentFilter().apply {
                addAction(ACTION_PIP_TOGGLE)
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
                    AppRoot(
                        viewModel = viewModel,
                        player = controller,
                        inPip = inPip,
                        onPipContextChanged = { open, w, h ->
                            playerScreenOpen = open
                            videoWidth = w
                            videoHeight = h
                            updatePipParams()
                        },
                        onSourceRectChanged = { rect ->
                            videoRect = rect
                            updatePipParams()
                        },
                        audioOnly = audioOnly,
                        onAudioOnlyChange = { value ->
                            audioOnly = value
                            updatePipParams()
                        },
                        onEnterPip = { enterPipNow() },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipReceiver) }
        if (isFinishing) connection.disconnect()
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // On Android 12+ the params' autoEnterEnabled handles this.
        if (Build.VERSION.SDK_INT >= 31) return
        val p = controller
        if (playerScreenOpen && p != null && p.currentMediaItem != null && !audioOnly) {
            runCatching { enterPictureInPictureMode(buildPipParams()) }
        }
    }

    /** Enter PiP right away (the player's PiP button, back-to-library). */
    private fun enterPipNow() {
        val p = controller ?: return
        if (p.currentMediaItem == null || audioOnly) return
        runCatching { enterPictureInPictureMode(buildPipParams()) }
    }

    private fun pipPendingIntent(action: String, requestCode: Int): android.app.PendingIntent =
        android.app.PendingIntent.getBroadcast(
            this,
            requestCode,
            Intent(action).setPackage(packageName),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                android.app.PendingIntent.FLAG_IMMUTABLE,
        )

    /** PiP params: aspect ratio, source rect, auto-enter, and the two
     *  actions (play/pause, and the speed button whose icon is the
     *  current rate drawn as text — the yt-client design). */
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
                Icon.createWithBitmap(rateIconBitmap(speed)),
                "速度 ${formatRate(speed)}x",
                "速度 ${formatRate(speed)}x",
                pipPendingIntent(ACTION_PIP_SPEED, 2),
            )
            val minimize = RemoteAction(
                Icon.createWithBitmap(minimizeIconBitmap()),
                "音声のみ",
                "音声のみ",
                pipPendingIntent(ACTION_PIP_MINIMIZE, 3),
            )
            builder.setActions(listOf(toggle, speedAction, minimize))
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
    }

    /** The rate drawn as text on a transparent bitmap (PiP action icon). */
    private fun rateIconBitmap(rate: Float): Bitmap {
        val size = 144
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val label = "${formatRate(rate)}x"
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

    private companion object {
        const val ACTION_PIP_TOGGLE = "dev.moriya.ytplayer.action.PIP_TOGGLE"
        const val ACTION_PIP_SPEED = "dev.moriya.ytplayer.action.PIP_SPEED"
        const val ACTION_PIP_MINIMIZE = "dev.moriya.ytplayer.action.PIP_MINIMIZE"
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }
}

@Composable
private fun AppRoot(
    viewModel: LibraryViewModel,
    player: Player?,
    inPip: Boolean,
    onPipContextChanged: (Boolean, Int, Int) -> Unit,
    onSourceRectChanged: (Rect) -> Unit,
    audioOnly: Boolean,
    onAudioOnlyChange: (Boolean) -> Unit,
    onEnterPip: () -> Unit,
) {
    val context = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_VIDEO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { result -> granted = result }

    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(permission)
    }
    LaunchedEffect(granted) {
        if (granted) viewModel.refresh()
    }

    if (!granted) {
        Text(
            "Movies/YT Offline の動画を表示するには、メディアへのアクセス許可が必要です",
            modifier = Modifier.safeDrawingPadding().padding(16.dp),
        )
        return
    }

    val videos by viewModel.videos.collectAsState()
    val channels by viewModel.channels.collectAsState()
    val queue by viewModel.queue.collectAsState()
    val channel by viewModel.selectedChannel.collectAsState()
    val likedIds by viewModel.likedMediaIds.collectAsState()
    val signalEvents by viewModel.signalEvents.collectAsState()
    val query by viewModel.query.collectAsState()
    val selectedTag by viewModel.selectedTag.collectAsState()
    val allTags by viewModel.allTags.collectAsState()
    var selected by remember { mutableStateOf<VideoEntity?>(null) }
    var pipVideo by remember { mutableStateOf<VideoEntity?>(null) }
    var directionDown by remember { mutableStateOf(true) }

    // Back from the player returns to the library AND pops the video
    // into PiP: the activity shrinks to the PiP surface (rendered from
    // pipVideo while inPip), and expanding it lands on the library.
    fun backToLibrary() {
        val cur = selected ?: return
        pipVideo = cur
        onEnterPip()
        selected = null
    }

    // The system back button must return to the library, not finish the
    // activity (playback keeps running in the service either way).
    BackHandler(enabled = selected != null) { backToLibrary() }

    val current = selected ?: if (inPip) pipVideo else null
    if (current == null) {
        Column(Modifier.safeDrawingPadding()) {
            LibraryScreen(
                videos = queue,
                channels = channels,
                selectedChannel = channel,
                onChannelChange = { viewModel.setChannel(it) },
                onVideoClick = { entity ->
                    pipVideo = null
                    selected = entity
                },
                modifier = Modifier.weight(1f),
                likedIds = likedIds,
                tags = allTags,
                selectedTag = selectedTag,
                onTagChange = { viewModel.setTag(it) },
                query = query,
                onQueryChange = { viewModel.setQuery(it) },
                onPlayRandom = {
                    queue.randomOrNull()?.let { entity ->
                        pipVideo = null
                        selected = entity
                    }
                },
            )
            NowPlayingBar(
                player = player,
                videos = videos,
                onOpen = { entity -> selected = entity },
            )
        }
    } else {
        PlayerScreen(
            video = current,
            queue = queue,
            directionDown = directionDown,
            onDirectionChange = { directionDown = it },
            audioOnly = audioOnly,
            onAudioOnlyChange = onAudioOnlyChange,
            onEnterPip = onEnterPip,
            liked = current.mediaId in likedIds,
            likedCount = likedIds.size,
            onSetLiked = { value, pos, frac ->
                viewModel.setLiked(current, pos, frac, value)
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
            onBack = { backToLibrary() },
            onSavePosition = { id, pos -> viewModel.savePosition(id, pos) },
            onPipContextChanged = onPipContextChanged,
            onSourceRectChanged = onSourceRectChanged,
        )
    }
}

/** Mini bar shown in the library while the service is playing something. */
@Composable
private fun NowPlayingBar(
    player: Player?,
    videos: List<VideoEntity>,
    onOpen: (VideoEntity) -> Unit,
) {
    val p = player ?: return
    var title by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(false) }
    var mediaId by remember { mutableStateOf<String?>(null) }

    androidx.compose.runtime.DisposableEffect(p) {
        fun sync() {
            val item = p.currentMediaItem
            title = item?.mediaMetadata?.title?.toString()
            playing = p.isPlaying
            mediaId = item?.mediaId
        }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = sync()
            override fun onMediaItemTransition(
                mediaItem: androidx.media3.common.MediaItem?,
                reason: Int,
            ) = sync()
        }
        p.addListener(listener)
        sync()
        onDispose { p.removeListener(listener) }
    }

    val t = title ?: return
    val entity = videos.firstOrNull { it.mediaId.toString() == mediaId }
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(enabled = entity != null) { entity?.let(onOpen) }
                .padding(12.dp, 6.dp),
        ) {
            IconButton(onClick = { if (p.isPlaying) p.pause() else p.play() }) {
                Icon(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (playing) "一時停止" else "再生",
                )
            }
            Text(
                "再生中: $t",
                modifier = Modifier.padding(top = 10.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

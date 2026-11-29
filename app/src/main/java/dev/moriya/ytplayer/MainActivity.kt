package dev.moriya.ytplayer

import android.Manifest
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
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
import androidx.media3.common.Player
import dev.moriya.ytplayer.data.VideoEntity
import dev.moriya.ytplayer.player.PlayerConnection
import dev.moriya.ytplayer.ui.AppColors
import dev.moriya.ytplayer.ui.LibraryScreen
import dev.moriya.ytplayer.ui.LibraryViewModel
import dev.moriya.ytplayer.ui.PlayerScreen

class MainActivity : ComponentActivity() {

    private val viewModel: LibraryViewModel by viewModels()
    private lateinit var connection: PlayerConnection

    private var controller by mutableStateOf<Player?>(null)
    private var inPip by mutableStateOf(false)

    // PiP context reported by PlayerScreen (main thread only).
    private var playerScreenOpen = false
    private var videoWidth = 0
    private var videoHeight = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        connection = PlayerConnection(this)
        connection.connect { controller = it }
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
                        },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) connection.disconnect()
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val p = controller
        if (playerScreenOpen && p != null && p.isPlaying && videoWidth > 0 && videoHeight > 0) {
            val ratio = Rational(
                videoWidth.coerceIn(1, 2390), videoHeight.coerceIn(1, 1000)
            )
            runCatching {
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder().setAspectRatio(ratio).build()
                )
            }
        }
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
    var selected by remember { mutableStateOf<VideoEntity?>(null) }

    // The system back button must return to the library, not finish the
    // activity (playback keeps running in the service either way).
    BackHandler(enabled = selected != null) { selected = null }

    val current = selected
    if (current == null) {
        Column(Modifier.safeDrawingPadding()) {
            LibraryScreen(
                videos, channels,
                onVideoClick = { selected = it },
                modifier = Modifier.weight(1f),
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
            player = player,
            inPip = inPip,
            onBack = { selected = null },
            onSavePosition = { id, pos -> viewModel.savePosition(id, pos) },
            onPipContextChanged = onPipContextChanged,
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

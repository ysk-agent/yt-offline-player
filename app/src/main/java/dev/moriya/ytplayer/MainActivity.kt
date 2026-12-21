package dev.moriya.ytplayer

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.media3.common.Player
import dev.moriya.ytplayer.data.LibraryRepository
import dev.moriya.ytplayer.data.VideoEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import dev.moriya.ytplayer.player.PlayerConnection
import dev.moriya.ytplayer.ui.AppColors
import dev.moriya.ytplayer.ui.LibraryScreen
import dev.moriya.ytplayer.ui.LibraryViewModel

/**
 * The library activity. The player lives in [PlayerActivity],
 * stacked on top of this one in the same task: that is what lets
 * back-from-player enter PiP with the library visible behind the
 * PiP window instead of the launcher (Yosuke's bug report,
 * 2026-11-30 — with a single activity, entering PiP backgrounds
 * the whole task and the home screen shows behind the PiP).
 */
class MainActivity : ComponentActivity() {

    private val viewModel: LibraryViewModel by viewModels()
    private lateinit var connection: PlayerConnection

    private var controller by mutableStateOf<Player?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        connection = PlayerConnection(this)
        connection.connect { c -> controller = c }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            MaterialTheme(colorScheme = AppColors) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    LibraryRoot(
                        viewModel = viewModel,
                        player = controller,
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) connection.disconnect()
        super.onDestroy()
    }
}

@Composable
private fun LibraryRoot(
    viewModel: LibraryViewModel,
    player: Player?,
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
    val shelf by viewModel.shelf.collectAsState()
    val channel by viewModel.selectedChannel.collectAsState()
    val likedIds by viewModel.likedMediaIds.collectAsState()
    val query by viewModel.query.collectAsState()
    val selectedTag by viewModel.selectedTag.collectAsState()
    val allTags by viewModel.allTags.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val watchedOnly by viewModel.watchedOnly.collectAsState()
    val likedOnly by viewModel.likedOnly.collectAsState()
    val deletable by viewModel.deletable.collectAsState()
    var directionDown by remember { mutableStateOf(true) }

    // Bulk delete (Yosuke, 2026-12-22): the files live in
    // MediaStore under another app's ownership, so Android 11+
    // requires the system delete request — the user confirms
    // once more in the system dialog, and only then are the
    // files removed. A refresh drops their Room rows (the
    // repository already deletes index rows for files gone
    // from MediaStore). The currently playing item is excluded:
    // deleting the file under the player would break playback.
    // Older Android deletes directly instead.
    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) viewModel.refresh()
    }
    val deleteScope = rememberCoroutineScope()
    fun deleteWatchedUnliked() {
        val playingId = player?.currentMediaItem?.mediaId?.toLongOrNull()
        val targets = deletable.filter { it.mediaId != playingId }
        if (targets.isEmpty()) return
        val uris = targets.map { LibraryRepository.contentUri(it.mediaId) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val request = MediaStore.createDeleteRequest(
                context.contentResolver, uris,
            )
            deleteLauncher.launch(
                IntentSenderRequest.Builder(request.intentSender).build()
            )
        } else {
            deleteScope.launch(Dispatchers.IO) {
                uris.forEach { uri ->
                    runCatching { context.contentResolver.delete(uri, null, null) }
                }
                viewModel.refresh()
            }
        }
    }

    // The player reports its direction toggle back on finish, so
    // the next open starts from the last-used direction (the
    // single-activity version kept it in one shared state).
    val playerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        result.data
            ?.getBooleanExtra(PlayerActivity.EXTRA_DIRECTION_DOWN, true)
            ?.let { directionDown = it }
    }

    // Open the player activity on top of the library, handing it
    // the visible (filtered) list as its queue.
    fun openPlayer(entity: VideoEntity, queueOverride: List<Long>? = null) {
        playerLauncher.launch(
            PlayerActivity.intent(
                context = context,
                startId = entity.mediaId,
                queueIds = queueOverride ?: queue.map { it.mediaId },
                directionDown = directionDown,
            )
        )
    }

    Column(Modifier.safeDrawingPadding()) {
        LibraryScreen(
            videos = queue,
            channels = channels,
            selectedChannel = channel,
            onChannelChange = { viewModel.setChannel(it) },
            onVideoClick = { entity -> openPlayer(entity) },
            modifier = Modifier.weight(1f),
            likedIds = likedIds,
            tags = allTags,
            selectedTag = selectedTag,
            onTagChange = { viewModel.setTag(it) },
            query = query,
            onQueryChange = { viewModel.setQuery(it) },
            onPlayRandom = {
                queue.randomOrNull()?.let { entity -> openPlayer(entity) }
            },
            shelf = shelf,
            onMarkWatched = { entity -> viewModel.markWatched(entity.mediaId) },
            onResetProgress = { entity ->
                viewModel.resetProgress(entity.mediaId)
            },
            onRefresh = { viewModel.refresh() },
            isRefreshing = isRefreshing,
            watchedOnly = watchedOnly,
            onWatchedOnlyChange = { viewModel.setWatchedOnly(it) },
            likedOnly = likedOnly,
            onLikedOnlyChange = { viewModel.setLikedOnly(it) },
            deletableCount = deletable.size,
            onDeleteWatchedUnliked = { deleteWatchedUnliked() },
        )
        NowPlayingBar(
            player = player,
            videos = videos,
            onOpen = { entity ->
                // Returning to the player keeps the live (possibly
                // reordered) queue, not the library's list order.
                val live = player?.let { p ->
                    (0 until p.mediaItemCount).mapNotNull {
                        p.getMediaItemAt(it).mediaId.toLongOrNull()
                    }
                } ?: emptyList()
                openPlayer(entity, live.ifEmpty { null })
            },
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

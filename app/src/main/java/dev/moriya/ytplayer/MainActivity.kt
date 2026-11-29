package dev.moriya.ytplayer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.moriya.ytplayer.data.VideoEntity
import dev.moriya.ytplayer.ui.LibraryScreen
import dev.moriya.ytplayer.ui.LibraryViewModel
import dev.moriya.ytplayer.ui.PlayerScreen

class MainActivity : ComponentActivity() {

    private val viewModel: LibraryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                AppRoot(viewModel)
            }
        }
    }
}

@Composable
private fun AppRoot(viewModel: LibraryViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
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
            modifier = Modifier.padding(16.dp),
        )
        return
    }

    val videos by viewModel.videos.collectAsState()
    val channels by viewModel.channels.collectAsState()
    var selected by remember { mutableStateOf<VideoEntity?>(null) }

    val current = selected
    if (current == null) {
        LibraryScreen(videos, channels, onVideoClick = { selected = it })
    } else {
        PlayerScreen(
            video = current,
            onBack = { selected = null },
            onSavePosition = { id, pos -> viewModel.savePosition(id, pos) },
        )
    }
}

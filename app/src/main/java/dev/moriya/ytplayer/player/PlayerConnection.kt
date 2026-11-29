package dev.moriya.ytplayer.player

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

/**
 * Holds the UI's MediaController to PlaybackService. The controller is
 * a Player, so the screens are written against the Player interface and
 * playback keeps running in the service when the UI disconnects.
 */
class PlayerConnection(context: Context) {

    private val appContext = context.applicationContext
    private var future: ListenableFuture<MediaController>? = null

    var controller: MediaController? = null
        private set

    fun connect(onConnected: (Player) -> Unit) {
        if (controller != null) {
            onConnected(controller!!)
            return
        }
        val token = SessionToken(
            appContext, ComponentName(appContext, PlaybackService::class.java)
        )
        val f = MediaController.Builder(appContext, token).buildAsync()
        future = f
        f.addListener({
            runCatching { f.get() }.getOrNull()?.let {
                controller = it
                onConnected(it)
            }
        }, MoreExecutors.directExecutor())
    }

    fun disconnect() {
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
    }
}

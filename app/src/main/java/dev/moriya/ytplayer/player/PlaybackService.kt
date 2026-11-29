package dev.moriya.ytplayer.player

import android.content.Intent
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Owns the ExoPlayer so playback continues with the screen off or the
 * app in the background. The UI talks to it through a MediaController;
 * MediaSessionService provides the media notification (foreground
 * service, type mediaPlayback) while playing.
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()
        // The chosen rate persists across restarts (yt-client does the
        // same with its user rate) and is re-applied to the player here.
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        player.setPlaybackSpeed(prefs.getFloat(KEY_SPEED, 1.0f))
        player.addListener(object : Player.Listener {
            override fun onPlaybackParametersChanged(params: PlaybackParameters) {
                prefs.edit().putFloat(KEY_SPEED, params.speed).apply()
            }
        })
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private companion object {
        const val PREFS = "ytplayer"
        const val KEY_SPEED = "speed"
    }
}

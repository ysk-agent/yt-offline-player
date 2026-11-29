package dev.moriya.ytplayer.player

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.moriya.ytplayer.data.IndexDb
import dev.moriya.ytplayer.data.LibraryRepository
import kotlinx.coroutines.runBlocking

/**
 * Owns the ExoPlayer so playback continues with the screen off or the
 * app in the background. The UI talks to it through a MediaController;
 * MediaSessionService provides the media notification (foreground
 * service, type mediaPlayback) while playing.
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    /**
     * Set while a per-channel remembered speed is being applied,
     * so the parameters listener does not record the application
     * itself as a fresh user choice.
     */
    private var applyingChannelSpeed = false

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()
        // The chosen rate persists across restarts (yt-client does the
        // same with its user rate) and is re-applied to the player here.
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        player.setPlaybackSpeed(prefs.getFloat(KEY_SPEED, 1.0f))
        player.addListener(object : Player.Listener {
            override fun onPlaybackParametersChanged(params: PlaybackParameters) {
                if (applyingChannelSpeed) {
                    // Applying a channel's remembered speed is not
                    // a user choice: neither the global default nor
                    // any channel memory moves.
                    applyingChannelSpeed = false
                    return
                }
                // A user-chosen speed (speed button, PiP action,
                // long-press boost) updates the global default and
                // becomes the current channel's memory (batch 3
                // H3: speed is remembered per channel).
                val edit = prefs.edit().putFloat(KEY_SPEED, params.speed)
                currentChannel(player)?.let {
                    edit.putFloat(channelKey(it), params.speed)
                }
                edit.apply()
            }
        })
        // The queue is explicit and physical (batch 3 H5): persist
        // the timeline on every change, and restore it when the
        // service is recreated, so an edited queue survives the
        // process. Positions themselves live in the Room index.
        val persistQueue = {
            val ids = (0 until player.mediaItemCount).joinToString(",") {
                player.getMediaItemAt(it).mediaId
            }
            prefs.edit()
                .putString(KEY_QUEUE, ids)
                .putInt(KEY_QUEUE_INDEX, player.currentMediaItemIndex)
                .apply()
        }
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                persistQueue()
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int,
            ) {
                persistQueue()
                // Per-channel speed memory: a channel the user
                // has set a speed on before starts at that speed;
                // other channels keep whatever speed is current.
                val channel = mediaItem?.mediaMetadata?.artist
                    ?.toString()?.takeIf { it.isNotBlank() } ?: return
                val saved = prefs.getFloat(channelKey(channel), Float.NaN)
                if (!saved.isNaN() &&
                    saved != player.playbackParameters.speed
                ) {
                    applyingChannelSpeed = true
                    player.setPlaybackSpeed(saved)
                }
            }
        })
        mediaSession = MediaSession.Builder(this, player).build()
        val savedIds = prefs.getString(KEY_QUEUE, null)
            ?.split(",")
            ?.mapNotNull { it.toLongOrNull() }
            ?: emptyList()
        if (savedIds.isNotEmpty()) {
            val startIndex = prefs.getInt(KEY_QUEUE_INDEX, 0)
                .coerceIn(0, savedIds.size - 1)
            Thread {
                val rows = runCatching {
                    runBlocking {
                        IndexDb.get(this@PlaybackService).videos().all()
                            .associateBy { it.mediaId }
                    }
                }.getOrDefault(emptyMap())
                val startPos = rows[savedIds[startIndex]]?.positionMs ?: 0L
                Handler(Looper.getMainLooper()).post {
                    if (player.mediaItemCount == 0) {
                        player.setMediaItems(
                            savedIds.map { id ->
                                MediaItem.Builder()
                                    .setMediaId(id.toString())
                                    .setUri(LibraryRepository.contentUri(id))
                                    .setMediaMetadata(
                                        MediaMetadata.Builder()
                                            .setTitle(rows[id]?.title)
                                            .setArtist(rows[id]?.channel)
                                            .build()
                                    )
                                    .build()
                            },
                            startIndex,
                            if (startPos > 5_000) startPos else 0L,
                        )
                        player.prepare()
                        player.playWhenReady = false
                    }
                }
            }.start()
        }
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
        const val KEY_QUEUE = "queue_ids"
        const val KEY_QUEUE_INDEX = "queue_index"

        fun channelKey(channel: String) = "speed_ch:$channel"

        fun currentChannel(player: Player): String? =
            player.currentMediaItem?.mediaMetadata?.artist
                ?.toString()?.takeIf { it.isNotBlank() }
    }
}

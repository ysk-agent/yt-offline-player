package dev.moriya.ytplayer.player

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.moriya.ytplayer.PlayerActivity
import dev.moriya.ytplayer.R
import dev.moriya.ytplayer.data.IndexDb
import dev.moriya.ytplayer.data.LibraryRepository
import dev.moriya.ytplayer.ui.formatRate
import dev.moriya.ytplayer.ui.nextRate
import kotlinx.coroutines.runBlocking

/**
 * Owns the ExoPlayer so playback continues with the screen off or the
 * app in the background. The UI talks to it through a MediaController;
 * MediaSessionService provides the media notification (foreground
 * service, type mediaPlayback) while playing.
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    /** The current player; swapped by [rebuildPlayer] when the
     * silence parameters change (they are constructor-only). */
    private var exoPlayer: ExoPlayer? = null

    /**
     * Set while a per-channel remembered speed is being applied,
     * so the parameters listener does not record the application
     * itself as a fresh user choice.
     */
    private var applyingChannelSpeed = false

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val player = buildPlayer(prefs)
        exoPlayer = player
        attachListeners(player, prefs)
        // The UI's silence controls reach the current player
        // through SilenceSkip: on/off flips the sink-native flag
        // on whichever player is current, and a threshold change
        // rebuilds the player with the new parameters.
        SilenceSkip.applier = { enabled ->
            exoPlayer?.setSkipSilenceEnabled(enabled)
        }
        SilenceSkip.reconfigurer = { rebuildPlayer() }
        mediaSession = MediaSession.Builder(this, player)
            .setCallback(SessionCallback())
            .build()
        updateButtonPreferences(player.playbackParameters.speed)
        restoreQueue(player, prefs)
    }

    /**
     * Builds a player whose audio sink carries the silence
     * processor as the chain's DESIGNATED silence processor
     * (v0.2.11: a user processor's trims are invisible to the
     * sink's position mapping and desync audio from video).
     * The processor's parameters come from [prefs] — the UI's
     * threshold controls write them there and trigger
     * [rebuildPlayer], since the parameters are
     * constructor-only.
     */
    private fun buildPlayer(prefs: SharedPreferences): ExoPlayer {
        // Adaptive silence detection (v0.2.13): the noise
        // floor is estimated from the recent audio itself and
        // the cut threshold is floor + margin, replacing the
        // fixed absolute dB level — quiet speech in a quiet
        // recording was cut, and pauses in a noisy recording
        // were never detected, under the fixed threshold.
        val silenceProcessor = AdaptiveSilenceProcessor(
            minimumSilenceDurationUs =
                prefs.getLong(KEY_SILENCE_MIN_MS, DEFAULT_SILENCE_MIN_MS) * 1_000L,
            marginDb = SilenceParams.marginDbForStored(
                prefs.getInt(KEY_SILENCE_LEVEL, DEFAULT_SILENCE_LEVEL),
            ).toFloat(),
        )
        val processorChain = AdaptiveAudioProcessorChain(silenceProcessor)
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder()
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(
                    enableAudioTrackPlaybackParams
                )
                .setAudioProcessorChain(processorChain)
                .build()
        }
        val player = ExoPlayer.Builder(this)
            .setRenderersFactory(renderersFactory)
            // Pause when the audio output goes away (earphones
            // unplugged, Bluetooth disconnected): the system's
            // AUDIO_BECOMING_NOISY intent. ExoPlayer leaves this
            // off by default, so without it playback continued
            // through the speaker (Yosuke, 2026-12-07).
            .setHandleAudioBecomingNoisy(true)
            .build()
        // The persisted on/off choice goes through the player's
        // sink-native skip-silence flag (the UI toggle follows
        // the same path via SilenceSkip).
        player.setSkipSilenceEnabled(prefs.getBoolean(KEY_SILENCE_SKIP, true))
        // The chosen rate persists across restarts (yt-client
        // does the same with its user rate) and is re-applied
        // to the player here.
        player.setPlaybackSpeed(prefs.getFloat(KEY_SPEED, 1.0f))
        return player
    }

    private fun attachListeners(player: ExoPlayer, prefs: SharedPreferences) {
        player.addListener(object : Player.Listener {
            override fun onPlaybackParametersChanged(params: PlaybackParameters) {
                // The notification's speed button always shows
                // the current rate, whatever changed it.
                updateButtonPreferences(params.speed)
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
        // Playback-state tracing (Yosuke, 2026-11-30): a video
        // was seen flapping between play and pause with the
        // position frozen. The logcat window had already
        // rotated by the time it was reported, so every state
        // transition is logged through PipLog (tag YtPip) —
        // playWhenReady with its change reason separates a
        // focus fight from a buffering stall, and the
        // suppression reason names transient audio focus loss.
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                PipLog.i(
                    "isPlaying=$isPlaying state=${player.playbackState} " +
                        "suppression=${player.playbackSuppressionReason} " +
                        "pos=${player.currentPosition}",
                )
            }

            override fun onPlayWhenReadyChanged(
                playWhenReady: Boolean,
                reason: Int,
            ) {
                PipLog.i("playWhenReady=$playWhenReady reason=$reason")
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                PipLog.i(
                    "playbackState=$playbackState " +
                        "pos=${player.currentPosition}",
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                PipLog.w(
                    "playerError: ${error.errorCodeName} ${error.message}",
                    error,
                )
            }
        })
    }

    /** Restores the persisted queue onto the first player. */
    private fun restoreQueue(player: ExoPlayer, prefs: SharedPreferences) {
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

    /**
     * Swaps in a freshly built player (the silence parameters
     * currently in prefs), preserving the timeline, position,
     * play state and speed. MediaSession.setPlayer keeps every
     * controller (UI, notification) attached to the same
     * session, so the swap is invisible outside a brief
     * re-buffer.
     */
    private fun rebuildPlayer() {
        val session = mediaSession ?: return
        val old = exoPlayer ?: return
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val items = (0 until old.mediaItemCount).map {
            old.getMediaItemAt(it)
        }
        val index = old.currentMediaItemIndex
        val position = old.currentPosition
        val playWhenReady = old.playWhenReady
        val speed = old.playbackParameters.speed
        val fresh = buildPlayer(prefs)
        attachListeners(fresh, prefs)
        if (items.isNotEmpty()) {
            fresh.setMediaItems(items, index, position)
            fresh.prepare()
        }
        fresh.setPlaybackSpeed(speed)
        fresh.playWhenReady = playWhenReady
        exoPlayer = fresh
        session.setPlayer(fresh)
        updateButtonPreferences(speed)
        old.release()
        PipLog.i(
            "rebuildPlayer: minMs=" +
                prefs.getLong(KEY_SILENCE_MIN_MS, DEFAULT_SILENCE_MIN_MS) +
                " level=" +
                prefs.getInt(KEY_SILENCE_LEVEL, DEFAULT_SILENCE_LEVEL),
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    /**
     * Session commands behind the media notification's custom
     * buttons (Yosuke, 2026-11-30): enter PiP, and cycle the
     * playback speed. As session commands they also surface in
     * the lock-screen media controls. The button preferences
     * carry the labels — the speed button's name shows the
     * current rate and is refreshed on every speed change.
     */
    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(ACTION_ENTER_PIP, Bundle.EMPTY))
                .add(SessionCommand(ACTION_CYCLE_SPEED, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            PipLog.i("onCustomCommand: ${customCommand.customAction}")
            when (customCommand.customAction) {
                ACTION_ENTER_PIP -> requestEnterPip()
                ACTION_CYCLE_SPEED -> {
                    val p = session.player
                    p.setPlaybackSpeed(nextRate(p.playbackParameters.speed))
                }
            }
            return Futures.immediateFuture(
                SessionResult(SessionResult.RESULT_SUCCESS)
            )
        }
    }

    private fun updateButtonPreferences(speed: Float) {
        val session = mediaSession ?: return
        val pip = CommandButton.Builder()
            .setSessionCommand(SessionCommand(ACTION_ENTER_PIP, Bundle.EMPTY))
            .setIconResId(R.drawable.ic_pip)
            .setDisplayName("PiP")
            .setEnabled(true)
            .build()
        val speedButton = CommandButton.Builder()
            .setSessionCommand(SessionCommand(ACTION_CYCLE_SPEED, Bundle.EMPTY))
            .setIconResId(R.drawable.ic_speed)
            .setDisplayName("速度 ${formatRate(speed)}x")
            .setEnabled(true)
            .build()
        runCatching {
            session.setMediaButtonPreferences(ImmutableList.of(pip, speedButton))
        }
    }

    /**
     * The notification's PiP action. PiP entry is an activity
     * operation: if the player activity is alive it enters PiP
     * directly through [PipBridge]; otherwise (app in the
     * background) the activity is brought forward carrying an
     * enter-PiP extra and enters PiP as it resumes.
     */
    private fun requestEnterPip() {
        val handled = PipBridge.enterPipHandler?.invoke()
        PipLog.i("requestEnterPip: bridge handler result=$handled")
        if (handled == true) return
        val player = mediaSession?.player
        val current = player?.currentMediaItem
        val startId = current?.mediaId?.toLongOrNull()
        if (player == null || current == null || startId == null) {
            PipLog.i("requestEnterPip: no player/item to launch " +
                    "(player=${player != null}, item=${current != null})",
            )
            return
        }
        val ids = (0 until player.mediaItemCount).mapNotNull {
            player.getMediaItemAt(it).mediaId.toLongOrNull()
        }
        val intent = PlayerActivity.intent(this, startId, ids, true)
            .putExtra(PlayerActivity.EXTRA_ENTER_PIP, true)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        val launched = runCatching { startActivity(intent) }
        launched.exceptionOrNull()?.let {
            PipLog.w("requestEnterPip: startActivity threw", it)
        }
        PipLog.i("requestEnterPip: fallback launch ok=${launched.isSuccess}")
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        SilenceSkip.applier = null
        SilenceSkip.reconfigurer = null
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

        const val ACTION_ENTER_PIP = "dev.moriya.ytplayer.action.ENTER_PIP"
        const val ACTION_CYCLE_SPEED = "dev.moriya.ytplayer.action.CYCLE_SPEED"

        const val KEY_SILENCE_SKIP = "silence_skip"
        const val KEY_SILENCE_MIN_MS = SilenceParams.KEY_MIN_MS
        const val KEY_SILENCE_LEVEL = SilenceParams.KEY_LEVEL
        const val DEFAULT_SILENCE_MIN_MS = 1_500L
        // Legacy absolute level (v0.2.12); SilenceParams maps
        // it onto the margin scale.
        const val DEFAULT_SILENCE_LEVEL = 1024

        fun channelKey(channel: String) = "speed_ch:$channel"

        fun currentChannel(player: Player): String? =
            player.currentMediaItem?.mediaMetadata?.artist
                ?.toString()?.takeIf { it.isNotBlank() }
    }
}

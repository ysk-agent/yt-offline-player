package dev.moriya.ytplayer.player

/**
 * In-process channel from [PlaybackService] to the living
 * [dev.moriya.ytplayer.PlayerActivity], used by the media
 * notification's PiP action (Yosuke, 2026-11-30): entering PiP
 * is an activity operation, but the command arrives at the
 * session in the service. The activity registers its handler
 * while it exists and clears it on destroy; when no handler is
 * registered (or it declines), the service falls back to
 * bringing the activity forward with an enter-PiP extra.
 * Main thread only.
 */
object PipBridge {
    var enterPipHandler: (() -> Boolean)? = null
}

package dev.moriya.ytplayer.player

/**
 * In-process bridge from the player UI's silence-skip toggle to
 * [PlaybackService]'s player. The service installs [applier],
 * which forwards to `Player.setSkipSilenceEnabled` — the toggle
 * must go through the player/sink, never to a bare processor.
 *
 * Why (v0.2.11, Yosuke's A/V desync report): v0.2.4 passed a
 * SilenceSkippingAudioProcessor as a *user* audio processor via
 * `setAudioProcessors`. Media3's DefaultAudioSink accounts
 * skipped silence only for the processor chain's *designated*
 * silence processor (`DefaultAudioProcessorChain
 * .getSkippedOutputFrameCount`, verified in the media3-exoplayer
 * 1.5.1 sources), so frames trimmed by a user processor never
 * entered the sink's media-position mapping. The player clock
 * (and with it the video) lagged the audible audio by the
 * cumulative trimmed duration — desync growing with every
 * silent stretch. The fix registers the custom-parameter
 * processor as the chain's designated silence processor and
 * toggles it through the sink-native path.
 */
object SilenceSkip {
    @Volatile
    var applier: ((Boolean) -> Unit)? = null

    fun setEnabled(enabled: Boolean) {
        applier?.invoke(enabled)
    }
}

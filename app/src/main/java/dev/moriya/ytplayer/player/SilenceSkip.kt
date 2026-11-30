package dev.moriya.ytplayer.player

import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor

/**
 * In-process handle on the [SilenceSkippingAudioProcessor]
 * inside [PlaybackService]'s audio sink, so the player UI's
 * toggle can enable/disable it live (Yosuke, 2026-11-30:
 * silence detection to tighten autoplay). The persisted
 * on/off choice lives in SharedPreferences; the service
 * applies it when it builds the processor.
 */
object SilenceSkip {
    @Volatile
    var processor: SilenceSkippingAudioProcessor? = null

    fun setEnabled(enabled: Boolean) {
        processor?.setEnabled(enabled)
    }
}

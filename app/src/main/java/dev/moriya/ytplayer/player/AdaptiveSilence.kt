package dev.moriya.ytplayer.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.audio.SonicAudioProcessor
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Silence-cut parameters shared by the service (which builds
 * the processor) and the player UI (which renders the chips).
 * Since v0.2.13 the level setting is a RELATIVE margin above
 * the estimated noise floor, not an absolute dB threshold;
 * values stored by v0.2.12 and earlier (PCM levels 512..4096)
 * are mapped onto the margin scale by [marginDbForStored].
 */
object SilenceParams {
    const val KEY_MIN_MS = "silence_min_ms"
    const val KEY_LEVEL = "silence_level"

    val DURATION_OPTIONS: List<Pair<Long, String>> = listOf(
        500L to "0.5秒", 1_000L to "1秒", 1_500L to "1.5秒",
        2_000L to "2秒", 3_000L to "3秒", 5_000L to "5秒",
    )

    /** (margin dB above the noise floor, chip label). */
    val MARGIN_OPTIONS: List<Pair<Int, String>> = listOf(
        6 to "フロア+6dB", 10 to "フロア+10dB",
        14 to "フロア+14dB", 20 to "フロア+20dB",
    )

    const val DEFAULT_MARGIN_DB = 10

    fun marginDbForStored(stored: Int): Int = when (stored) {
        // Legacy absolute PCM thresholds (v0.2.12 and earlier),
        // mapped by position onto the margin scale.
        512 -> 6
        1024 -> 10
        2048 -> 14
        4096 -> 20
        6, 10, 14, 20 -> stored
        else -> DEFAULT_MARGIN_DB
    }
}

/**
 * The pure decision core of the adaptive silence cut: fed one
 * 10 ms chunk at a time with the chunk's RMS level, it emits
 * the chunks that survive and counts the chunks it drops.
 * No Android or Media3 types, so the state machine is unit
 * testable on the JVM.
 *
 * Detection is adaptive (Yosuke's direction via the UX track,
 * 2026-12-02): the noise floor is the 10th percentile of the
 * last ~30 s of chunk levels, clamped to [-60, -30] dBFS, and
 * a chunk counts as silence below floor + margin, with a
 * hysteresis band for leaving silence. The fixed absolute
 * threshold it replaces cut quiet speech in quiet recordings
 * (floor far below the threshold) and never fired in noisy
 * recordings (floor above the threshold).
 *
 * Trimming keeps the compressed run within [keepChunks]:
 * the head of the run is emitted as-is (its first frames are
 * the natural pre-hangover), the middle is dropped, and the
 * last [hangoverChunks] before sound resumes are re-emitted
 * as post-hangover, so word onsets/offsets are not clipped.
 */
class SilenceTrimCore(
    private val minChunks: Int,
    private val keepChunks: Int,
    private val hangoverChunks: Int,
    private val marginDb: Float,
    private val hysteresisDb: Float = 4f,
) {
    var skippedChunks: Long = 0
        private set

    var floorDb: Float = FALLBACK_FLOOR_DB
        private set

    private val history = FloatArray(HISTORY_CHUNKS)
    private var historyPos = 0
    private var historyCount = 0
    private var sinceRecompute = 0

    private var inSilence = false
    private var runChunks = 0
    private var emittedThisRun = 0
    private val pending = ArrayDeque<ByteArray>()
    private val tail = ArrayDeque<ByteArray>()

    fun onChunk(rmsDb: Float, chunk: ByteArray, emit: (ByteArray) -> Unit) {
        pushHistory(rmsDb)
        val enterThreshold = floorDb + marginDb
        val silent = if (inSilence) {
            rmsDb < enterThreshold + hysteresisDb
        } else {
            rmsDb < enterThreshold
        }
        if (!silent) {
            inSilence = false
            flushRun(emit)
            emit(chunk)
            return
        }
        inSilence = true
        runChunks++
        if (runChunks <= minChunks) {
            pending.addLast(chunk)
            return
        }
        // The run is confirmed long: emit the kept head from
        // the buffered start of the run, then divert the rest
        // through the hangover tail (older chunks are dropped
        // for good and counted as skipped).
        val headTarget = (keepChunks - hangoverChunks).coerceAtLeast(0)
        while (emittedThisRun < headTarget && pending.isNotEmpty()) {
            emit(pending.removeFirst())
            emittedThisRun++
        }
        while (pending.isNotEmpty()) {
            pushTail(pending.removeFirst())
        }
        pushTail(chunk)
    }

    fun endOfStream(emit: (ByteArray) -> Unit) {
        flushRun(emit)
    }

    fun reset() {
        pending.clear()
        tail.clear()
        inSilence = false
        runChunks = 0
        emittedThisRun = 0
        skippedChunks = 0
    }

    private fun pushTail(chunk: ByteArray) {
        if (hangoverChunks <= 0) {
            skippedChunks++
            return
        }
        if (tail.size >= hangoverChunks) {
            tail.removeFirst()
            skippedChunks++
        }
        tail.addLast(chunk)
    }

    private fun flushRun(emit: (ByteArray) -> Unit) {
        while (pending.isNotEmpty()) emit(pending.removeFirst())
        while (tail.isNotEmpty()) emit(tail.removeFirst())
        runChunks = 0
        emittedThisRun = 0
    }

    private fun pushHistory(rmsDb: Float) {
        history[historyPos] = rmsDb
        historyPos = (historyPos + 1) % history.size
        if (historyCount < history.size) historyCount++
        if (++sinceRecompute >= RECOMPUTE_EVERY && historyCount >= MIN_HISTORY) {
            sinceRecompute = 0
            val copy = history.copyOf(historyCount)
            copy.sort()
            val idx = (copy.size * 0.10f).toInt().coerceIn(0, copy.size - 1)
            floorDb = copy[idx].coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)
        }
    }

    companion object {
        const val HISTORY_CHUNKS = 3_000 // ~30 s at 10 ms
        const val RECOMPUTE_EVERY = 100 // ~1 s
        const val MIN_HISTORY = 500 // ~5 s before the floor is trusted
        const val FALLBACK_FLOOR_DB = -45f
        const val MIN_FLOOR_DB = -60f
        const val MAX_FLOOR_DB = -30f
    }
}

/**
 * Media3 wrapper around [SilenceTrimCore]: computes per-chunk
 * RMS from PCM16 input and feeds the core. It sits in the
 * chain's designated silence slot (see
 * [AdaptiveAudioProcessorChain]) so the sink's position
 * mapping counts its skipped frames — the v0.2.11 desync
 * lesson applies to any trimming processor, not just the
 * stock one.
 */
class AdaptiveSilenceProcessor(
    private val minimumSilenceDurationUs: Long,
    private val marginDb: Float,
    private val maxSilenceToKeepDurationUs: Long = 500_000L,
) : BaseAudioProcessor() {

    @Volatile
    private var enabled = false

    private var core: SilenceTrimCore? = null
    private var framesPerChunk = 0
    private var chunkBytes = 0
    private var bytesPerFrame = 0
    private var partial = ByteArray(0)
    private var partialFilled = 0
    private val out = ByteArrayOutputStream()

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
    }

    fun getSkippedFrames(): Long =
        (core?.skippedChunks ?: 0L) * framesPerChunk

    override fun isActive(): Boolean = super.isActive() && enabled

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat,
    ): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.sampleRate == C.INDEX_UNSET
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun onFlush() {
        if (isActive()) {
            val format = inputAudioFormat
            bytesPerFrame = format.channelCount * 2
            framesPerChunk = (format.sampleRate / 100).coerceAtLeast(1)
            chunkBytes = framesPerChunk * bytesPerFrame
            val chunkUs = framesPerChunk * 1_000_000L / format.sampleRate
            core = SilenceTrimCore(
                minChunks = (minimumSilenceDurationUs / chunkUs).toInt()
                    .coerceAtLeast(1),
                keepChunks = (maxSilenceToKeepDurationUs / chunkUs).toInt()
                    .coerceAtLeast(1),
                hangoverChunks = (HANGOVER_US / chunkUs).toInt()
                    .coerceAtLeast(0),
                marginDb = marginDb,
            )
            partial = ByteArray(chunkBytes)
        }
        partialFilled = 0
        out.reset()
    }

    override fun onReset() {
        enabled = false
        core = null
        partialFilled = 0
        out.reset()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val activeCore = core
        if (activeCore == null || chunkBytes == 0) {
            // Not configured for active processing; drain input
            // so the pipeline never stalls.
            inputBuffer.position(inputBuffer.limit())
            return
        }
        while (inputBuffer.hasRemaining() && !hasPendingOutput()) {
            val take = minOf(
                chunkBytes - partialFilled,
                inputBuffer.remaining(),
            )
            inputBuffer.get(partial, partialFilled, take)
            partialFilled += take
            if (partialFilled == chunkBytes) {
                val full = partial
                partial = ByteArray(chunkBytes)
                partialFilled = 0
                activeCore.onChunk(rmsDb(full), full) { chunk ->
                    out.write(chunk)
                }
                flushOut()
            }
        }
    }

    override fun onQueueEndOfStream() {
        val activeCore = core ?: return
        if (partialFilled > 0) {
            val last = partial.copyOf(partialFilled)
            partialFilled = 0
            activeCore.onChunk(rmsDb(last), last) { chunk ->
                out.write(chunk)
            }
        }
        activeCore.endOfStream { chunk -> out.write(chunk) }
        // At end of stream the sink has drained prior output,
        // so hand over whatever remains unconditionally.
        if (out.size() > 0) {
            val buffer = replaceOutputBuffer(out.size())
            buffer.put(out.toByteArray())
            buffer.flip()
            out.reset()
        }
    }

    private fun flushOut() {
        if (out.size() > 0 && !hasPendingOutput()) {
            val buffer = replaceOutputBuffer(out.size())
            buffer.put(out.toByteArray())
            buffer.flip()
            out.reset()
        }
    }

    /** RMS level of a PCM16 chunk in dBFS, clamped to -90. */
    private fun rmsDb(chunk: ByteArray): Float {
        var sumSquares = 0.0
        var samples = 0
        var i = 0
        while (i + 1 < chunk.size) {
            val sample = (chunk[i].toInt() and 0xFF) or
                (chunk[i + 1].toInt() shl 8)
            val signed = if (sample >= 0x8000) sample - 0x10000 else sample
            sumSquares += signed.toDouble() * signed.toDouble()
            samples++
            i += 2
        }
        if (samples == 0) return -90f
        val rms = sqrt(sumSquares / samples) / 32768.0
        if (rms <= 0.0) return -90f
        return (20.0 * log10(rms)).toFloat().coerceAtLeast(-90f)
    }

    companion object {
        const val HANGOVER_US = 150_000L
    }
}

/**
 * The processor chain for the player: the adaptive silence
 * processor in the designated silence slot, then Sonic for
 * speed. Mirrors DefaultAudioProcessorChain's semantics, but
 * [getSkippedOutputFrameCount] reports the adaptive
 * processor's trims so the sink's position mapping (and A/V
 * sync) stays exact.
 */
class AdaptiveAudioProcessorChain(
    private val silenceProcessor: AdaptiveSilenceProcessor,
) : AudioProcessorChain {
    private val sonicAudioProcessor = SonicAudioProcessor()

    override fun getAudioProcessors(): Array<AudioProcessor> =
        arrayOf(silenceProcessor, sonicAudioProcessor)

    override fun applyPlaybackParameters(
        playbackParameters: PlaybackParameters,
    ): PlaybackParameters {
        sonicAudioProcessor.setSpeed(playbackParameters.speed)
        sonicAudioProcessor.setPitch(playbackParameters.pitch)
        return playbackParameters
    }

    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
        silenceProcessor.setEnabled(skipSilenceEnabled)
        return skipSilenceEnabled
    }

    override fun getMediaDuration(playoutDuration: Long): Long =
        if (sonicAudioProcessor.isActive()) {
            sonicAudioProcessor.getMediaDuration(playoutDuration)
        } else {
            playoutDuration
        }

    override fun getSkippedOutputFrameCount(): Long =
        silenceProcessor.getSkippedFrames()
}

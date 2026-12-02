package dev.moriya.ytplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the adaptive silence-trim state machine.
 * Chunks are 1-byte arrays whose byte is a sequence id, so the
 * emitted stream can be asserted exactly.
 */
class SilenceTrimCoreTest {

    private class Feeder(val core: SilenceTrimCore) {
        val emitted = mutableListOf<Int>()
        private var nextId = 0

        fun feed(rmsDb: Float, count: Int = 1) {
            repeat(count) {
                val id = nextId++
                core.onChunk(rmsDb, byteArrayOf(id.toByte())) {
                    emitted.add(it[0].toInt())
                }
            }
        }

        fun endOfStream() {
            core.endOfStream { emitted.add(it[0].toInt()) }
        }
    }

    private fun core(
        min: Int = 5,
        keep: Int = 4,
        hangover: Int = 1,
        margin: Float = 10f,
    ) = SilenceTrimCore(
        minChunks = min,
        keepChunks = keep,
        hangoverChunks = hangover,
        marginDb = margin,
    )

    @Test
    fun shortSilenceIsNotTrimmed() {
        val f = Feeder(core())
        f.feed(-15f, 2) // sound
        f.feed(-70f, 3) // silence, below the minimum run
        f.feed(-15f, 1) // sound
        assertEquals(6, f.emitted.size)
        assertEquals(0L, f.core.skippedChunks)
    }

    @Test
    fun longSilenceIsTrimmedToKeep() {
        val f = Feeder(core())
        f.feed(-15f, 1)
        f.feed(-70f, 20)
        f.feed(-15f, 1)
        // 1 sound + keep(4) silence + 1 sound; the rest skipped.
        assertEquals(6, f.emitted.size)
        assertEquals(16L, f.core.skippedChunks)
    }

    @Test
    fun trailingSilenceIsTrimmedAtEndOfStream() {
        val f = Feeder(core())
        f.feed(-15f, 1)
        f.feed(-70f, 20)
        f.endOfStream()
        assertEquals(1 + 4, f.emitted.size)
        assertEquals(16L, f.core.skippedChunks)
    }

    @Test
    fun floorAdaptsSoPausesInNoisyAudioAreDetected() {
        val f = Feeder(core())
        // A noisy recording: its pauses sit at -25 dBFS, above
        // any sane fixed threshold, with speech at -10 dBFS.
        // Feeding that mix teaches the floor estimator
        // (10th percentile -> the pause level, clamped at -30),
        // after which a pause with no speech blips is detected
        // and trimmed. (A constant -25 stream would itself be
        // the floor and indistinguishable from a pause.)
        repeat(60) {
            f.feed(-25f, 9)
            f.feed(-10f, 1)
        }
        assertTrue(f.core.floorDb <= -30f)
        val emittedBefore = f.emitted.size
        val skippedBefore = f.core.skippedChunks
        f.feed(-25f, 10) // a pause at the floor level
        f.feed(-10f, 1) // speech resumes
        assertEquals(4 + 1, f.emitted.size - emittedBefore)
        assertEquals(6L, f.core.skippedChunks - skippedBefore)
    }

    @Test
    fun quietSpeechAboveAdaptedFloorIsNotCut() {
        val f = Feeder(core())
        // A very quiet recording: floor near -50 dBFS.
        f.feed(-50f, 600)
        assertTrue(f.core.floorDb < -40f)
        f.feed(-15f, 1) // a sound blip closes the open silence run
        val emittedBefore = f.emitted.size
        val skippedBefore = f.core.skippedChunks
        // Speech at -35 dBFS is far below the old fixed -30 dB
        // cut level in absolute terms, but it is 15 dB above
        // this recording's floor, so it must pass as sound,
        // immediately (not buffered as candidate silence).
        f.feed(-35f, 3)
        assertEquals(3, f.emitted.size - emittedBefore)
        assertEquals(0L, f.core.skippedChunks - skippedBefore)
    }

    @Test
    fun hysteresisBandKeepsClassificationStable() {
        val f = Feeder(core())
        // Fallback floor -45, margin 10: enter at -35, exit at -31.
        f.feed(-15f, 1) // sound
        f.feed(-33f, 1) // in the band, not yet silence: sound
        assertEquals(2, f.emitted.size)
        f.feed(-36f, 1) // below enter: silence starts (buffered)
        f.feed(-33f, 1) // in the band, still silence (buffered)
        assertEquals(2, f.emitted.size)
        f.feed(-29f, 1) // above exit: sound; run of 2 flushes whole
        assertEquals(5, f.emitted.size)
        assertEquals(0L, f.core.skippedChunks)
    }
}

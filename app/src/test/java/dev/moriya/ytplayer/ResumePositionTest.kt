package dev.moriya.ytplayer

import dev.moriya.ytplayer.data.VideoEntity
import dev.moriya.ytplayer.ui.resumePositionMs
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumePositionTest {
    private fun video(positionMs: Long, durationMs: Long) = VideoEntity(
        mediaId = 1,
        videoId = "v",
        title = "t",
        channel = "c",
        channelId = null,
        uploadDate = null,
        url = null,
        formatId = null,
        durationMs = durationMs,
        downloadedAt = null,
        sizeBytes = 0,
        dateModifiedSec = 0,
        hasMeta = false,
        positionMs = positionMs,
    )

    @Test
    fun `mid-video position resumes`() {
        assertEquals(60_000L, resumePositionMs(video(60_000, 300_000)))
    }

    @Test
    fun `position within 2s of the end restarts from zero`() {
        assertEquals(0L, resumePositionMs(video(299_000, 300_000)))
        assertEquals(0L, resumePositionMs(video(298_500, 300_000)))
    }

    @Test
    fun `short position restarts from zero`() {
        assertEquals(0L, resumePositionMs(video(3_000, 300_000)))
    }

    @Test
    fun `unknown duration keeps the old resume rule`() {
        assertEquals(60_000L, resumePositionMs(video(60_000, 0)))
    }
}

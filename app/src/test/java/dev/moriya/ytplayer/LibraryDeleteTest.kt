package dev.moriya.ytplayer

import dev.moriya.ytplayer.data.VideoEntity
import dev.moriya.ytplayer.ui.deletableOf
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryDeleteTest {
    private fun video(
        id: Long,
        watched: Boolean = false,
        protectedItem: Boolean = false,
    ) = VideoEntity(
        mediaId = id,
        videoId = "v$id",
        title = "t$id",
        channel = "c",
        channelId = null,
        uploadDate = null,
        url = null,
        formatId = null,
        durationMs = 300_000,
        downloadedAt = null,
        sizeBytes = 0,
        dateModifiedSec = 0,
        hasMeta = false,
        positionMs = 0,
        protectedItem = protectedItem,
        watched = watched,
    )

    @Test
    fun `only watched, unliked, unprotected items are deletable`() {
        val list = listOf(
            video(1, watched = true),
            video(2, watched = true),
            video(3, watched = false),
            video(4, watched = true, protectedItem = true),
        )
        val liked = setOf(2L)
        assertEquals(listOf(1L), deletableOf(list, liked).map { it.mediaId })
    }

    @Test
    fun `empty when nothing is watched`() {
        val list = listOf(video(1), video(2))
        assertEquals(emptyList<Long>(), deletableOf(list, emptySet()).map { it.mediaId })
    }
}

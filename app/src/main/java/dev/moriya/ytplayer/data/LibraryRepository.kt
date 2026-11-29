package dev.moriya.ytplayer.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.FileInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Keeps the Room index in sync with MediaStore's Movies/YT Offline
 * collection.
 *
 * The MediaStore query is an indexed lookup restricted by RELATIVE_PATH,
 * so its cost depends on the size of this collection, not on the number
 * of files on the device, and no directory is ever walked. The embedded
 * meta.json of an MP4 is read only when the item is new or its
 * size/mtime changed since the indexed copy.
 */
class LibraryRepository(context: Context) {

    private val appContext = context.applicationContext
    private val dao = IndexDb.get(appContext).videos()

    val videos: Flow<List<VideoEntity>> = dao.observeAll()

    fun contentUri(mediaId: Long): Uri = Companion.contentUri(mediaId)

    suspend fun setPosition(mediaId: Long, positionMs: Long) =
        dao.setPosition(mediaId, positionMs, System.currentTimeMillis())

    suspend fun setWatched(mediaId: Long, watched: Boolean) =
        dao.setWatched(mediaId, watched)

    suspend fun resetProgress(mediaId: Long) = dao.resetProgress(mediaId)

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val store = queryMediaStore()
        val indexed = dao.all().associateBy { it.mediaId }

        val gone = indexed.keys - store.keys
        if (gone.isNotEmpty()) dao.deleteByIds(gone.toList())

        for ((mediaId, row) in store) {
            val old = indexed[mediaId]
            if (old != null && old.sizeBytes == row.sizeBytes &&
                old.dateModifiedSec == row.dateModifiedSec &&
                old.channel != "<unknown>"
            ) {
                continue
            }
            dao.upsert(readEntity(mediaId, row, old))
        }
    }

    private data class StoreRow(
        val sizeBytes: Long,
        val dateModifiedSec: Long,
        val durationMs: Long,
        val titleColumn: String?,
        val artistColumn: String?,
    )

    private fun queryMediaStore(): Map<Long, StoreRow> {
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.ARTIST,
            MediaStore.Video.Media.RELATIVE_PATH,
        )
        val out = LinkedHashMap<Long, StoreRow>()
        appContext.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?",
            arrayOf("$LIBRARY_DIR%"),
            null,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val modCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
            val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.ARTIST)
            while (cursor.moveToNext()) {
                out[cursor.getLong(idCol)] = StoreRow(
                    sizeBytes = cursor.getLong(sizeCol),
                    dateModifiedSec = cursor.getLong(modCol),
                    durationMs = cursor.getLong(durCol),
                    titleColumn = cursor.getString(titleCol),
                    artistColumn = cursor.getString(artistCol),
                )
            }
        }
        return out
    }

    private fun readEntity(mediaId: Long, row: StoreRow, old: VideoEntity?): VideoEntity {
        val tags = runCatching {
            appContext.contentResolver.openFileDescriptor(contentUri(mediaId), "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    Mp4MetaReader.readTags(input.channel)
                }
            }
        }.getOrNull()
        val json = tags?.metaJson?.let { runCatching { JSONObject(it) }.getOrNull() }

        fun str(key: String): String? =
            json?.optString(key)?.takeIf { it.isNotEmpty() }

        val durationFromJson = json?.optDouble("duration")?.takeIf { it > 0 }
        return VideoEntity(
            mediaId = mediaId,
            videoId = str("id"),
            title = str("title") ?: tags?.title ?: row.titleColumn ?: "(無題)",
            // MediaStore reports a missing artist as the literal "<unknown>".
            channel = str("channel") ?: tags?.artist
                ?: row.artistColumn?.takeUnless { it.equals("<unknown>", true) },
            channelId = str("channel_id"),
            uploadDate = str("upload_date"),
            url = str("url"),
            formatId = str("format_id"),
            durationMs = durationFromJson?.let { (it * 1000).toLong() } ?: row.durationMs,
            downloadedAt = str("downloaded_at"),
            sizeBytes = row.sizeBytes,
            dateModifiedSec = row.dateModifiedSec,
            hasMeta = json != null,
            positionMs = old?.positionMs ?: 0,
            protectedItem = old?.protectedItem ?: false,
            lastPlayedAtMs = old?.lastPlayedAtMs ?: 0,
            watched = old?.watched ?: false,
        )
    }

    companion object {
        const val LIBRARY_DIR = "Movies/YT Offline"

        fun contentUri(mediaId: Long): Uri =
            ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mediaId)
    }
}

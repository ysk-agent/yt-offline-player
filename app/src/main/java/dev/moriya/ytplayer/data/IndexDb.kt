package dev.moriya.ytplayer.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Local index of the Movies/YT Offline library. The library screen is
 * rendered from this table alone; MediaStore is only consulted by the
 * refresh diff in LibraryRepository, and an MP4's embedded metadata is
 * read only for items that are new or changed. The index also carries
 * the per-item playback position and a protected flag (reserved for a
 * future bulk-delete of unprotected items older than a chosen date).
 */
@Entity(tableName = "videos")
data class VideoEntity(
    @PrimaryKey val mediaId: Long,
    val videoId: String?,
    val title: String,
    val channel: String?,
    val channelId: String?,
    val uploadDate: String?,
    val url: String?,
    val formatId: String?,
    val durationMs: Long,
    val downloadedAt: String?,
    val sizeBytes: Long,
    val dateModifiedSec: Long,
    val hasMeta: Boolean,
    val positionMs: Long = 0,
    val protectedItem: Boolean = false,
)

@Dao
interface VideoDao {
    @Query("SELECT * FROM videos")
    fun observeAll(): Flow<List<VideoEntity>>

    @Query("SELECT * FROM videos")
    suspend fun all(): List<VideoEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(v: VideoEntity)

    @Query("DELETE FROM videos WHERE mediaId IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE videos SET positionMs = :pos WHERE mediaId = :id")
    suspend fun setPosition(id: Long, pos: Long)
}

@Database(
    entities = [VideoEntity::class, SignalEventEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class IndexDb : RoomDatabase() {
    abstract fun videos(): VideoDao
    abstract fun signals(): SignalEventDao

    companion object {
        @Volatile private var instance: IndexDb? = null

        /** v2 adds the append-only explicit-signal event log. */
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `signal_events` (" +
                        "`eventId` TEXT NOT NULL, `videoKey` TEXT NOT NULL, " +
                        "`mediaId` INTEGER NOT NULL, `type` TEXT NOT NULL, " +
                        "`payload` TEXT NOT NULL, `ts` INTEGER NOT NULL, " +
                        "`appVersion` TEXT NOT NULL, PRIMARY KEY(`eventId`))"
                )
            }
        }

        fun get(context: Context): IndexDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, IndexDb::class.java, "index.db"
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}

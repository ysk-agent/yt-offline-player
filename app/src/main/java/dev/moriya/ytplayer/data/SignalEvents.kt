package dev.moriya.ytplayer.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Append-only log of explicit user signals (docs/explicit-signals-events.md).
 *
 * The current state (liked videos, a video's tag list) is always
 * DERIVED from this log, never stored separately: whether a tag was
 * automatic or human-chosen, what was offered and rejected, and what
 * was removed are the learning signal, and a final-state table would
 * destroy them.
 *
 * Event types: `like`, `candidates_presented`, `tag_selected`,
 * `auto_tag_removed`. The payload is the event's JSON body as defined
 * in the doc; the common fields live in columns.
 */
@Entity(tableName = "signal_events")
data class SignalEventEntity(
    @PrimaryKey val eventId: String,
    /** YouTube video id when known, else "media:<mediaId>". */
    val videoKey: String,
    val mediaId: Long,
    val type: String,
    val payload: String,
    val ts: Long,
    val appVersion: String,
)

@Dao
interface SignalEventDao {
    @Insert
    suspend fun insert(e: SignalEventEntity)

    @Query("SELECT * FROM signal_events ORDER BY ts ASC")
    fun observeAll(): Flow<List<SignalEventEntity>>

    @Query("SELECT * FROM signal_events WHERE videoKey = :key ORDER BY ts ASC")
    suspend fun forVideo(key: String): List<SignalEventEntity>
}

/** The event log's key for a video: its YouTube id, else "media:<mediaId>". */
fun videoKeyOf(v: VideoEntity): String = v.videoId ?: "media:${v.mediaId}"

class SignalStore(
    private val dao: SignalEventDao,
    private val appVersion: String,
) {
    fun videoKeyOf(v: VideoEntity): String = dev.moriya.ytplayer.data.videoKeyOf(v)

    private suspend fun append(
        v: VideoEntity,
        type: String,
        payload: JSONObject,
    ): String {
        val id = UUID.randomUUID().toString()
        dao.insert(
            SignalEventEntity(
                eventId = id,
                videoKey = videoKeyOf(v),
                mediaId = v.mediaId,
                type = type,
                payload = payload.toString(),
                ts = System.currentTimeMillis(),
                appVersion = appVersion,
            )
        )
        return id
    }

    /** A like (value 1) or its withdrawal (value 0), with the playback context. */
    suspend fun recordLike(
        v: VideoEntity,
        positionMs: Long,
        watchedFraction: Double,
        value: Int,
    ) {
        append(
            v, "like",
            JSONObject()
                .put("position_ms", positionMs)
                .put("watched_fraction", watchedFraction)
                .put("value", value),
        )
    }

    /** The full reranked candidate list the machine offered for a video. */
    suspend fun recordCandidatesPresented(
        v: VideoEntity,
        model: String,
        candidates: List<TagCandidate>,
    ): String {
        val arr = JSONArray()
        candidates.forEachIndexed { i, c ->
            arr.put(
                JSONObject()
                    .put("tag", c.tag)
                    .put("rank", i + 1)
                    .put("score", c.score)
            )
        }
        return append(
            v, "candidates_presented",
            JSONObject().put("model", model).put("candidates", arr),
        )
    }

    /** A manual tag pick: the candidate's rank, or free input (rank null). */
    suspend fun recordTagSelected(
        v: VideoEntity,
        tag: String,
        pickedRank: Int?,
        presentedEventId: String?,
    ) {
        append(
            v, "tag_selected",
            JSONObject()
                .put("tag", tag)
                .put("picked_rank", pickedRank ?: JSONObject.NULL)
                .put("free_input", pickedRank == null)
                .put("presented_event_id", presentedEventId ?: JSONObject.NULL),
        )
    }

    /** Removing an auto-applied tag: an explicit hard negative, kept as a label. */
    suspend fun recordAutoTagRemoved(v: VideoEntity, tag: String, autoModel: String) {
        append(
            v, "auto_tag_removed",
            JSONObject().put("tag", tag).put("auto_model", autoModel),
        )
    }

    /**
     * Removing a manually selected tag. (The draft defines the
     * removal event for auto tags; this is its manual counterpart,
     * added so a manual pick can be undone without rewriting history.)
     */
    suspend fun recordTagRemoved(v: VideoEntity, tag: String) {
        append(v, "tag_removed", JSONObject().put("tag", tag))
    }
}

/** One tag candidate from the tagger, before presentation ranking. */
data class TagCandidate(val tag: String, val score: Double)

/** The derived like state: mediaIds whose latest like event has value 1. */
fun deriveLikedMediaIds(events: List<SignalEventEntity>): Set<Long> {
    val latest = HashMap<String, Pair<Long, Int>>()
    for (e in events) {
        if (e.type != "like") continue
        val value = runCatching { JSONObject(e.payload).optInt("value", 0) }
            .getOrDefault(0)
        latest[e.videoKey] = e.mediaId to value
    }
    return latest.values.filter { it.second == 1 }.map { it.first }.toSet()
}

/**
 * The derived tag state for one video: manual tags (from tag_selected)
 * plus auto tags (from the latest candidates_presented at or above the
 * auto-apply threshold), minus every tag the user removed
 * (auto_tag_removed is a constraint: the tag never comes back for
 * this video, even if a later candidates_presented offers it again).
 */
fun deriveTags(
    events: List<SignalEventEntity>,
    autoThreshold: Double,
    autoModel: String,
): DerivedTags {
    val removed = HashSet<String>()
    val manual = LinkedHashSet<String>()
    var latestCandidates: List<TagCandidate> = emptyList()
    var latestModel: String? = null
    for (e in events.sortedBy { it.ts }) {
        when (e.type) {
            "auto_tag_removed" -> runCatching {
                removed += JSONObject(e.payload).getString("tag")
            }
            "tag_selected" -> runCatching {
                manual += JSONObject(e.payload).getString("tag")
            }
            "tag_removed" -> runCatching {
                manual -= JSONObject(e.payload).getString("tag")
            }
            "candidates_presented" -> runCatching {
                val p = JSONObject(e.payload)
                latestModel = p.optString("model")
                val arr = p.getJSONArray("candidates")
                latestCandidates = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    TagCandidate(o.getString("tag"), o.getDouble("score"))
                }
            }
        }
    }
    val auto = if (latestModel == autoModel) {
        latestCandidates.filter { it.score >= autoThreshold }.map { it.tag }
    } else {
        emptyList()
    }
    val active = (manual + auto).filter { it !in removed }
    return DerivedTags(
        active = active,
        manual = manual.filter { it !in removed },
        auto = auto.filter { it !in removed && it !in manual },
        removed = removed,
        candidates = latestCandidates,
    )
}

data class DerivedTags(
    val active: List<String>,
    val manual: List<String>,
    val auto: List<String>,
    val removed: Set<String>,
    val candidates: List<TagCandidate>,
)

package dev.moriya.ytplayer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.moriya.ytplayer.data.IndexDb
import dev.moriya.ytplayer.data.LibraryRepository
import dev.moriya.ytplayer.data.SignalEventEntity
import dev.moriya.ytplayer.data.SignalStore
import dev.moriya.ytplayer.data.Tagger
import dev.moriya.ytplayer.data.VideoEntity
import dev.moriya.ytplayer.data.deriveLikedMediaIds
import dev.moriya.ytplayer.data.deriveTags
import dev.moriya.ytplayer.data.videoKeyOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    val repository = LibraryRepository(app)

    val videos: StateFlow<List<VideoEntity>> = repository.videos
        .map { list ->
            list.sortedWith(
                compareByDescending<VideoEntity> { it.downloadedAt ?: "" }
                    .thenByDescending { it.dateModifiedSec }
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val channels: StateFlow<List<String>> = repository.videos
        .map { list -> list.mapNotNull { it.channel }.distinct().sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selectedChannel = MutableStateFlow<String?>(null)
    val selectedChannel: StateFlow<String?> = _selectedChannel

    fun setChannel(channel: String?) {
        _selectedChannel.value = channel
    }

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query

    fun setQuery(q: String) {
        _query.value = q
    }

    private val _selectedTag = MutableStateFlow<String?>(null)
    val selectedTag: StateFlow<String?> = _selectedTag

    fun setTag(tag: String?) {
        _selectedTag.value = tag
    }

    // --- Explicit signals (docs/explicit-signals-events.md) ---

    private val db = IndexDb.get(app)

    val signalStore = SignalStore(db.signals(), appVersion(app))

    /** mediaIds currently liked, derived from the append-only event log. */
    val likedMediaIds: StateFlow<Set<Long>> = db.signals().observeAll()
        .map { events -> deriveLikedMediaIds(events) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun setLiked(
        video: VideoEntity,
        positionMs: Long,
        watchedFraction: Double,
        liked: Boolean,
    ) {
        viewModelScope.launch {
            signalStore.recordLike(video, positionMs, watchedFraction, if (liked) 1 else 0)
        }
    }

    /** The whole event log; per-video state is derived from it in the UI. */
    val signalEvents: StateFlow<List<SignalEventEntity>> = db.signals().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Active tags per mediaId, derived from the event log. */
    val videoTags: StateFlow<Map<Long, Set<String>>> =
        combine(videos, signalEvents) { list, events ->
            val byKey = events.groupBy { it.videoKey }
            list.associate { v ->
                v.mediaId to deriveTags(
                    byKey[videoKeyOf(v)].orEmpty(),
                    Tagger.AUTO_THRESHOLD,
                    Tagger.MODEL,
                ).active.toSet()
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Every tag present in the library, most used first. */
    val allTags: StateFlow<List<String>> = videoTags
        .map { m ->
            m.values.flatten().groupingBy { it }.eachCount()
                .entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Int>> { it.value }
                        .thenBy { it.key }
                )
                .map { it.key }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The visible list (sorted; channel + tag + text filtered):
     * also the play queue.
     */
    val queue: StateFlow<List<VideoEntity>> =
        combine(videos, selectedChannel, selectedTag, query, videoTags) {
                list, channel, tag, q, tags ->
            list.filter { v ->
                (channel == null || v.channel == channel) &&
                    (tag == null || tag in tags[v.mediaId].orEmpty()) &&
                    (q.isBlank() ||
                        v.title.contains(q, ignoreCase = true) ||
                        v.channel?.contains(q, ignoreCase = true) == true)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Generate and record the tag candidates for a video the first
     * time it is opened (a candidates_presented event anchors the
     * auto tags and every later pick's rank).
     */
    fun ensureCandidates(video: VideoEntity) {
        viewModelScope.launch {
            val existing = db.signals().forVideo(videoKeyOf(video))
            if (existing.none { it.type == "candidates_presented" }) {
                val candidates = Tagger.candidatesFor(video)
                if (candidates.isNotEmpty()) {
                    signalStore.recordCandidatesPresented(video, Tagger.MODEL, candidates)
                }
            }
        }
    }

    fun selectTag(video: VideoEntity, tag: String, rank: Int, presentedEventId: String?) {
        viewModelScope.launch {
            signalStore.recordTagSelected(video, tag, rank, presentedEventId)
        }
    }

    fun addFreeTag(video: VideoEntity, tag: String) {
        viewModelScope.launch {
            signalStore.recordTagSelected(video, tag, null, null)
        }
    }

    fun removeAutoTag(video: VideoEntity, tag: String) {
        viewModelScope.launch {
            signalStore.recordAutoTagRemoved(video, tag, Tagger.MODEL)
        }
    }

    fun removeManualTag(video: VideoEntity, tag: String) {
        viewModelScope.launch {
            signalStore.recordTagRemoved(video, tag)
        }
    }

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    fun refresh() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                repository.refresh()
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun savePosition(mediaId: Long, positionMs: Long) {
        viewModelScope.launch { repository.setPosition(mediaId, positionMs) }
    }

    /**
     * The "continue watching" shelf: started but not finished and
     * not marked watched, most recently played first (batch 3's
     * H1 — the list is a resume shelf; finished items sink out).
     */
    val shelf: StateFlow<List<VideoEntity>> = videos
        .map { list ->
            list.filter { v ->
                !v.watched && v.positionMs > 5_000 &&
                    (v.durationMs <= 0 || v.positionMs < v.durationMs - 2_000)
            }.sortedWith(
                compareByDescending<VideoEntity> { it.lastPlayedAtMs }
                    .thenByDescending { it.positionMs }
            ).take(12)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun markWatched(mediaId: Long) {
        viewModelScope.launch { repository.setWatched(mediaId, true) }
    }

    fun resetProgress(mediaId: Long) {
        viewModelScope.launch { repository.resetProgress(mediaId) }
    }
}

private fun appVersion(app: Application): String = runCatching {
    app.packageManager.getPackageInfo(app.packageName, 0).versionName
}.getOrNull() ?: "?"

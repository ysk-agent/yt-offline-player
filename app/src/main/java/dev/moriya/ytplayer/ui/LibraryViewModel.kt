package dev.moriya.ytplayer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.moriya.ytplayer.data.LibraryRepository
import dev.moriya.ytplayer.data.VideoEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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

    fun refresh() {
        viewModelScope.launch { repository.refresh() }
    }

    fun savePosition(mediaId: Long, positionMs: Long) {
        viewModelScope.launch { repository.setPosition(mediaId, positionMs) }
    }
}

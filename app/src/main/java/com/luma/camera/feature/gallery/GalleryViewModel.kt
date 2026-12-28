package com.luma.camera.feature.gallery

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.luma.camera.core.storage.MediaStoreStorage
import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import com.luma.camera.domain.repository.MediaRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class GalleryFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    FAVORITES("Favorites"),
    RECENT("Recent"),
    EDITED("Edited"),
}

data class GalleryUiState(
    val selectedFilter: GalleryFilter = GalleryFilter.ALL,
    val items: List<MediaItem> = emptyList(),
    val allItems: List<MediaItem> = emptyList(),
)

class GalleryViewModel(
    private val mediaRepository: MediaRepository,
    private val mediaStoreStorage: MediaStoreStorage,
) : ViewModel() {

    private val _selectedFilter = MutableStateFlow(GalleryFilter.ALL)
    val selectedFilter: StateFlow<GalleryFilter> = _selectedFilter.asStateFlow()

    val uiState: StateFlow<GalleryUiState> = combine(
        mediaRepository.observeAllMedia(),
        _selectedFilter,
    ) { all, filter ->
        val filtered = when (filter) {
            GalleryFilter.ALL -> all
            GalleryFilter.PHOTOS -> all.filter { it.type == MediaType.PHOTO }
            GalleryFilter.VIDEOS -> all.filter { it.type == MediaType.VIDEO }
            GalleryFilter.FAVORITES -> all.filter { it.isFavorite }
            GalleryFilter.RECENT -> all.take(20)
            GalleryFilter.EDITED -> all.filter { it.lastEditedAtMs != null }
                .sortedByDescending { it.lastEditedAtMs ?: 0L }
        }
        GalleryUiState(
            selectedFilter = filter,
            items = filtered,
            allItems = all,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = GalleryUiState(),
    )

    fun selectFilter(filter: GalleryFilter) {
        _selectedFilter.value = filter
    }

    fun toggleFavorite(item: MediaItem) {
        viewModelScope.launch {
            mediaRepository.setFavorite(item.id, !item.isFavorite)
        }
    }

    fun deleteMedia(item: MediaItem) {
        viewModelScope.launch {
            mediaStoreStorage.deleteFromMediaStore(Uri.parse(item.uriString))
            mediaRepository.deleteById(item.id)
        }
    }

    fun importPhoto(
        uri: Uri,
        onImported: (MediaItem) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            mediaStoreStorage.importExternalPhoto(uri).fold(
                onSuccess = { desc ->
                    val newItem = MediaItem(
                        uriString = desc.uri.toString(),
                        displayName = desc.displayName,
                        mimeType = desc.mimeType,
                        type = MediaType.PHOTO,
                        width = desc.width,
                        height = desc.height,
                        sizeBytes = desc.sizeBytes,
                        createdAtMs = System.currentTimeMillis(),
                        lensFacing = LensFacing.BACK,
                    )
                    val id = mediaRepository.insert(newItem)
                    onImported(newItem.copy(id = id))
                },
                onFailure = { err ->
                    onError(err.message ?: "Unable to import photo.")
                },
            )
        }
    }

    class Factory(
        private val mediaRepository: MediaRepository,
        private val mediaStoreStorage: MediaStoreStorage,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(GalleryViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return GalleryViewModel(
                mediaRepository = mediaRepository,
                mediaStoreStorage = mediaStoreStorage,
            ) as T
        }
    }
}

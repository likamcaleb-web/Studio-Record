package com.example.ui.library

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioPlayerEngine
import com.example.data.local.PreferencesRepository
import com.example.data.local.RecordingEntity
import com.example.data.model.AudioFormat
import com.example.data.model.DeviceCapabilities
import com.example.data.model.PlaybackState
import com.example.data.model.ProcessingPerformanceMode
import com.example.data.model.SortOrder
import com.example.data.repository.RecordingRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LibraryUiState(
    val recordings: List<RecordingEntity> = emptyList(),
    val folders: List<String> = emptyList(),
    val searchQuery: String = "",
    val selectedFolder: String? = null, // null = All
    val sortOrder: SortOrder = SortOrder.DATE_DESC,
    val selectedForMerge: Set<Long> = emptySet(),
    val isMergeMode: Boolean = false,
    val isProcessing: Boolean = false,
    val processingLabel: String? = null,
    val statusMessage: String? = null,
    val isFullPlayerVisible: Boolean = false
)

class LibraryViewModel(
    private val repository: RecordingRepository,
    val playerEngine: AudioPlayerEngine,
    val capabilities: DeviceCapabilities,
    private val preferencesRepository: PreferencesRepository? = null
) : ViewModel() {

    private suspend fun currentPerformanceMode(): ProcessingPerformanceMode {
        return preferencesRepository?.preferencesFlow?.first()?.processingPerformanceMode
            ?: ProcessingPerformanceMode.BALANCED
    }

    private val _searchQuery = MutableStateFlow("")
    private val _selectedFolder = MutableStateFlow<String?>(null)
    private val _sortOrder = MutableStateFlow(SortOrder.DATE_DESC)
    private val _selectedForMerge = MutableStateFlow<Set<Long>>(emptySet())
    private val _isMergeMode = MutableStateFlow(false)
    private val _isProcessing = MutableStateFlow(false)
    private val _processingLabel = MutableStateFlow<String?>(null)
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _isFullPlayerVisible = MutableStateFlow(false)

    val playbackState: StateFlow<PlaybackState> = playerEngine.state

    val uiState: StateFlow<LibraryUiState> = combine(
        repository.allRecordings,
        repository.allFolders,
        _searchQuery,
        _selectedFolder,
        _sortOrder
    ) { all, folders, query, folder, sort ->
        val filtered = all.filter { rec ->
            val matchesFolder = folder == null || rec.folderName.equals(folder, ignoreCase = true)
            val matchesQuery = query.isBlank() ||
                rec.title.contains(query, ignoreCase = true) ||
                rec.format.contains(query, ignoreCase = true) ||
                rec.folderName.contains(query, ignoreCase = true)
            matchesFolder && matchesQuery
        }
        val sorted = when (sort) {
            SortOrder.DATE_DESC -> filtered.sortedByDescending { it.createdAt }
            SortOrder.DATE_ASC -> filtered.sortedBy { it.createdAt }
            SortOrder.NAME_ASC -> filtered.sortedBy { it.title.lowercase() }
            SortOrder.DURATION_DESC -> filtered.sortedByDescending { it.durationMs }
            SortOrder.SIZE_DESC -> filtered.sortedByDescending { it.fileSizeBytes }
        }
        LibraryUiState(
            recordings = sorted,
            folders = folders.distinct(),
            searchQuery = query,
            selectedFolder = folder,
            sortOrder = sort
        )
    }.combine(
        combine(
            _selectedForMerge,
            _isMergeMode,
            _isProcessing,
            _processingLabel,
            _statusMessage
        ) { mergeIds, mergeMode, busy, label, msg ->
            AuxState(mergeIds, mergeMode, busy, label, msg)
        }
    ) { base, aux ->
        base.copy(
            selectedForMerge = aux.mergeIds,
            isMergeMode = aux.mergeMode,
            isProcessing = aux.busy,
            processingLabel = aux.label,
            statusMessage = aux.msg
        )
    }.combine(_isFullPlayerVisible) { state, visible ->
        state.copy(isFullPlayerVisible = visible)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LibraryUiState()
    )

    private data class AuxState(
        val mergeIds: Set<Long>,
        val mergeMode: Boolean,
        val busy: Boolean,
        val label: String?,
        val msg: String?
    )

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectFolder(folder: String?) {
        _selectedFolder.value = folder
    }

    fun setSortOrder(order: SortOrder) {
        _sortOrder.value = order
    }

    fun togglePlay(recording: RecordingEntity) {
        playerEngine.playRecording(recording)
    }

    fun openFullPlayer(recording: RecordingEntity) {
        if (playerEngine.state.value.recordingId != recording.id) {
            playerEngine.playRecording(recording, startImmediately = true)
        }
        _isFullPlayerVisible.value = true
    }

    fun setFullPlayerVisible(visible: Boolean) {
        _isFullPlayerVisible.value = visible
    }

    fun enterMergeMode(initialId: Long? = null) {
        _isMergeMode.value = true
        _selectedForMerge.value = if (initialId != null) setOf(initialId) else emptySet()
    }

    fun exitMergeMode() {
        _isMergeMode.value = false
        _selectedForMerge.value = emptySet()
    }

    fun toggleMergeSelection(id: Long) {
        _selectedForMerge.update { set ->
            if (set.contains(id)) set - id else set + id
        }
    }

    fun renameRecording(recording: RecordingEntity, newTitle: String) {
        viewModelScope.launch {
            repository.rename(recording.id, newTitle)
            playerEngine.updateMetadataIfCurrent(recording.copy(title = newTitle))
            _statusMessage.value = "Renamed to \"$newTitle\""
        }
    }

    fun moveToFolder(recording: RecordingEntity, folderName: String) {
        viewModelScope.launch {
            repository.moveToFolder(recording.id, folderName)
            _statusMessage.value = "Moved to $folderName"
        }
    }

    fun deleteRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            playerEngine.stopIfPlaying(recording.id)
            repository.delete(recording)
            _statusMessage.value = "Deleted \"${recording.title}\""
        }
    }

    fun buildShareIntent(recording: RecordingEntity): Intent? {
        return repository.buildShareIntent(recording)
    }

    fun exportRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            _isProcessing.value = true
            _processingLabel.value = "Exporting ${recording.title}…"
            val result = repository.exportToDevice(recording)
            _isProcessing.value = false
            _processingLabel.value = null
            result.onSuccess { path ->
                _statusMessage.value = "Exported to $path"
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Export failed"
            }
        }
    }

    fun convertRecording(recording: RecordingEntity, targetFormat: AudioFormat) {
        viewModelScope.launch {
            _isProcessing.value = true
            _processingLabel.value = "Converting to ${targetFormat.displayName}…"
            val mode = currentPerformanceMode()
            val result = repository.convertFormat(recording, targetFormat, performanceMode = mode)
            _isProcessing.value = false
            _processingLabel.value = null
            result.onSuccess { created ->
                _statusMessage.value = "Saved \"${created.title}\""
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Conversion failed"
            }
        }
    }

    fun normalizeRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            _isProcessing.value = true
            _processingLabel.value = "Normalizing loudness…"
            val mode = currentPerformanceMode()
            val result = repository.normalizeRecording(recording, performanceMode = mode)
            _isProcessing.value = false
            _processingLabel.value = null
            result.onSuccess { created ->
                _statusMessage.value = "Saved \"${created.title}\""
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Normalization failed"
            }
        }
    }

    fun applyEffects(
        recording: RecordingEntity,
        voiceEq: Boolean,
        fadeInSec: Float,
        fadeOutSec: Float
    ) {
        viewModelScope.launch {
            _isProcessing.value = true
            _processingLabel.value = "Applying audio effects…"
            val mode = currentPerformanceMode()
            val result = repository.applyEffects(
                recording = recording,
                enableVoiceEq = voiceEq,
                fadeInSec = fadeInSec,
                fadeOutSec = fadeOutSec,
                performanceMode = mode
            )
            _isProcessing.value = false
            _processingLabel.value = null
            result.onSuccess { created ->
                _statusMessage.value = "Saved \"${created.title}\""
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Effects processing failed"
            }
        }
    }

    fun trimRecording(recording: RecordingEntity, startMs: Long, endMs: Long) {
        viewModelScope.launch {
            _isProcessing.value = true
            _processingLabel.value = "Trimming audio…"
            val mode = currentPerformanceMode()
            val result = repository.trimRecording(recording, startMs, endMs, performanceMode = mode)
            _isProcessing.value = false
            _processingLabel.value = null
            result.onSuccess { created ->
                _statusMessage.value = "Saved \"${created.title}\""
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Trim failed"
            }
        }
    }

    fun splitRecording(recording: RecordingEntity, splitMs: Long) {
        viewModelScope.launch {
            _isProcessing.value = true
            _processingLabel.value = "Splitting audio…"
            val mode = currentPerformanceMode()
            val result = repository.splitRecording(recording, splitMs, performanceMode = mode)
            _isProcessing.value = false
            _processingLabel.value = null
            result.onSuccess {
                _statusMessage.value = "Split into Part 1 & Part 2"
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Split failed"
            }
        }
    }

    fun mergeSelected(title: String, format: AudioFormat) {
        val ids = _selectedForMerge.value
        val items = uiState.value.recordings.filter { ids.contains(it.id) }
            .sortedBy { it.createdAt }
        if (items.size < 2) {
            _statusMessage.value = "Select at least 2 recordings to merge."
            return
        }
        viewModelScope.launch {
            _isProcessing.value = true
            _processingLabel.value = "Merging ${items.size} recordings…"
            val mode = currentPerformanceMode()
            val result = repository.mergeRecordings(items, title, format, performanceMode = mode)
            _isProcessing.value = false
            _processingLabel.value = null
            exitMergeMode()
            result.onSuccess { created ->
                _statusMessage.value = "Created \"${created.title}\""
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Merge failed"
            }
        }
    }

    fun extractAudioFromVideo(uri: android.net.Uri, targetFormat: AudioFormat) {
        viewModelScope.launch {
            _isProcessing.value = true
            _processingLabel.value = "Extracting ${targetFormat.displayName} from video…"
            val mode = currentPerformanceMode()
            val result = repository.extractAudioFromVideoUri(uri, targetFormat, performanceMode = mode)
            _isProcessing.value = false
            _processingLabel.value = null
            result.onSuccess { created ->
                _statusMessage.value = "Extracted \"${created.title}\""
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Video audio extraction failed"
            }
        }
    }

    fun importAudio(uri: android.net.Uri) {
        viewModelScope.launch {
            _isProcessing.value = true
            _processingLabel.value = "Importing audio file…"
            val result = repository.importAudioFromUri(uri)
            _isProcessing.value = false
            _processingLabel.value = null
            result.onSuccess { created ->
                _statusMessage.value = "Imported \"${created.title}\""
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Import failed"
            }
        }
    }

    fun clearMessage() {
        _statusMessage.value = null
    }

    fun findRecordingById(id: Long?): RecordingEntity? {
        if (id == null) return null
        return uiState.value.recordings.firstOrNull { it.id == id }
    }

    class Factory(
        private val repository: RecordingRepository,
        private val playerEngine: AudioPlayerEngine,
        private val capabilities: DeviceCapabilities,
        private val preferencesRepository: PreferencesRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LibraryViewModel(repository, playerEngine, capabilities, preferencesRepository) as T
        }
    }
}

package com.example.ui.library

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.RecordingEntity
import com.example.data.model.AudioFormat
import com.example.data.model.PlaybackState
import com.example.data.model.RecordingOrigin
import com.example.data.model.SortOrder
import com.example.ui.components.AudioEffectsDialog
import com.example.ui.components.ConvertFormatDialog
import com.example.ui.components.DeleteConfirmDialog
import com.example.ui.components.ExtractAudioFormatDialog
import com.example.ui.components.Formatters
import com.example.ui.components.MergeRecordingsDialog
import com.example.ui.components.MiniWaveformPreview
import com.example.ui.components.MoveToFolderDialog
import com.example.ui.components.RenameRecordingDialog
import com.example.ui.components.SplitRecordingDialog
import com.example.ui.components.TrimRecordingDialog
import com.example.ui.theme.MeterGreen
import com.example.ui.theme.StudioCyan

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onShowMessage: (String) -> Unit,
    onEnhanceAudio: (RecordingEntity) -> Unit = {},
    onRequestDialogAction: (LibraryEditAction) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()

    var sortExpanded by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var moveTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var convertTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var effectsTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var trimTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var splitTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var showMergeDialog by remember { mutableStateOf(false) }
    var showExtractFormatDialog by remember { mutableStateOf(false) }
    var pendingExtractFormat by remember { mutableStateOf(AudioFormat.MP3) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importAudio(uri)
        }
    }

    val videoExtractLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.extractAudioFromVideo(uri, pendingExtractFormat)
        }
    }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (msg != null) {
            onShowMessage(msg)
            viewModel.clearMessage()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    )
                )
            ),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (uiState.isMergeMode) {
                            "${uiState.selectedForMerge.size} selected"
                        } else "Library",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = if (uiState.isMergeMode) {
                            "Select 2+ recordings to merge"
                        } else "${uiState.recordings.size} recordings stored locally",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (uiState.isMergeMode) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { viewModel.exitMergeMode() }) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = { showMergeDialog = true },
                            enabled = uiState.selectedForMerge.size >= 2,
                            modifier = Modifier.testTag("merge_confirm_action")
                        ) {
                            Text("Merge")
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { showExtractFormatDialog = true },
                            modifier = Modifier.testTag("library_extract_video_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VideoFile,
                                contentDescription = "Extract audio from video",
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                        IconButton(
                            onClick = { importLauncher.launch(arrayOf("audio/*")) },
                            modifier = Modifier.testTag("library_import_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FileUpload,
                                contentDescription = "Import audio file",
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                        if (uiState.recordings.size >= 2) {
                            IconButton(
                                onClick = { viewModel.enterMergeMode() },
                                modifier = Modifier.testTag("library_merge_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MergeType,
                                    contentDescription = "Merge recordings",
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { sortExpanded = true },
                                modifier = Modifier.testTag("library_sort_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                                    contentDescription = "Sort recordings"
                                )
                            }
                            DropdownMenu(
                                expanded = sortExpanded,
                                onDismissRequest = { sortExpanded = false }
                            ) {
                                SortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = order.label,
                                                color = if (uiState.sortOrder == order) {
                                                    MaterialTheme.colorScheme.secondary
                                                } else MaterialTheme.colorScheme.onSurface
                                            )
                                        },
                                        onClick = {
                                            viewModel.setSortOrder(order)
                                            sortExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Processing banner
            AnimatedVisibility(visible = uiState.isProcessing) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = uiState.processingLabel ?: "Processing audio…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Search Bar
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = viewModel::setSearchQuery,
                placeholder = { Text(stringResource(R.string.search_recordings_hint)) },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null)
                },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setSearchQuery("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedBorderColor = MaterialTheme.colorScheme.secondary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("library_search_input")
            )

            // Folder Filter Chips
            if (uiState.folders.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = uiState.selectedFolder == null,
                        onClick = { viewModel.selectFolder(null) },
                        label = { Text(stringResource(R.string.all_folders)) }
                    )
                    uiState.folders.forEach { folder ->
                        FilterChip(
                            selected = uiState.selectedFolder == folder,
                            onClick = { viewModel.selectFolder(folder) },
                            label = { Text(folder) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (uiState.recordings.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = if (uiState.searchQuery.isNotBlank()) {
                                "No matching recordings"
                            } else stringResource(R.string.library_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (uiState.searchQuery.isNotBlank()) {
                                "Try a different keyword or clear your folder filter."
                            } else stringResource(R.string.library_empty_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(uiState.recordings, key = { it.id }) { recording ->
                        RecordingCard(
                            recording = recording,
                            playbackState = playbackState,
                            isMergeMode = uiState.isMergeMode,
                            isSelectedForMerge = uiState.selectedForMerge.contains(recording.id),
                            onCardClick = {
                                if (uiState.isMergeMode) {
                                    viewModel.toggleMergeSelection(recording.id)
                                } else {
                                    viewModel.openFullPlayer(recording)
                                }
                            },
                            onCardLongClick = {
                                if (!uiState.isMergeMode) {
                                    viewModel.enterMergeMode(recording.id)
                                }
                            },
                            onPlayPause = { viewModel.togglePlay(recording) },
                            onEnhance = { onEnhanceAudio(recording) },
                            onNormalize = { viewModel.normalizeRecording(recording) },
                            onEffects = { effectsTarget = recording },
                            onMerge = { viewModel.enterMergeMode(recording.id) },
                            onRename = { renameTarget = recording },
                            onMoveFolder = { moveTarget = recording },
                            onShare = {
                                val intent = viewModel.buildShareIntent(recording)
                                if (intent != null) {
                                    context.startActivity(Intent.createChooser(intent, "Share ${recording.title}"))
                                } else {
                                    onShowMessage("Audio file could not be shared.")
                                }
                            },
                            onExport = { viewModel.exportRecording(recording) },
                            onConvert = { convertTarget = recording },
                            onTrim = { trimTarget = recording },
                            onSplit = { splitTarget = recording },
                            onDelete = { deleteTarget = recording }
                        )
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        RenameRecordingDialog(
            currentTitle = target.title,
            onDismiss = { renameTarget = null },
            onConfirm = { newTitle ->
                viewModel.renameRecording(target, newTitle)
                renameTarget = null
            }
        )
    }

    deleteTarget?.let { target ->
        DeleteConfirmDialog(
            title = target.title,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                viewModel.deleteRecording(target)
                deleteTarget = null
            }
        )
    }

    moveTarget?.let { target ->
        MoveToFolderDialog(
            currentFolder = target.folderName,
            existingFolders = uiState.folders,
            onDismiss = { moveTarget = null },
            onConfirm = { folder ->
                viewModel.moveToFolder(target, folder)
                moveTarget = null
            }
        )
    }

    convertTarget?.let { target ->
        ConvertFormatDialog(
            recording = target,
            supportsMp3Encoder = viewModel.capabilities.supportsMp3Encoder,
            onDismiss = { convertTarget = null },
            onConfirm = { format ->
                viewModel.convertRecording(target, format)
                convertTarget = null
            }
        )
    }

    trimTarget?.let { target ->
        TrimRecordingDialog(
            recording = target,
            onDismiss = { trimTarget = null },
            onConfirm = { start, end ->
                viewModel.trimRecording(target, start, end)
                trimTarget = null
            }
        )
    }

    splitTarget?.let { target ->
        SplitRecordingDialog(
            recording = target,
            onDismiss = { splitTarget = null },
            onConfirm = { splitMs ->
                viewModel.splitRecording(target, splitMs)
                splitTarget = null
            }
        )
    }

    effectsTarget?.let { target ->
        AudioEffectsDialog(
            recording = target,
            onDismiss = { effectsTarget = null },
            onConfirm = { voiceEq, fadeIn, fadeOut ->
                viewModel.applyEffects(target, voiceEq, fadeIn, fadeOut)
                effectsTarget = null
            }
        )
    }

    if (showExtractFormatDialog) {
        ExtractAudioFormatDialog(
            onDismiss = { showExtractFormatDialog = false },
            onConfirm = { format ->
                pendingExtractFormat = format
                showExtractFormatDialog = false
                videoExtractLauncher.launch(arrayOf("video/*"))
            }
        )
    }

    if (showMergeDialog) {
        MergeRecordingsDialog(
            count = uiState.selectedForMerge.size,
            onDismiss = { showMergeDialog = false },
            onConfirm = { title, format ->
                viewModel.mergeSelected(title, format)
                showMergeDialog = false
            }
        )
    }
}

sealed interface LibraryEditAction {
    data class Trim(val recording: RecordingEntity) : LibraryEditAction
    data class Split(val recording: RecordingEntity) : LibraryEditAction
    data class Convert(val recording: RecordingEntity) : LibraryEditAction
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordingCard(
    recording: RecordingEntity,
    playbackState: PlaybackState,
    isMergeMode: Boolean,
    isSelectedForMerge: Boolean,
    onCardClick: () -> Unit,
    onCardLongClick: () -> Unit,
    onPlayPause: () -> Unit,
    onEnhance: () -> Unit,
    onNormalize: () -> Unit,
    onEffects: () -> Unit,
    onMerge: () -> Unit,
    onRename: () -> Unit,
    onMoveFolder: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onConvert: () -> Unit,
    onTrim: () -> Unit,
    onSplit: () -> Unit,
    onDelete: () -> Unit
) {
    val isCurrent = playbackState.recordingId == recording.id
    val isPlaying = isCurrent && playbackState.isPlaying
    val progress = if (isCurrent && playbackState.durationMs > 0L) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(
                onClick = onCardClick,
                onLongClick = onCardLongClick
            )
            .testTag("recording_card_${recording.id}"),
        shape = RoundedCornerShape(18.dp),
        color = if (isCurrent || isSelectedForMerge) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isCurrent || isSelectedForMerge) 1.5.dp else 1.dp,
            color = when {
                isSelectedForMerge -> MaterialTheme.colorScheme.secondary
                isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isMergeMode) {
                    Icon(
                        imageVector = if (isSelectedForMerge) Icons.Rounded.CheckCircle
                        else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelectedForMerge) MaterialTheme.colorScheme.secondary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                } else {
                    IconButton(
                        onClick = onPlayPause,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (isPlaying) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.primaryContainer
                            )
                            .testTag("play_button_${recording.id}")
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pause ${recording.title}" else "Play ${recording.title}",
                            tint = if (isPlaying) MaterialTheme.colorScheme.background
                            else MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = recording.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${Formatters.formatShortDate(recording.createdAt)} · ${recording.folderName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!isMergeMode) {
                    Box {
                        IconButton(
                            onClick = { menuOpen = true },
                            modifier = Modifier.testTag("menu_button_${recording.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "More options for ${recording.title}",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Enhance Audio") },
                                leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, tint = StudioCyan) },
                                onClick = { menuOpen = false; onEnhance() }
                            )
                            DropdownMenuItem(
                                text = { Text("Convert format") },
                                leadingIcon = { Icon(Icons.Rounded.SwapHoriz, null) },
                                onClick = { menuOpen = false; onConvert() }
                            )
                            DropdownMenuItem(
                                text = { Text("Normalize audio") },
                                leadingIcon = { Icon(Icons.Rounded.Equalizer, null) },
                                onClick = { menuOpen = false; onNormalize() }
                            )
                            DropdownMenuItem(
                                text = { Text("Audio effects (EQ / Fade)") },
                                leadingIcon = { Icon(Icons.Rounded.Tune, null) },
                                onClick = { menuOpen = false; onEffects() }
                            )
                            DropdownMenuItem(
                                text = { Text("Merge recordings") },
                                leadingIcon = { Icon(Icons.Rounded.MergeType, null) },
                                onClick = { menuOpen = false; onMerge() }
                            )
                            DropdownMenuItem(
                                text = { Text("Trim") },
                                leadingIcon = { Icon(Icons.Rounded.ContentCut, null) },
                                onClick = { menuOpen = false; onTrim() }
                            )
                            DropdownMenuItem(
                                text = { Text("Split") },
                                leadingIcon = { Icon(Icons.Rounded.CallSplit, null) },
                                onClick = { menuOpen = false; onSplit() }
                            )
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                onClick = { menuOpen = false; onRename() }
                            )
                            DropdownMenuItem(
                                text = { Text("Move to folder") },
                                leadingIcon = { Icon(Icons.Rounded.DriveFileMove, null) },
                                onClick = { menuOpen = false; onMoveFolder() }
                            )
                            DropdownMenuItem(
                                text = { Text("Share") },
                                leadingIcon = { Icon(Icons.Rounded.Share, null) },
                                onClick = { menuOpen = false; onShare() }
                            )
                            DropdownMenuItem(
                                text = { Text("Export to device") },
                                leadingIcon = { Icon(Icons.Rounded.FileDownload, null) },
                                onClick = { menuOpen = false; onExport() }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = { menuOpen = false; onDelete() }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Waveform preview row
            MiniWaveformPreview(
                peaks = recording.waveformPeaks,
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Metadata chips row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                ) {
                    MetaBadge(
                        text = recording.audioFormat.shortBadge,
                        highlighted = true
                    )
                    if (recording.origin != RecordingOrigin.ORIGINAL) {
                        MetaBadge(
                            text = recording.origin.badgeLabel,
                            accentGreen = recording.origin == RecordingOrigin.ENHANCED
                        )
                    } else {
                        MetaBadge(text = "ORIGINAL")
                    }
                    MetaBadge(text = Formatters.formatFileSize(recording.fileSizeBytes))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = Formatters.formatDuration(recording.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (recording.processingSummary.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = recording.processingSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun MetaBadge(
    text: String,
    highlighted: Boolean = false,
    accentGreen: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = when {
            accentGreen -> MeterGreen.copy(alpha = 0.16f)
            highlighted -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        }
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = when {
                accentGreen -> MeterGreen
                highlighted -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

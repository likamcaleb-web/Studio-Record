package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.RecordingEntity
import com.example.data.model.AudioFormat
import java.util.Locale

@Composable
fun RenameRecordingDialog(
    currentTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember(currentTitle) { mutableStateOf(currentTitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename Recording") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("Recording name") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text.trim()) },
                enabled = text.trim().isNotEmpty(),
                modifier = Modifier.testTag("rename_confirm_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun DeleteConfirmDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete Recording?") },
        text = {
            Text(
                "\"$title\" will be permanently removed from your device. This action cannot be undone.",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.testTag("delete_confirm_button")
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun MoveToFolderDialog(
    currentFolder: String,
    existingFolders: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val suggestions = remember(existingFolders) {
        (listOf("General", "Voice Notes", "Interviews", "Music", "Podcasts") + existingFolders)
            .distinct()
    }
    var customFolder by remember { mutableStateOf(currentFolder) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to Folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = customFolder,
                    onValueChange = { customFolder = it },
                    singleLine = true,
                    label = { Text("Folder name") },
                    modifier = Modifier.fillMaxWidth()
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    suggestions.take(6).forEach { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { customFolder = folder }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = customFolder.equals(folder, ignoreCase = true),
                                onClick = { customFolder = folder }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(folder, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(customFolder.trim().ifBlank { "General" }) }
            ) { Text("Move") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun ConvertFormatDialog(
    recording: RecordingEntity,
    supportsMp3Encoder: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: (AudioFormat) -> Unit
) {
    val options = AudioFormat.entries.filter { it != recording.audioFormat }
    var selected by remember {
        mutableStateOf(
            options.firstOrNull { it != AudioFormat.MP3 || supportsMp3Encoder } ?: AudioFormat.WAV
        )
    }

    val isLossyToLossless = selected.isLossless && !recording.audioFormat.isLossless

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Convert Audio Format") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "Convert \"${recording.title}\" (${recording.audioFormat.displayName}) using bundled offline FFmpeg. Original is always preserved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                options.forEach { format ->
                    val available = format != AudioFormat.MP3 || supportsMp3Encoder
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = available) { selected = format }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected == format,
                            onClick = { if (available) selected = format },
                            enabled = available
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = format.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (available) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                            Text(
                                text = format.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (isLossyToLossless) {
                    Text(
                        text = "Note: Converting ${recording.audioFormat.displayName} to ${selected.displayName} creates a lossless container, but cannot restore detail already discarded by compression.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selected) },
                enabled = selected != AudioFormat.MP3 || supportsMp3Encoder,
                modifier = Modifier.testTag("convert_confirm_button")
            ) { Text("Convert") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun ExtractAudioFormatDialog(
    onDismiss: () -> Unit,
    onConfirm: (AudioFormat) -> Unit
) {
    val formats = listOf(
        AudioFormat.MP3,
        AudioFormat.M4A,
        AudioFormat.WAV,
        AudioFormat.FLAC,
        AudioFormat.AAC,
        AudioFormat.OGG,
        AudioFormat.OPUS
    )
    var selected by remember { mutableStateOf(AudioFormat.MP3) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Extract Audio Format") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Choose the output audio format for the extracted video track. Processing runs 100% offline via FFmpeg.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    formats.forEach { fmt ->
                        FilterChip(
                            selected = selected == fmt,
                            onClick = { selected = fmt },
                            label = { Text(fmt.shortBadge) },
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selected) }) { Text("Select Video") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun AudioEffectsDialog(
    recording: RecordingEntity,
    onDismiss: () -> Unit,
    onConfirm: (voiceEq: Boolean, fadeInSec: Float, fadeOutSec: Float) -> Unit
) {
    var voiceEq by remember { mutableStateOf(true) }
    var fadeInSec by remember { mutableFloatStateOf(0.5f) }
    var fadeOutSec by remember { mutableFloatStateOf(0.5f) }
    val maxFade = ((recording.durationMs / 1000f) * 0.35f).coerceIn(0.5f, 5f)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Audio Effects (FFmpeg)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Apply studio filtering and fades to a new copy of \"${recording.title}\".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Voice EQ & Rumble Cut", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "High-pass 85 Hz, presence boost & compression",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = voiceEq, onCheckedChange = { voiceEq = it })
                }
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Fade In", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            String.format(Locale.US, "%.1fs", fadeInSec),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Slider(
                        value = fadeInSec.coerceAtMost(maxFade),
                        onValueChange = { fadeInSec = it },
                        valueRange = 0f..maxFade
                    )
                }
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Fade Out", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            String.format(Locale.US, "%.1fs", fadeOutSec),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Slider(
                        value = fadeOutSec.coerceAtMost(maxFade),
                        onValueChange = { fadeOutSec = it },
                        valueRange = 0f..maxFade
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(voiceEq, fadeInSec, fadeOutSec) },
                enabled = voiceEq || fadeInSec > 0.05f || fadeOutSec > 0.05f
            ) { Text("Apply Effects") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun TrimRecordingDialog(
    recording: RecordingEntity,
    onDismiss: () -> Unit,
    onConfirm: (startMs: Long, endMs: Long) -> Unit
) {
    val totalMs = recording.durationMs.coerceAtLeast(1000L)
    var range by remember { mutableStateOf(0f..1f) }
    val startMs = (range.start * totalMs).toLong()
    val endMs = (range.endInclusive * totalMs).toLong()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trim Recording") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Select the segment to keep. A new trimmed copy will be saved.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MiniWaveformPreview(
                    peaks = recording.waveformPeaks,
                    progress = 0f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                )
                RangeSlider(
                    value = range,
                    onValueChange = { newRange ->
                        if ((newRange.endInclusive - newRange.start) * totalMs >= 250f) {
                            range = newRange
                        }
                    },
                    valueRange = 0f..1f
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Start: ${Formatters.formatTimer(startMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        "End: ${Formatters.formatTimer(endMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                Text(
                    "New length: ${Formatters.formatTimer((endMs - startMs).coerceAtLeast(0L))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(startMs, endMs) },
                enabled = endMs - startMs >= 250L
            ) { Text("Save Trim") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun SplitRecordingDialog(
    recording: RecordingEntity,
    onDismiss: () -> Unit,
    onConfirm: (splitMs: Long) -> Unit
) {
    val totalMs = recording.durationMs.coerceAtLeast(1000L)
    var fraction by remember { mutableFloatStateOf(0.5f) }
    val splitMs = (fraction * totalMs).toLong().coerceIn(250L, totalMs - 250L)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Split Recording") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Choose where to split into Part 1 and Part 2.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                MiniWaveformPreview(
                    peaks = recording.waveformPeaks,
                    progress = fraction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                )
                Slider(
                    value = fraction,
                    onValueChange = { fraction = it.coerceIn(0.05f, 0.95f) }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Part 1: ${Formatters.formatTimer(splitMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        "Part 2: ${Formatters.formatTimer((totalMs - splitMs).coerceAtLeast(0L))}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(splitMs) }) { Text("Split") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun MergeRecordingsDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: (title: String, format: AudioFormat) -> Unit
) {
    var title by remember { mutableStateOf("Merged Mix") }
    var selectedFormat by remember { mutableStateOf(AudioFormat.M4A) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Merge $count Recordings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    label = { Text("Output name") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Output format",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        AudioFormat.M4A,
                        AudioFormat.MP3,
                        AudioFormat.WAV,
                        AudioFormat.FLAC,
                        AudioFormat.AAC,
                        AudioFormat.OGG,
                        AudioFormat.OPUS
                    ).forEach { fmt ->
                        FilterChip(
                            selected = selectedFormat == fmt,
                            onClick = { selectedFormat = fmt },
                            label = { Text(fmt.shortBadge) },
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title.trim().ifBlank { "Merged Mix" }, selectedFormat) }
            ) { Text("Merge") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun LicensesDialog(
    licenseText: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open-Source Licenses") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = licenseText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close") }
        }
    )
}

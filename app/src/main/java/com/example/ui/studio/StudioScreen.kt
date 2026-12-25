package com.example.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.AudioFormat
import com.example.data.model.QualityPreset
import com.example.data.model.RecordingStatus
import com.example.ui.components.AudioLevelMeter
import com.example.ui.components.Formatters
import com.example.ui.components.LiveStudioWaveform
import com.example.ui.components.RenameRecordingDialog
import com.example.ui.theme.MeterAmber
import com.example.ui.theme.MeterGreen
import com.example.ui.theme.RecordRed
import com.example.ui.theme.StudioCyan

@Composable
fun StudioScreen(
    viewModel: StudioViewModel,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onOpenLibrary: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val caps = viewModel.capabilities

    val isIdle = session.status == RecordingStatus.IDLE || session.status == RecordingStatus.ERROR
    val isRecording = session.status == RecordingStatus.RECORDING
    val isPaused = session.status == RecordingStatus.PAUSED
    val isSaving = session.status == RecordingStatus.SAVING

    val effectiveFormat = if (!isIdle) session.activeFormat else prefs.defaultFormat
    val effectiveSampleRate = if (!isIdle) session.activeSampleRate else prefs.effectiveSampleRate(caps)
    val effectiveBitrate = if (!isIdle) session.activeBitrate else {
        if (effectiveFormat == AudioFormat.WAV) {
            effectiveSampleRate * (if (prefs.effectiveStereo(caps)) 2 else 1) * prefs.effectiveBitDepth(caps)
        } else prefs.effectiveBitrate(caps)
    }
    val effectiveBitDepth = if (!isIdle) session.activeBitDepth else prefs.effectiveBitDepth(caps)
    val effectiveStereo = if (!isIdle) session.activeStereo else prefs.effectiveStereo(caps)
    val activeMicName = if (!isIdle) session.activeMicLabel else {
        caps.inputDevices.firstOrNull { it.id == prefs.selectedMicId }?.label ?: "Built-in Mic"
    }

    // When automatic naming is disabled, offer an immediate rename dialog after saving
    var promptRenameAfterSave by remember { mutableStateOf(false) }
    LaunchedEffect(session.lastSavedId, prefs.autoNamingEnabled) {
        if (session.lastSavedId != null && !prefs.autoNamingEnabled) {
            promptRenameAfterSave = true
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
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
                .widthIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Minimal Brand & Status Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.secondary
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = "Studio Record",
                            tint = Color.White,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Studio Record",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                SessionStatusPill(status = session.status)
            }

            // Permission card (only shown when missing)
            AnimatedVisibility(visible = !hasMicPermission) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = stringResource(R.string.mic_permission_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.mic_permission_rationale),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = onRequestMicPermission,
                            modifier = Modifier.testTag("grant_mic_permission_button")
                        ) {
                            Text(stringResource(R.string.action_grant_permission))
                        }
                    }
                }
            }

            // Interruption / Low-storage warning banner
            AnimatedVisibility(visible = session.warningMessage != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MeterAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, MeterAmber.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MeterAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = session.warningMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.clearWarning() }) { Text("OK") }
                    }
                }
            }

            // Error banner
            AnimatedVisibility(visible = session.errorMessage != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = session.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.clearError() }) { Text("OK") }
                    }
                }
            }

            // Auto-saved toast card
            AnimatedVisibility(visible = session.lastSavedTitle != null && isIdle && !promptRenameAfterSave) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            viewModel.clearSavedBanner()
                            onOpenLibrary()
                        },
                    shape = RoundedCornerShape(14.dp),
                    color = MeterGreen.copy(alpha = 0.13f),
                    border = BorderStroke(1.dp, MeterGreen.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MeterGreen,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Saved \"${session.lastSavedTitle}\" · Open Library",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(26.dp))

            // Large Digital HH:MM:SS Recording Timer
            Text(
                text = Formatters.formatTimerHms(session.elapsedMs),
                style = MaterialTheme.typography.displayLarge,
                color = when {
                    isRecording -> MaterialTheme.colorScheme.onBackground
                    isPaused -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.onBackground.copy(alpha = 0.92f)
                },
                modifier = Modifier.testTag("studio_timer_text")
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Clean Spec + Mic Subtitle
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (hasMicPermission) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                    contentDescription = null,
                    tint = if (!hasMicPermission) MaterialTheme.colorScheme.error
                    else if (isRecording) RecordRed
                    else MeterGreen,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = buildString {
                        append(activeMicName)
                        append(" · ")
                        append(effectiveFormat.displayName)
                        append(" · ")
                        append(Formatters.formatSampleRate(effectiveSampleRate))
                        append(" · ")
                        if (effectiveFormat == AudioFormat.WAV) append("${effectiveBitDepth}-bit")
                        else append(Formatters.formatBitrate(effectiveBitrate))
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (session.estimatedBytes > 0L || session.liveRnnoiseActive || !session.statusDetail.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (session.estimatedBytes > 0L) {
                        Text(
                            text = Formatters.formatFileSize(session.estimatedBytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    if (session.liveRnnoiseActive) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = StudioCyan.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, StudioCyan.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = "AI NR · Voice ${(session.liveSpeechProb * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = StudioCyan,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    } else if (!session.statusDetail.isNullOrBlank()) {
                        Text(
                            text = session.statusDetail.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Real-time Animated Audio Waveform
            LiveStudioWaveform(
                amplitudes = session.waveformHistory,
                isRecording = isRecording,
                isPaused = isPaused,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(146.dp)
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Professional Segmented Audio Level Meter
            AudioLevelMeter(
                rmsLevel = session.currentLevel,
                peakLevel = session.peakLevel,
                dbLevel = session.dbLevel,
                isStereo = effectiveStereo,
                isActive = isRecording
            )

            Spacer(modifier = Modifier.height(24.dp))

            // Central Large Circular Record Button + Pause/Resume/Stop Deck
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isRecording || isPaused) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FilledIconButton(
                            onClick = { viewModel.discardRecording(context) },
                            modifier = Modifier
                                .size(56.dp)
                                .testTag("discard_recording_button"),
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Discard recording",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Discard",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(56.dp))
                }

                RecordGlowButton(
                    status = session.status,
                    liveLevel = session.currentLevel,
                    onClick = {
                        when {
                            !hasMicPermission -> onRequestMicPermission()
                            isIdle -> viewModel.startRecording(context)
                            isRecording -> viewModel.pauseRecording(context)
                            isPaused -> viewModel.resumeRecording(context)
                        }
                    }
                )

                if (isRecording || isPaused) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FilledIconButton(
                            onClick = { viewModel.stopRecording(context) },
                            modifier = Modifier
                                .size(56.dp)
                                .testTag("stop_recording_button"),
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop and save recording",
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Stop",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                } else if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(36.dp),
                        color = MaterialTheme.colorScheme.secondary,
                        strokeWidth = 3.dp
                    )
                } else {
                    Spacer(modifier = Modifier.size(56.dp))
                }
            }

            Spacer(modifier = Modifier.height(26.dp))

            // Compact AI Noise Reduction toggle + Quick Format & Quality Selectors
            AnimatedVisibility(visible = isIdle) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Compact AI Noise Reduction pill
                    Surface(
                        onClick = {
                            if (caps.supportsRnnoise) {
                                viewModel.toggleLiveNoiseReduction(!prefs.liveNoiseReductionEnabled)
                            } else {
                                onShowMessage("Offline RNNoise engine unavailable on this ABI.")
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = if (prefs.liveNoiseReductionEnabled) {
                            StudioCyan.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        border = BorderStroke(
                            width = if (prefs.liveNoiseReductionEnabled) 1.5.dp else 1.dp,
                            color = if (prefs.liveNoiseReductionEnabled) {
                                StudioCyan
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("studio_ai_nr_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = if (prefs.liveNoiseReductionEnabled) StudioCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = when {
                                    prefs.unprocessedModeEnabled -> "Raw Capture"
                                    prefs.liveNoiseReductionEnabled && prefs.aiNoiseReductionEnabled -> "AI Noise Reduction"
                                    else -> "AI Noise Reduction"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = if (prefs.liveNoiseReductionEnabled && !prefs.unprocessedModeEnabled) StudioCyan else MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (prefs.liveNoiseReductionEnabled && !prefs.unprocessedModeEnabled) {
                                    StudioCyan.copy(alpha = 0.25f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                }
                            ) {
                                Text(
                                    text = when {
                                        prefs.unprocessedModeEnabled -> "RAW"
                                        prefs.liveNoiseReductionEnabled && prefs.aiNoiseReductionEnabled -> "ON · ${prefs.noiseReductionPreset.label}"
                                        else -> "OFF"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (prefs.liveNoiseReductionEnabled && !prefs.unprocessedModeEnabled) StudioCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        listOf(AudioFormat.WAV, AudioFormat.AAC, AudioFormat.MP3).forEach { format ->
                            val displaySelected = effectiveFormat == format
                            CompactSelectionChip(
                                label = format.displayName,
                                badge = if (format == AudioFormat.MP3) "FFmpeg" else null,
                                selected = displaySelected,
                                dimmed = false,
                                onClick = { viewModel.selectFormat(format) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("format_chip_${format.extension}")
                            )
                        }
                    }

                    // Minimal Quick Quality Selector (Standard / High / Studio)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        listOf(QualityPreset.STANDARD, QualityPreset.HIGH, QualityPreset.STUDIO).forEach { preset ->
                            val selected = prefs.defaultQuality == preset && !prefs.useCustomAdvanced
                            CompactSelectionChip(
                                label = preset.label,
                                badge = null,
                                selected = selected,
                                dimmed = false,
                                onClick = { viewModel.selectQuality(preset) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("quality_chip_${preset.name.lowercase()}")
                            )
                        }
                    }
                }
            }

            if (!isIdle) {
                Text(
                    text = when (session.status) {
                        RecordingStatus.RECORDING -> "Recording active · Tap center to pause"
                        RecordingStatus.PAUSED -> "Paused · Tap center to resume or Stop to save"
                        RecordingStatus.SAVING -> session.statusDetail ?: "Finalizing and saving audio…"
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(18.dp))
        }
    }

    if (promptRenameAfterSave && session.lastSavedId != null && session.lastSavedTitle != null) {
        RenameRecordingDialog(
            currentTitle = session.lastSavedTitle!!,
            onDismiss = {
                promptRenameAfterSave = false
            },
            onConfirm = { newTitle ->
                val savedId = session.lastSavedId
                promptRenameAfterSave = false
                if (savedId != null) {
                    viewModel.renameSavedRecording(savedId, newTitle)
                    onShowMessage("Saved \"$newTitle\"")
                }
            }
        )
    }
}

@Composable
private fun RecordGlowButton(
    status: RecordingStatus,
    liveLevel: Float,
    onClick: () -> Unit
) {
    val isRecording = status == RecordingStatus.RECORDING
    val isPaused = status == RecordingStatus.PAUSED
    val isSaving = status == RecordingStatus.SAVING

    val infiniteTransition = rememberInfiniteTransition(label = "record_glow")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    val buttonColor by animateColorAsState(
        targetValue = when {
            isRecording -> RecordRed
            isPaused -> StudioCyan
            else -> MaterialTheme.colorScheme.primary
        },
        label = "record_btn_color"
    )

    val glowColor = if (isRecording) RecordRed else MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier.size(138.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val baseRadius = size.minDimension * 0.36f
            val reactivity = if (isRecording) (liveLevel * 18.dp.toPx()) else 0f
            val outerRadius = baseRadius + 16.dp.toPx() + (pulse * 6.dp.toPx()) + reactivity
            val outerAlpha = when {
                isRecording -> 0.30f - pulse * 0.08f
                isPaused -> 0.18f
                else -> 0.18f + pulse * 0.06f
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowColor.copy(alpha = outerAlpha),
                        glowColor.copy(alpha = 0f)
                    ),
                    radius = outerRadius
                ),
                radius = outerRadius
            )
            drawCircle(
                color = buttonColor.copy(alpha = 0.28f),
                radius = baseRadius + 7.dp.toPx()
            )
        }

        Button(
            onClick = onClick,
            enabled = !isSaving,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = buttonColor,
                contentColor = Color.White
            ),
            modifier = Modifier
                .size(92.dp)
                .testTag("record_primary_button")
        ) {
            when {
                isRecording -> Icon(
                    imageVector = Icons.Rounded.Pause,
                    contentDescription = "Pause recording",
                    modifier = Modifier.size(40.dp)
                )
                isPaused -> Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Resume recording",
                    tint = MaterialTheme.colorScheme.background,
                    modifier = Modifier.size(42.dp)
                )
                isSaving -> CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    color = Color.White,
                    strokeWidth = 3.dp
                )
                else -> Icon(
                    imageVector = Icons.Rounded.FiberManualRecord,
                    contentDescription = "Start recording",
                    modifier = Modifier.size(42.dp)
                )
            }
        }
    }
}

@Composable
private fun SessionStatusPill(status: RecordingStatus) {
    val (label, color) = when (status) {
        RecordingStatus.IDLE -> stringResource(R.string.status_ready) to MaterialTheme.colorScheme.secondary
        RecordingStatus.RECORDING -> stringResource(R.string.status_recording) to RecordRed
        RecordingStatus.PAUSED -> stringResource(R.string.status_paused) to StudioCyan
        RecordingStatus.SAVING -> stringResource(R.string.status_saving) to MeterGreen
        RecordingStatus.ERROR -> stringResource(R.string.status_error) to MaterialTheme.colorScheme.error
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = color
            )
        }
    }
}

@Composable
private fun CompactSelectionChip(
    label: String,
    badge: String?,
    selected: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = when {
        selected -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = when {
        selected -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val textColor = when {
        dimmed -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        selected -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = textColor,
                maxLines = 1
            )
            if (badge != null) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    maxLines = 1
                )
            }
        }
    }
}

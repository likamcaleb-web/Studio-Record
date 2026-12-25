package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SettingsVoice
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AppThemeMode
import com.example.data.model.AudioFormat
import com.example.data.model.NoiseReductionPreset
import com.example.data.model.ProcessingPerformanceMode
import com.example.data.model.QualityPreset
import com.example.data.model.StorageLocation
import com.example.ui.components.Formatters
import com.example.ui.components.LicensesDialog
import com.example.ui.theme.MeterAmber
import com.example.ui.theme.MeterGreen
import com.example.ui.theme.StudioCyan
import java.util.Locale

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    hasMicPermission: Boolean = true,
    onRequestMicPermission: () -> Unit = {},
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val micTest by viewModel.micTestState.collectAsStateWithLifecycle()
    val storage by viewModel.storageStats.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val caps = viewModel.capabilities

    var showPrefixDialog by remember { mutableStateOf(false) }
    var showMicDialog by remember { mutableStateOf(false) }
    var showStorageDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }

    LaunchedEffect(message) {
        if (message != null) {
            onShowMessage(message!!)
            viewModel.clearMessage()
        }
    }

    val effectiveSampleRate = prefs.effectiveSampleRate(caps)
    val effectiveBitrate = prefs.effectiveBitrate(caps)
    val effectiveBitDepth = prefs.effectiveBitDepth(caps)
    val effectiveStereo = prefs.effectiveStereo(caps)
    val selectedMic = caps.inputDevices.firstOrNull { it.id == prefs.selectedMicId }
        ?: caps.inputDevices.firstOrNull()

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
                .widthIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Preferences are saved offline automatically",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 1. AUDIO SETTINGS
            SettingsSectionCard(title = "AUDIO SETTINGS", icon = Icons.Rounded.Tune) {
                Text(
                    text = "Default recording format",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AudioFormat.entries.forEach { format ->
                        FilterChip(
                            selected = prefs.defaultFormat == format,
                            onClick = { viewModel.setDefaultFormat(format) },
                            label = { Text(format.displayName) },
                            modifier = Modifier.testTag("settings_format_${format.extension}")
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "WAV, AAC, and M4A record directly. MP3, FLAC, OGG, and Opus capture a lossless PCM master then encode offline via bundled FFmpeg.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Default recording quality",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QualityPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = prefs.defaultQuality == preset && !prefs.useCustomAdvanced,
                            onClick = { viewModel.setDefaultQuality(preset) },
                            label = { Text(preset.label) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Sample rate (hardware-verified)",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    caps.supportedSampleRates.forEach { rate ->
                        FilterChip(
                            selected = effectiveSampleRate == rate,
                            onClick = { viewModel.setSampleRate(rate) },
                            label = { Text(Formatters.formatSampleRate(rate)) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Bitrate (AAC / M4A)",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                val bitrateChoices = listOf(64000, 96000, 128000, 192000, 256000, 320000)
                    .filter { it <= caps.maxAacBitrate.coerceAtLeast(128000) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    bitrateChoices.forEach { br ->
                        FilterChip(
                            selected = effectiveBitrate == br,
                            onClick = { viewModel.setBitrate(br) },
                            label = { Text("${br / 1000} kbps") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Bit depth (WAV)",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    caps.supportedBitDepths.forEach { depth ->
                        FilterChip(
                            selected = effectiveBitDepth == depth,
                            onClick = { viewModel.setBitDepth(depth) },
                            label = { Text("$depth-bit PCM") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsActionRow(
                    title = "Microphone input",
                    subtitle = selectedMic?.label ?: "System Default",
                    actionLabel = "Select",
                    onClick = { showMicDialog = true }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleRow(
                    title = "Stereo recording",
                    subtitle = if (caps.supportsStereo) {
                        "Dual-channel L/R capture where hardware allows"
                    } else "Not supported by this device's mic hardware",
                    checked = effectiveStereo,
                    enabled = caps.supportsStereo,
                    onCheckedChange = viewModel::setStereo,
                    testTag = "toggle_stereo"
                )

                SettingsToggleRow(
                    title = "Noise reduction",
                    subtitle = if (caps.supportsNoiseSuppressor) {
                        "Hardware Acoustic Noise Suppressor"
                    } else "Not available on this device",
                    checked = prefs.noiseReductionEnabled && caps.supportsNoiseSuppressor,
                    enabled = caps.supportsNoiseSuppressor,
                    onCheckedChange = viewModel::setNoiseReduction,
                    testTag = "toggle_noise_reduction"
                )

                SettingsToggleRow(
                    title = "Automatic gain control",
                    subtitle = if (caps.supportsAgc) {
                        "Balances quiet and loud speech automatically (off recommended for studio)"
                    } else "Not available on this device",
                    checked = prefs.agcEnabled && caps.supportsAgc && !prefs.unprocessedModeEnabled,
                    enabled = caps.supportsAgc && !prefs.unprocessedModeEnabled,
                    onCheckedChange = viewModel::setAgc,
                    testTag = "toggle_agc"
                )

                SettingsToggleRow(
                    title = "Unprocessed capture mode",
                    subtitle = if (caps.supportsUnprocessedSource) {
                        "Uses raw UNPROCESSED mic source with all effects bypassed for clean comparison"
                    } else "Uses clean MIC source with AEC/NS/AGC bypassed for comparison",
                    checked = prefs.unprocessedModeEnabled,
                    enabled = true,
                    onCheckedChange = viewModel::setUnprocessedModeEnabled,
                    testTag = "toggle_unprocessed_mode"
                )
            }

            // 2. AUDIO PROCESSING (FFmpeg + RNNoise)
            SettingsSectionCard(title = "AUDIO PROCESSING", icon = Icons.Rounded.AutoAwesome) {
                SettingsToggleRow(
                    title = "AI Noise Reduction (RNNoise)",
                    subtitle = "75 Hz rumble filter + offline neural denoising — runs in airplane mode",
                    checked = prefs.aiNoiseReductionEnabled,
                    enabled = caps.supportsRnnoise,
                    onCheckedChange = viewModel::setAiNoiseReductionEnabled,
                    testTag = "toggle_ai_noise_reduction"
                )

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Noise reduction preset",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NoiseReductionPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = prefs.noiseReductionPreset == preset,
                            onClick = { viewModel.setNoiseReductionPreset(preset) },
                            enabled = caps.supportsRnnoise,
                            label = { Text(preset.label) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_nr_preset_${preset.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = prefs.noiseReductionPreset.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Advanced strength (dry/wet)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "${(prefs.defaultNoiseStrength * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Slider(
                        value = prefs.defaultNoiseStrength,
                        onValueChange = viewModel::setDefaultNoiseStrength,
                        valueRange = 0f..1f,
                        modifier = Modifier.testTag("settings_nr_strength_slider")
                    )
                }

                SettingsToggleRow(
                    title = "Live noise reduction (optional)",
                    subtitle = "Runs RNNoise during capture with anti-aliased resampling. Auto-falls back if CPU gets busy.",
                    checked = prefs.liveNoiseReductionEnabled && prefs.aiNoiseReductionEnabled && !prefs.unprocessedModeEnabled,
                    enabled = caps.supportsRnnoise && !prefs.unprocessedModeEnabled,
                    onCheckedChange = viewModel::setLiveNoiseReductionEnabled,
                    testTag = "toggle_live_rnnoise"
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Default export format (Enhance / Convert)",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AudioFormat.entries.forEach { format ->
                        FilterChip(
                            selected = prefs.defaultExportFormat == format,
                            onClick = { viewModel.setDefaultExportFormat(format) },
                            label = { Text(format.displayName) },
                            modifier = Modifier.testTag("settings_export_format_${format.extension}")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Default export quality",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QualityPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = prefs.defaultExportQuality == preset,
                            onClick = { viewModel.setDefaultExportQuality(preset) },
                            label = { Text(preset.label) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Processing performance mode",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProcessingPerformanceMode.entries.forEach { mode ->
                        FilterChip(
                            selected = prefs.processingPerformanceMode == mode,
                            onClick = { viewModel.setProcessingPerformanceMode(mode) },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("settings_perf_${mode.name.lowercase()}")
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = prefs.processingPerformanceMode.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 3. AUDIO DIAGNOSTICS (Real measurements only — never simulated)
            SettingsSectionCard(title = "AUDIO DIAGNOSTICS", icon = Icons.Rounded.GraphicEq) {
                Text(
                    text = if (diagnostics.hasSessionData) {
                        "Showing real measurements from your last recording or mic test."
                    } else {
                        "Record audio or run the microphone test below to inspect real device measurements."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))

                DiagnosticRow(
                    label = "Mic input level",
                    value = if (diagnostics.hasSessionData) String.format(Locale.US, "%.1f dBFS", diagnostics.micInputRmsDbFs) else "—"
                )
                DiagnosticRow(
                    label = "Peak level",
                    value = if (diagnostics.hasSessionData) String.format(Locale.US, "%.1f dBFS", diagnostics.peakDbFs) else "—"
                )
                DiagnosticRow(
                    label = "Clipping detection",
                    value = if (diagnostics.hasSessionData) {
                        if (diagnostics.clippingCount > 0) "${diagnostics.clippingCount} clipped chunks" else "None detected"
                    } else "—",
                    highlightColor = if (diagnostics.hasSessionData && diagnostics.clippingCount > 0) MeterAmber else null
                )
                DiagnosticRow(
                    label = "Est. noise floor",
                    value = if (diagnostics.hasSessionData) String.format(Locale.US, "%.1f dBFS", diagnostics.estimatedNoiseFloorDbFs) else "—"
                )
                DiagnosticRow(
                    label = "Actual sample rate",
                    value = if (diagnostics.actualSampleRate > 0) Formatters.formatSampleRate(diagnostics.actualSampleRate) else "—"
                )
                DiagnosticRow(
                    label = "Active format",
                    value = diagnostics.activeFormat
                )
                DiagnosticRow(
                    label = "Audio source",
                    value = diagnostics.activeAudioSource
                )
                DiagnosticRow(
                    label = "Active effects",
                    value = diagnostics.activeEffects
                )
                DiagnosticRow(
                    label = "Hardware support",
                    value = "UNPROC:${if (caps.supportsUnprocessedSource) "Yes" else "No"} · AEC:${if (caps.supportsAcousticEchoCanceler) "Yes" else "No"} · NS:${if (caps.supportsNoiseSuppressor) "Yes" else "No"} · AGC:${if (caps.supportsAgc) "Yes" else "No"}"
                )
                DiagnosticRow(
                    label = "RNNoise init",
                    value = diagnostics.rnnoiseInitStatus
                )
                DiagnosticRow(
                    label = "RNNoise status",
                    value = diagnostics.rnnoiseProcessingStatus
                )
                DiagnosticRow(
                    label = "FFmpeg available",
                    value = if (diagnostics.ffmpegAvailable) "Yes (bundled offline)" else "Unavailable",
                    highlightColor = if (diagnostics.ffmpegAvailable) MeterGreen else MeterAmber
                )
                DiagnosticRow(
                    label = "Processing latency",
                    value = if (diagnostics.avgProcessLatencyMs > 0f) {
                        String.format(Locale.US, "%.2f ms avg · %.2f ms max", diagnostics.avgProcessLatencyMs, diagnostics.maxProcessLatencyMs)
                    } else "—"
                )
                DiagnosticRow(
                    label = "Buffer underruns",
                    value = if (diagnostics.hasSessionData) "${diagnostics.bufferUnderrunCount}" else "—"
                )
                DiagnosticRow(
                    label = "Live NR fallback",
                    value = diagnostics.liveFallbackStatus
                )

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Microphone Noise Test (4s)",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "Captures a temporary sample to cache (never touches your Library), runs RNNoise at ${(prefs.defaultNoiseStrength * 100).toInt()}%, and lets you compare Original vs Noise-Reduced.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                if (micTest.isRunning) {
                    Text(
                        text = micTest.stageLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioCyan
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { micTest.progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = StudioCyan
                    )
                } else {
                    Button(
                        onClick = {
                            if (hasMicPermission) {
                                viewModel.runMicTest(context)
                            } else {
                                onRequestMicPermission()
                            }
                        },
                        enabled = !micTest.isRunning,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("diagnostics_run_mic_test_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (hasMicPermission) "Run 4-Second Mic Test" else "Grant Mic Permission for Test")
                    }
                }

                micTest.errorMessage?.let { err ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                micTest.result?.let { res ->
                    Spacer(modifier = Modifier.height(10.dp))
                    res.metrics?.let { m ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Noise floor: %.1f dBFS → %.1f dBFS (%+.1f dB)",
                                        m.original.noiseFloorDbFs,
                                        m.processed.noiseFloorDbFs,
                                        m.noiseFloorDeltaDb
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (m.noiseFloorDeltaDb <= -1f) MeterGreen else StudioCyan
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Peak: %.1f → %.1f dBFS · Clips: %d → %d",
                                        m.original.peakDbFs,
                                        m.processed.peakDbFs,
                                        m.original.clippingCount,
                                        m.processed.clippingCount
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.playMicTest(MicTestPlaybackMode.ORIGINAL) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("diagnostics_play_original")
                        ) {
                            Icon(
                                imageVector = if (micTest.playingMode == MicTestPlaybackMode.ORIGINAL) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Original", maxLines = 1)
                        }
                        Button(
                            onClick = { viewModel.playMicTest(MicTestPlaybackMode.DENOISED) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("diagnostics_play_denoised")
                        ) {
                            Icon(
                                imageVector = if (micTest.playingMode == MicTestPlaybackMode.DENOISED) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Denoised", maxLines = 1)
                        }
                    }
                }
            }

            // 4. RECORDING SETTINGS
            SettingsSectionCard(title = "RECORDING SETTINGS", icon = Icons.Rounded.SettingsVoice) {
                SettingsToggleRow(
                    title = "Automatic recording naming",
                    subtitle = if (prefs.autoNamingEnabled) {
                        "Saves automatically as \"${prefs.namingPrefix} Dec 24, 14:30\""
                    } else "Prompts you to name each recording after stopping",
                    checked = prefs.autoNamingEnabled,
                    enabled = true,
                    onCheckedChange = viewModel::setAutoNamingEnabled,
                    testTag = "toggle_auto_naming"
                )

                if (prefs.autoNamingEnabled) {
                    SettingsActionRow(
                        title = "Naming prefix",
                        subtitle = prefs.namingPrefix,
                        actionLabel = "Edit",
                        onClick = { showPrefixDialog = true }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsToggleRow(
                    title = "Keep recording when screen is off",
                    subtitle = "Holds a partial wake lock so long sessions don't pause when locked",
                    checked = prefs.keepRecordingScreenOff,
                    enabled = true,
                    onCheckedChange = viewModel::setKeepRecordingScreenOff,
                    testTag = "toggle_screen_off"
                )

                SettingsToggleRow(
                    title = "Prevent screen sleep",
                    subtitle = "Keep the display awake while actively recording",
                    checked = prefs.preventScreenSleep,
                    enabled = true,
                    onCheckedChange = viewModel::setPreventScreenSleep,
                    testTag = "toggle_keep_awake"
                )

                SettingsToggleRow(
                    title = "Recording notification controls",
                    subtitle = "Show Pause, Resume, and Stop buttons in the notification shade",
                    checked = prefs.showNotificationControls,
                    enabled = true,
                    onCheckedChange = viewModel::setShowNotificationControls,
                    testTag = "toggle_notif_controls"
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                SettingsActionRow(
                    title = "Default storage location",
                    subtitle = prefs.storageLocation.label,
                    actionLabel = "Change",
                    onClick = { showStorageDialog = true }
                )
            }

            // 3. STORAGE MANAGEMENT
            SettingsSectionCard(title = "STORAGE", icon = Icons.Rounded.Storage) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${storage.recordingCount} recordings",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = Formatters.formatFileSize(storage.usedBytes),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                val denom = (storage.usedBytes + storage.availableBytes).coerceAtLeast(1L)
                val usedFraction = (storage.usedBytes.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { usedFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = MaterialTheme.colorScheme.secondary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${Formatters.formatFileSize(storage.availableBytes)} free · Low-storage guard stops safely at 10 MB",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { viewModel.clearTempCache() },
                    modifier = Modifier.testTag("clear_cache_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CleaningServices,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Clean temporary audio cache")
                }
            }

            // 4. APPEARANCE
            SettingsSectionCard(title = "APPEARANCE", icon = Icons.Rounded.DarkMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppThemeMode.entries.forEach { mode ->
                        val selected = prefs.themeMode == mode
                        Surface(
                            onClick = { viewModel.setThemeMode(mode) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("theme_option_${mode.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = if (mode == AppThemeMode.DARK) Icons.Rounded.DarkMode
                                    else Icons.Rounded.LightMode,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.secondary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) MaterialTheme.colorScheme.secondary
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // 5. ABOUT
            SettingsSectionCard(title = "ABOUT STUDIO RECORD", icon = Icons.Rounded.Info) {
                Text(
                    text = "Studio Record · v1.2",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Fully offline Android audio studio. No cloud processing, no accounts, no ads, and no internet permission required. Tuned for Android 12+ ARM64 phones including Nokia G21.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "FFmpegKit Audio 8.1.9 (LGPL-3.0): ${if (caps.supportsFfmpeg) "Bundled" else "Unavailable"} · RNNoise KMP 1.0.2 (BSD-3): ${if (caps.supportsRnnoise) "Bundled" else "Unavailable"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { showLicensesDialog = true },
                    modifier = Modifier.testTag("view_licenses_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("View Open-Source Licenses")
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    if (showPrefixDialog) {
        var text by remember(prefs.namingPrefix) { mutableStateOf(prefs.namingPrefix) }
        AlertDialog(
            onDismissRequest = { showPrefixDialog = false },
            title = { Text("Default Recording Prefix") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Prefix") },
                    supportingText = { Text("Example: ${text.ifBlank { "Take" }} Dec 24, 14:30") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.setNamingPrefix(text)
                    showPrefixDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showPrefixDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showMicDialog) {
        AlertDialog(
            onDismissRequest = { showMicDialog = false },
            title = { Text("Select Microphone Input") },
            text = {
                Column {
                    caps.inputDevices.forEach { dev ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setSelectedMicId(dev.id)
                                    showMicDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = prefs.selectedMicId == dev.id,
                                onClick = {
                                    viewModel.setSelectedMicId(dev.id)
                                    showMicDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(dev.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    dev.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMicDialog = false }) { Text("Close") }
            }
        )
    }

    if (showStorageDialog) {
        AlertDialog(
            onDismissRequest = { showStorageDialog = false },
            title = { Text("Default Storage Location") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StorageLocation.entries.forEach { loc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setStorageLocation(loc)
                                    showStorageDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = prefs.storageLocation == loc,
                                onClick = {
                                    viewModel.setStorageLocation(loc)
                                    showStorageDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(loc.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    loc.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showStorageDialog = false }) { Text("Close") }
            }
        )
    }

    if (showLicensesDialog) {
        val text = remember { viewModel.loadLicenseNotices() }
        LicensesDialog(
            licenseText = text,
            onDismiss = { showLicensesDialog = false }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )
        }
        Text(
            text = actionLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
    highlightColor: androidx.compose.ui.graphics.Color? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.45f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = highlightColor ?: MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.55f)
        )
    }
}

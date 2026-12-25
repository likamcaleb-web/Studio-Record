package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MeterAmber
import com.example.ui.theme.MeterGreen
import com.example.ui.theme.MeterRed
import com.example.ui.theme.RecordRed
import com.example.ui.theme.StudioCyan
import kotlin.math.max
import kotlin.math.min

@Composable
fun LiveStudioWaveform(
    amplitudes: List<Float>,
    isRecording: Boolean,
    isPaused: Boolean,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val accentCyan = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val idleLineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    val playheadColor = if (isRecording) RecordRed else accentCyan

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .semantics {
                contentDescription = when {
                    isRecording -> "Live microphone waveform active"
                    isPaused -> "Microphone waveform paused"
                    else -> "Microphone waveform ready"
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 14.dp)) {
            val w = size.width
            val h = size.height
            val centerY = h / 2f

            // Subtle horizontal reference gridlines (-6dB, 0dB center, -6dB)
            val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 8f), 0f)
            drawLine(
                color = gridColor,
                start = Offset(0f, h * 0.2f),
                end = Offset(w, h * 0.2f),
                strokeWidth = 1f,
                pathEffect = dash
            )
            drawLine(
                color = gridColor,
                start = Offset(0f, h * 0.8f),
                end = Offset(w, h * 0.8f),
                strokeWidth = 1f,
                pathEffect = dash
            )
            drawLine(
                color = idleLineColor,
                start = Offset(0f, centerY),
                end = Offset(w, centerY),
                strokeWidth = 1.5f
            )

            val totalBars = 64
            val gap = 3.dp.toPx()
            val barWidth = ((w - gap * (totalBars - 1)) / totalBars).coerceAtLeast(2f)

            val rightEdge = w - barWidth
            if (amplitudes.isEmpty() && !isRecording && !isPaused) {
                // Idle calm studio baseline dots
                for (i in 0 until totalBars) {
                    val x = i * (barWidth + gap)
                    drawRoundRect(
                        color = idleLineColor,
                        topLeft = Offset(x, centerY - 2f),
                        size = Size(barWidth, 4f),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    )
                }
            } else {
                val visible = amplitudes.takeLast(totalBars)
                val offsetIndex = totalBars - visible.size
                val barBrush = Brush.verticalGradient(
                    colors = if (isPaused) {
                        listOf(
                            primaryColor.copy(alpha = 0.45f),
                            accentCyan.copy(alpha = 0.55f),
                            primaryColor.copy(alpha = 0.45f)
                        )
                    } else {
                        listOf(accentCyan, primaryColor, accentCyan)
                    }
                )
                for (i in 0 until totalBars) {
                    val x = i * (barWidth + gap)
                    val amp = if (i < offsetIndex) 0.02f else visible[i - offsetIndex].coerceIn(0.02f, 1f)
                    val barHeight = max(4f, amp * h * 0.92f)
                    val topY = centerY - barHeight / 2f
                    drawRoundRect(
                        brush = if (i < offsetIndex) {
                            Brush.verticalGradient(listOf(idleLineColor, idleLineColor))
                        } else barBrush,
                        topLeft = Offset(x, topY),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    )
                }

                // Active right-edge recording head
                if (isRecording || isPaused) {
                    drawLine(
                        color = playheadColor.copy(alpha = if (isPaused) 0.5f else 0.95f),
                        start = Offset(rightEdge + barWidth / 2f, 0f),
                        end = Offset(rightEdge + barWidth / 2f, h),
                        strokeWidth = 2.dp.toPx()
                    )
                }
            }
        }
    }
}

@Composable
fun AudioLevelMeter(
    rmsLevel: Float,
    peakLevel: Float,
    dbLevel: Float,
    isStereo: Boolean,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val mutedText = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isStereo) "INPUT METER · L/R" else "INPUT METER · MONO",
                style = MaterialTheme.typography.labelSmall,
                color = mutedText
            )
            Text(
                text = if (isActive) Formatters.formatDb(dbLevel) else "−∞ dB",
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    !isActive -> mutedText
                    dbLevel > -4f -> MeterRed
                    dbLevel > -14f -> MeterAmber
                    else -> StudioCyan
                }
            )
        }
        Spacer(modifier = Modifier.height(6.dp))

        val displayLevel = if (isActive) (rmsLevel * 1.9f).coerceIn(0f, 1f) else 0f
        val displayPeak = if (isActive) peakLevel.coerceIn(0f, 1f) else 0f

        SegmentedMeterBar(
            level = displayLevel,
            peak = displayPeak,
            trackColor = trackColor,
            height = 10.dp
        )

        if (isStereo) {
            Spacer(modifier = Modifier.height(5.dp))
            SegmentedMeterBar(
                level = (displayLevel * 0.96f).coerceIn(0f, 1f),
                peak = (displayPeak * 0.98f).coerceIn(0f, 1f),
                trackColor = trackColor,
                height = 10.dp
            )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("−60", "−36", "−18", "−6", "0 dB").forEach { mark ->
                Text(
                    text = mark,
                    style = MaterialTheme.typography.labelSmall,
                    color = mutedText.copy(alpha = 0.7f)
                )
            }
        }
    }
}

@Composable
private fun SegmentedMeterBar(
    level: Float,
    peak: Float,
    trackColor: Color,
    height: Dp
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val segments = 30
        val gap = 2.dp.toPx()
        val segWidth = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(1f)
        val activeSegments = (level * segments).toInt()
        val peakIndex = ((peak * (segments - 1)).toInt()).coerceIn(0, segments - 1)

        for (i in 0 until segments) {
            val x = i * (segWidth + gap)
            val fraction = i.toFloat() / segments
            val litColor = when {
                fraction >= 0.85f -> MeterRed
                fraction >= 0.65f -> MeterAmber
                else -> MeterGreen
            }
            val color = when {
                i < activeSegments -> litColor
                peak > 0.04f && i == peakIndex -> litColor.copy(alpha = 0.9f)
                else -> trackColor
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(x, 0f),
                size = Size(segWidth, size.height),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            )
        }
    }
}

@Composable
fun MiniWaveformPreview(
    peaks: List<Float>,
    progress: Float = 0f,
    modifier: Modifier = Modifier
) {
    val activeColor = MaterialTheme.colorScheme.secondary
    val inactiveColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val bars = if (peaks.size >= 8) peaks else List(36) { 0.14f }

    Canvas(modifier = modifier) {
        val count = min(bars.size, 44)
        val gap = 2.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val centerY = size.height / 2f
        val step = bars.size.toFloat() / count

        for (i in 0 until count) {
            val peak = bars[(i * step).toInt().coerceIn(0, bars.lastIndex)].coerceIn(0.08f, 1f)
            val barH = max(3f, peak * size.height * 0.9f)
            val x = i * (barWidth + gap)
            val frac = i.toFloat() / count.toFloat()
            drawRoundRect(
                color = if (progress > 0f && frac <= progress) activeColor else inactiveColor,
                topLeft = Offset(x, centerY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
fun InteractiveWaveformScrubber(
    peaks: List<Float>,
    progress: Float,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val playedBrush = Brush.verticalGradient(
        listOf(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.primary)
    )
    val unplayedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    val cursorColor = MaterialTheme.colorScheme.secondary
    val bars = if (peaks.size >= 12) peaks else List(64) { 0.16f }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeekFraction(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeekFraction(frac)
                }
            }
            .semantics { contentDescription = "Interactive audio waveform scrubber" }
    ) {
        val count = 64
        val gap = 2.5.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val centerY = size.height / 2f
        val step = bars.size.toFloat() / count

        for (i in 0 until count) {
            val idx = (i * step).toInt().coerceIn(0, bars.lastIndex)
            val amp = bars[idx].coerceIn(0.06f, 1f)
            val barH = max(5f, amp * size.height * 0.88f)
            val x = i * (barWidth + gap)
            val frac = i.toFloat() / count.toFloat()
            if (frac <= progress) {
                drawRoundRect(
                    brush = playedBrush,
                    topLeft = Offset(x, centerY - barH / 2f),
                    size = Size(barWidth, barH),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            } else {
                drawRoundRect(
                    color = unplayedColor,
                    topLeft = Offset(x, centerY - barH / 2f),
                    size = Size(barWidth, barH),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }

        val cursorX = (progress.coerceIn(0f, 1f) * size.width)
        drawLine(
            color = cursorColor,
            start = Offset(cursorX, 4.dp.toPx()),
            end = Offset(cursorX, size.height - 4.dp.toPx()),
            strokeWidth = 2.5.dp.toPx()
        )
        drawCircle(
            color = cursorColor,
            radius = 5.dp.toPx(),
            center = Offset(cursorX, 6.dp.toPx())
        )
    }
}

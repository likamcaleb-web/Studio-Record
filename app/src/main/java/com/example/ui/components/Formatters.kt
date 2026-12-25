package com.example.ui.components

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formatters {

    fun formatTimer(elapsedMs: Long, showTenths: Boolean = true): String {
        val safe = elapsedMs.coerceAtLeast(0L)
        val totalSeconds = safe / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        val tenths = (safe % 1000L) / 100L
        return when {
            hours > 0 && showTenths ->
                String.format(Locale.US, "%02d:%02d:%02d.%d", hours, minutes, seconds, tenths)
            hours > 0 ->
                String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
            showTenths ->
                String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
            else ->
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatDuration(ms: Long): String = formatTimer(ms, showTenths = false)

    fun formatTimerHms(elapsedMs: Long): String {
        val safe = elapsedMs.coerceAtLeast(0L)
        val totalSeconds = safe / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    fun formatFileSize(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L).toDouble()
        return when {
            b >= 1_073_741_824.0 -> String.format(Locale.US, "%.2f GB", b / 1_073_741_824.0)
            b >= 1_048_576.0 -> String.format(Locale.US, "%.1f MB", b / 1_048_576.0)
            b >= 1_024.0 -> String.format(Locale.US, "%.0f KB", b / 1_024.0)
            else -> "${bytes.coerceAtLeast(0L)} B"
        }
    }

    fun formatSampleRate(hz: Int): String {
        return if (hz % 1000 == 0) {
            "${hz / 1000} kHz"
        } else {
            String.format(Locale.US, "%.1f kHz", hz / 1000f)
        }
    }

    fun formatBitrate(bps: Int): String {
        return if (bps >= 1_000_000) {
            String.format(Locale.US, "%.1f Mbps", bps / 1_000_000f)
        } else {
            "${bps / 1000} kbps"
        }
    }

    fun formatDb(db: Float): String {
        if (db <= -59.5f) return "−∞ dB"
        return String.format(Locale.US, "%+.0f dB", db)
    }

    fun formatDateTime(epochMs: Long): String {
        val fmt = SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault())
        return fmt.format(Date(epochMs))
    }

    fun formatShortDate(epochMs: Long): String {
        val fmt = SimpleDateFormat("MMM d · HH:mm", Locale.getDefault())
        return fmt.format(Date(epochMs))
    }
}

package com.yuererg.videosikistirici.core

import java.util.Locale

private val TR = Locale.forLanguageTag("tr-TR")

/** Android ayarları gibi ondalık birim kullanır (1 MB = 1.000.000 bayt). */
fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(TR, "%.2f GB", bytes / 1e9)
    bytes >= 100_000_000 -> String.format(TR, "%.0f MB", bytes / 1e6)
    bytes >= 1_000_000 -> String.format(TR, "%.1f MB", bytes / 1e6)
    else -> String.format(TR, "%.0f KB", (bytes / 1e3).coerceAtLeast(1.0))
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) String.format(TR, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(TR, "%d:%02d", s / 60, s % 60)
}

/** 3840x2160 -> "4K", 1920x1080 -> "1080p" */
fun formatResolution(width: Int, height: Int): String? {
    val short = minOf(width, height)
    return when {
        short <= 0 -> null
        short >= 4320 -> "8K"
        short >= 2160 -> "4K"
        else -> "${short}p"
    }
}

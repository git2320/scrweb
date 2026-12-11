package com.scrweb.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1) return "$bytes B"
    val mb = kb / 1024.0
    return when {
        mb < 1 -> String.format(Locale.US, "%.0f KB", kb)
        mb < 1000 -> String.format(Locale.US, "%.1f MB", mb)
        else -> String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}

fun formatWhen(timestamp: Long): String {
    if (timestamp <= 0) return ""
    return SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(timestamp))
}

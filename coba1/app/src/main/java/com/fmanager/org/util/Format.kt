package com.fmanager.org.util

import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Ukuran file ringkas, mis. "512 B", "1.5 KB". Mengikuti locale perangkat. */
fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes / 1024.0
    var i = 0
    while (value >= 1024 && i < units.lastIndex) {
        value /= 1024
        i++
    }
    return String.format(Locale.getDefault(), "%.1f %s", value, units[i])
}

/** Tanggal singkat sesuai locale perangkat. */
fun formatDate(millis: Long): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(Date(millis))

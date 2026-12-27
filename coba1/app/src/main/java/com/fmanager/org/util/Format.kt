package com.fmanager.org.util

import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val SIZE_UNITS = arrayOf("KB", "MB", "GB", "TB")

private class CachedDateFormat(val locale: Locale, val formatter: DateFormat)

private val dateFormatCache = ThreadLocal<CachedDateFormat>()

/** Ukuran file ringkas, mis. "512 B", "1.5 KB". Mengikuti [locale] (default: locale perangkat). */
fun formatSize(bytes: Long, locale: Locale = Locale.getDefault()): String {
    if (bytes < 1024) return "$bytes B"
    var value = bytes / 1024.0
    var i = 0
    while (value >= 1024 && i < SIZE_UNITS.lastIndex) {
        value /= 1024
        i++
    }
    return String.format(locale, "%.1f %s", value, SIZE_UNITS[i])
}

/** Tanggal singkat sesuai [locale] (default: locale perangkat). Aman dipakai paralel per thread. */
fun formatDate(millis: Long, locale: Locale = Locale.getDefault()): String {
    val cached = dateFormatCache.get()
    val formatter = if (cached != null && cached.locale == locale) {
        cached.formatter
    } else {
        DateFormat.getDateInstance(DateFormat.MEDIUM, locale).also {
            dateFormatCache.set(CachedDateFormat(locale, it))
        }
    }
    return formatter.format(Date(millis))
}
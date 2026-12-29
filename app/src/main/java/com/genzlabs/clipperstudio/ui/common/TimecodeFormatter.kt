package com.genzlabs.clipperstudio.ui.common

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToLong

object TimecodeFormatter {
    private val tcRegex = Regex("""^(\d{1,3}):([0-5]\d):([0-5]\d)(?:\.(\d{1,3}))?$""")

    fun formatMs(ms: Long): String {
        val safe = max(0L, ms)
        val h = safe / 3_600_000L
        val m = (safe / 60_000L) % 60L
        val s = (safe / 1_000L) % 60L
        val rem = safe % 1_000L
        return "%02d:%02d:%02d.%03d".format(h, m, s, rem)
    }

    fun formatSec(seconds: Double): String = formatMs((max(0.0, seconds) * 1000.0).roundToLong())

    fun formatShort(seconds: Double): String {
        val total = max(0L, floor(seconds).toLong())
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    fun parseToSeconds(value: String): Double {
        val m = tcRegex.matchEntire(value.trim())
            ?: throw IllegalArgumentException("Use HH:MM:SS or HH:MM:SS.mmm, e.g. 00:02:15.000.")
        val h = m.groupValues[1].toLong()
        val min = m.groupValues[2].toLong()
        val s = m.groupValues[3].toLong()
        val frac = m.groupValues[4].padEnd(3, '0').toLongOrNull() ?: 0L
        return h * 3600.0 + min * 60.0 + s + frac / 1000.0
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return "%.1f MB".format(mb)
        return "%.2f GB".format(mb / 1024.0)
    }
}

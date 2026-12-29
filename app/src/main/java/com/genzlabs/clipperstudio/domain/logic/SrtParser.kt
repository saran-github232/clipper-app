package com.genzlabs.clipperstudio.domain.logic

import com.genzlabs.clipperstudio.domain.model.SrtCue
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

object SrtParser {
    private val timeRegex = Regex("""^(\d{2,}):(\d{2}):(\d{2})[,.](\d{3})\s+-->\s+(\d{2,}):(\d{2}):(\d{2})[,.](\d{3})$""")
    private val htmlRegex = Regex("""<[^>]*>""")
    private val hashtagRegex = Regex("""#[\p{L}\p{N}_]+""")
    private val controlCharsRegex = Regex("""[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]""")

    fun stamp(seconds: Double): String {
        val ms = (max(0.0, seconds) * 1000.0).roundToLong()
        val h = ms / 3_600_000
        val m = (ms / 60_000) % 60
        val s = (ms / 1_000) % 60
        val rem = ms % 1_000
        return "%02d:%02d:%02d,%03d".format(h, m, s, rem)
    }

    fun parseSrt(text: String): List<SrtCue> {
        require(text.length <= 2_000_000) { "Subtitle file is too large." }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        return trimmed.replace("\r", "")
            .split(Regex("""\n\s*\n"""))
            .map { block ->
                val lines = block.split("\n").toMutableList()
                if (lines.firstOrNull()?.matches(Regex("""^\d+$""")) == true) {
                    lines.removeAt(0)
                }
                val match = lines.firstOrNull()?.let { timeRegex.find(it) }
                    ?: throw IllegalArgumentException("Invalid SRT. Each cue needs a timestamp and text.")
                lines.removeAt(0)
                require(lines.isNotEmpty()) { "Invalid SRT. Missing cue text." }
                val g = match.groupValues.drop(1).map { it.toInt() }
                val start = g[0] * 3600 + g[1] * 60 + g[2] + g[3] / 1000.0
                val end = g[4] * 3600 + g[5] * 60 + g[6] + g[7] / 1000.0
                require(end > start) { "Subtitle end must follow its start." }
                val body = lines.joinToString("\n")
                    .replace(htmlRegex, "")
                    .replace("{", "")
                    .replace("}", "")
                SrtCue(start, end, body)
            }
    }

    fun clipSrt(cues: List<SrtCue>, startSec: Double, durationSec: Double): String {
        val endSec = startSec + durationSec
        return cues.filter { it.endSec > startSec && it.startSec < endSec }
            .mapIndexed { i, c ->
                val s = max(0.0, c.startSec - startSec)
                val e = min(durationSec, c.endSec - startSec)
                "${i + 1}\n${stamp(s)} --> ${stamp(e)}\n${c.text}\n"
            }
            .joinToString("\n")
    }

    fun extractSnapPoints(srt: String): List<Double> {
        return runCatching {
            parseSrt(srt)
                .filter { Regex("""[.?!…]["')\]]?$""").containsMatchIn(it.text.trim()) || (it.endSec - it.startSec) >= 1.5 }
                .map { it.endSec }
        }.getOrDefault(emptyList())
    }

    fun sanitizeCaption(text: String, maxHashtags: Int = 30): String {
        var cleaned = text.replace("\r\n", "\n")
            .replace(controlCharsRegex, "")
            .replace(Regex("""\n{4,}"""), "\n\n\n")
            .trim()
        var count = 0
        cleaned = hashtagRegex.replace(cleaned) { m ->
            count += 1
            if (count <= maxHashtags) m.value else ""
        }
        cleaned = cleaned.replace(Regex("""[ \t]{2,}"""), " ").trim()
        if (cleaned.length > 2200) cleaned = cleaned.take(2197).trimEnd() + "..."
        return cleaned
    }
}

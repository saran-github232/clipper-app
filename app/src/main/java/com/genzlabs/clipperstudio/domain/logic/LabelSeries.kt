package com.genzlabs.clipperstudio.domain.logic

/**
 * Port of shared/label-series.mjs:
 *  "Part 1"  -> "Part 1", "Part 2", "Part 3"
 *  "Part 05" -> "Part 05", "Part 06", "Part 07"
 *  "Episode" -> "Episode 1", "Episode 2", "Episode 3"
 *  "Ep {n}"  -> "Ep 1", "Ep 2", "Ep 3"
 */
object LabelSeries {
    sealed interface Template {
        data class Placeholder(val raw: String, val start: Int) : Template
        data class Numbered(val prefix: String, val suffix: String, val start: Int, val padWidth: Int) : Template
        data class Append(val base: String, val start: Int) : Template
    }

    private val placeholderRegex = Regex("\\{(part|n)}", RegexOption.IGNORE_CASE)
    private val trailingNumberRegex = Regex("^(.*?)(\\d+)([^\\d]*)$")

    fun parseSeriesTemplate(rawText: String, explicitStart: Int? = null): Template? {
        val text = rawText.trim().take(100)
        if (text.isEmpty()) return null

        if (placeholderRegex.containsMatchIn(text)) {
            val start = (explicitStart ?: 1).coerceAtLeast(0)
            return Template.Placeholder(text, start)
        }

        val match = trailingNumberRegex.find(text)
        if (match != null) {
            val (prefix, digits, suffix) = match.destructured
            val detected = digits.toIntOrNull() ?: 1
            val start = (explicitStart ?: detected).coerceAtLeast(0)
            val padWidth = if (digits.length > 1 && digits.startsWith("0")) digits.length else 0
            return Template.Numbered(prefix, suffix, start, padWidth)
        }

        val start = (explicitStart ?: 1).coerceAtLeast(0)
        return Template.Append(text, start)
    }

    fun resolveClipLabel(
        text: String,
        mode: String = "series",
        index: Int = 0,
        startNumber: Int? = null,
        customLabel: String = "",
    ): String {
        if (mode == "custom") return customLabel.trim().take(100)
        val clean = text.trim().take(100)
        if (clean.isEmpty()) return ""
        if (mode == "fixed") return clean

        val parsed = parseSeriesTemplate(clean, startNumber) ?: return ""
        val safeIdx = index.coerceAtLeast(0)
        return when (parsed) {
            is Template.Placeholder -> placeholderRegex.replace(parsed.raw, (parsed.start + safeIdx).toString())
            is Template.Numbered -> {
                val n = parsed.start + safeIdx
                val formatted = if (parsed.padWidth > 0) n.toString().padStart(parsed.padWidth, '0') else n.toString()
                "${parsed.prefix}$formatted${parsed.suffix}"
            }
            is Template.Append -> "${parsed.base} ${parsed.start + safeIdx}"
        }
    }

    fun buildPreview(
        text: String,
        mode: String = "series",
        count: Int = 3,
        startNumber: Int? = null,
        customLabels: List<String> = emptyList(),
    ): List<String> {
        val total = count.coerceIn(0, 200)
        return (0 until total).map { i ->
            resolveClipLabel(text, mode, i, startNumber, customLabels.getOrElse(i) { "" })
        }
    }
}

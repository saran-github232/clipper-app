package com.genzlabs.clipperstudio.domain.logic

import com.genzlabs.clipperstudio.domain.model.HookScoreResult

/**
 * Exact port of server/agents/hook-scorer.mjs.
 */
object HookScorer {
    private val curiosityRegex = Regex(
        """\b(why|how|secret|mistake|truth|stop|never|always|actually|nobody|wait|what if|here's)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val genericIntroRegex = Regex(
        """^(hey guys|welcome back|hello everyone|in this video|today we)""",
        RegexOption.IGNORE_CASE,
    )

    fun score(text: String): HookScoreResult {
        val clean = text.trim()
        if (clean.isEmpty()) {
            return HookScoreResult(
                score = 25,
                label = "Missing",
                openingLine = "",
                tips = listOf("Add an opening line or transcript to score the hook."),
            )
        }
        val first = clean.split(Regex("""[.!?\n]""")).firstOrNull()?.trim().orEmpty()
        val words = first.split(Regex("""\s+""")).filter { it.isNotBlank() }
        var score = 50
        val tips = mutableListOf<String>()

        if (words.size in 5..18) {
            score += 12
        } else if (words.size > 26) {
            score -= 10
            tips.add("Shorten the opening sentence for faster punch.")
        }

        if (curiosityRegex.containsMatchIn(first)) {
            score += 14
        } else {
            tips.add("Open with a curiosity trigger (why, how, mistake, truth, what if).")
        }

        if (Regex("""\d+""").containsMatchIn(first)) score += 8
        if (Regex("""[?!]""").containsMatchIn(clean.take(first.length + 1))) score += 6
        if (genericIntroRegex.containsMatchIn(first)) {
            score -= 18
            tips.add("Cut generic intro greetings (\"Hey guys\", \"In this video\") — start at the hook.")
        }

        score = score.coerceIn(0, 100)
        val label = when {
            score >= 80 -> "Strong"
            score >= 60 -> "Good"
            score >= 40 -> "Average"
            else -> "Weak"
        }
        return HookScoreResult(score, label, first.take(120), tips)
    }
}

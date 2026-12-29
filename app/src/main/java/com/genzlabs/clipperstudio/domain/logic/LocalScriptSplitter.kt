package com.genzlabs.clipperstudio.domain.logic

import com.genzlabs.clipperstudio.domain.model.StoryScene
import java.util.UUID

/**
 * Offline fallback storyboard planner (ported from script-to-video.mjs).
 */
object LocalScriptSplitter {
    private val motions = listOf("zoom-in", "pan-right", "zoom-out", "pan-left")

    fun split(scriptText: String, templateId: String = "editorial-vox", defaultDurationSec: Int = 5): List<StoryScene> {
        val raw = scriptText.trim()
        require(raw.isNotEmpty()) { "Enter a script or topic prompt first." }

        val sentences = raw.replace("\r\n", "\n")
            .split(Regex("""(?<=[.!?])\s+|\n{2,}"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val chunks = mutableListOf<String>()
        for (s in sentences) {
            if (s.length <= 220) {
                chunks.add(s)
            } else {
                val words = s.split(Regex("""\s+"""))
                words.chunked(24).forEach { chunks.add(it.joinToString(" ")) }
            }
        }

        val limited = chunks.take(24)
        return limited.mapIndexed { i, line ->
            val title = when (i) {
                0 -> "Opening Hook"
                limited.lastIndex -> "Closing"
                else -> "Scene ${i + 1}"
            }
            val estDur = (line.split(Regex("""\s+""")).size / 2.6).roundToIntClamped(defaultDurationSec)
            StoryScene(
                id = UUID.randomUUID().toString(),
                order = i + 1,
                title = title,
                narration = line,
                visualPrompt = "${line.take(140)} — cinematic editorial lighting, clean composition",
                durationSec = estDur,
                cameraMotion = motions[i % motions.size],
                templateId = templateId,
                status = "ready_local",
            )
        }
    }

    private fun Double.roundToIntClamped(fallback: Int): Int {
        val v = if (this <= 0.5) fallback else kotlin.math.round(this).toInt()
        return v.coerceIn(3, 12)
    }
}

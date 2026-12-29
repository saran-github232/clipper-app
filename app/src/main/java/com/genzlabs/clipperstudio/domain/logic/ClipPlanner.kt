package com.genzlabs.clipperstudio.domain.logic

import com.genzlabs.clipperstudio.domain.model.ClipRange
import com.genzlabs.clipperstudio.domain.model.HeaderLayout
import com.genzlabs.clipperstudio.domain.model.PlannedClip
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Port of server/media.mjs clip planners (exact bounds & remainder semantics).
 */
object ClipPlanner {
    const val MAX_SOURCE_SECONDS = 10_800.0 // 3 hours
    val SUPPORTED_BATCH_INTERVALS = setOf(60, 90, 120, 150, 180)
    const val MIN_FREE_SPACE_BYTES = 512L * 1024L * 1024L // 512 MB

    fun planClips(durationSec: Double, intervalSec: Int): List<PlannedClip> {
        require(durationSec.isFinite() && durationSec > 0.0 && durationSec <= MAX_SOURCE_SECONDS) {
            "Source duration must be between zero and 3 hours."
        }
        require(intervalSec in SUPPORTED_BATCH_INTERVALS) {
            "Choose a supported clip length (60, 90, 120, 150, or 180 seconds)."
        }
        val count = kotlin.math.ceil(durationSec / intervalSec).toInt()
        return (0 until count).map { i ->
            val start = i * intervalSec.toDouble()
            val dur = min(intervalSec.toDouble(), durationSec - start)
            PlannedClip(part = i + 1, startSec = start, endSec = start + dur, durationSec = dur)
        }
    }

    fun planRanges(durationSec: Double, ranges: List<ClipRange>, merge: Boolean = false): List<PlannedClip> {
        require(durationSec.isFinite() && durationSec > 0.0 && durationSec <= MAX_SOURCE_SECONDS) {
            "Videos must be at most 3 hours."
        }
        require(ranges.isNotEmpty() && ranges.size <= 100) {
            "Add between 1 and 100 time ranges."
        }
        if (merge) {
            require(ranges.size >= 2) { "Choose at least two ranges to merge." }
        }
        return ranges.mapIndexed { i, r ->
            require(
                r.startSec.isFinite() && r.endSec.isFinite() &&
                    r.startSec >= 0.0 && r.endSec <= durationSec + 0.05 && r.endSec > r.startSec
            ) {
                "Range ${i + 1}: start and end must be inside the video, with end after start."
            }
            val dur = min(durationSec, r.endSec) - r.startSec
            if (merge) {
                require(dur <= 180.001) { "Range ${i + 1}: each merged clip must be at most 3 minutes." }
            }
            PlannedClip(
                part = i + 1,
                startSec = r.startSec,
                endSec = min(durationSec, r.endSec),
                durationSec = dur,
                headerLabel = r.label.ifBlank { "Part ${i + 1}" },
            )
        }
    }

    fun planWindowedClips(
        durationSec: Double,
        fromSec: Double = 0.0,
        toSec: Double? = null,
        clipLengthSec: Double = 120.0,
        snapPoints: List<Double> = emptyList(),
        snapToleranceSec: Double = 5.0,
        remainderMode: String = "keep",
    ): List<PlannedClip> {
        require(durationSec.isFinite() && durationSec > 0.0 && durationSec <= MAX_SOURCE_SECONDS) {
            "Source duration must be between zero and 3 hours."
        }
        val winEnd = toSec ?: durationSec
        require(
            fromSec.isFinite() && winEnd.isFinite() &&
                fromSec >= 0.0 && winEnd <= durationSec + 0.05 && winEnd > fromSec
        ) {
            "Selected timeframe (from / to) must be inside the video with end after start."
        }
        val clampedEnd = min(durationSec, winEnd)
        require(clipLengthSec.isFinite() && clipLengthSec in 15.0..900.0) {
            "Clip length must be between 15 seconds and 15 minutes (900 seconds)."
        }
        require(remainderMode in setOf("keep", "merge_prev", "drop")) {
            "Invalid remainder handling mode."
        }

        val tol = snapToleranceSec.coerceIn(0.0, 15.0)
        val sortedSnaps = snapPoints.filter { it.isFinite() && it > fromSec && it < clampedEnd }.sorted()

        val boundaries = mutableListOf(fromSec)
        var cursor = fromSec
        while (cursor + clipLengthSec < clampedEnd - 0.001) {
            var next = cursor + clipLengthSec
            if (sortedSnaps.isNotEmpty() && tol > 0.0) {
                var best: Double? = null
                var bestDist = Double.MAX_VALUE
                for (s in sortedSnaps) {
                    val dist = abs(s - next)
                    if (dist <= tol && s - cursor in 15.0..900.0 && clampedEnd - s >= 1.0 && dist < bestDist) {
                        best = s
                        bestDist = dist
                    }
                }
                if (best != null) next = best
            }
            if (next <= cursor) break
            boundaries.add(next)
            cursor = next
        }
        boundaries.add(clampedEnd)

        data class Seg(var start: Double, var end: Double)
        val segments = mutableListOf<Seg>()
        for (i in 0 until boundaries.size - 1) {
            val s = round3(boundaries[i])
            val e = round3(boundaries[i + 1])
            if (e - s > 0.05) segments.add(Seg(s, e))
        }

        if (segments.size > 1) {
            val last = segments.last()
            val prev = segments[segments.size - 2]
            if (last.end - last.start < 15.0) {
                when (remainderMode) {
                    "drop" -> segments.removeAt(segments.lastIndex)
                    "merge_prev" -> if (last.end - prev.start <= 900.0) {
                        prev.end = last.end
                        segments.removeAt(segments.lastIndex)
                    }
                }
            }
        }

        return segments.mapIndexed { i, seg ->
            PlannedClip(
                part = i + 1,
                startSec = seg.start,
                endSec = seg.end,
                durationSec = round3(seg.end - seg.start),
                headerLabel = "Part ${i + 1}",
            )
        }
    }

    fun computeHeaderLayout(
        srcWidth: Int,
        srcHeight: Int,
        outWidth: Int,
        outHeight: Int,
        fit: String,
    ): HeaderLayout {
        if (fit == "cover" || srcWidth <= 0 || srcHeight <= 0) {
            return HeaderLayout(
                videoTop = 0,
                videoBottom = outHeight,
                labelY = (outHeight * 0.095).roundToInt(),
                titleY = (outHeight * 0.145).roundToInt(),
                footerY = (outHeight * 0.84).roundToInt(),
                aboveFrame = false,
            )
        }
        val scale = min(outWidth.toDouble() / srcWidth, outHeight.toDouble() / srcHeight)
        val drawH = (srcHeight * scale).roundToInt()
        val videoTop = floor((outHeight - drawH) / 2.0).toInt()
        val videoBottom = videoTop + drawH
        val hasRoomAbove = videoTop >= (outHeight * 0.14).roundToInt()
        return HeaderLayout(
            videoTop = videoTop,
            videoBottom = videoBottom,
            labelY = if (hasRoomAbove) {
                max((outHeight * 0.09).roundToInt(), videoTop - min((videoTop * 0.34).roundToInt(), (outHeight * 0.11).roundToInt()))
            } else {
                (outHeight * 0.09).roundToInt()
            },
            titleY = if (hasRoomAbove) {
                max((outHeight * 0.14).roundToInt(), videoTop - min((videoTop * 0.16).roundToInt(), (outHeight * 0.05).roundToInt()))
            } else {
                (outHeight * 0.145).roundToInt()
            },
            footerY = if (videoBottom < outHeight - (outHeight * 0.12).roundToInt()) {
                min((outHeight * 0.84).roundToInt(), videoBottom + (outHeight * 0.06).roundToInt())
            } else {
                (outHeight * 0.84).roundToInt()
            },
            aboveFrame = hasRoomAbove,
        )
    }

    private fun round3(v: Double): Double = kotlin.math.round(v * 1000.0) / 1000.0
}

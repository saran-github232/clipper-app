package com.genzlabs.clipperstudio.domain.logic

import com.genzlabs.clipperstudio.domain.model.GateResult
import com.genzlabs.clipperstudio.domain.model.MediaMetadata
import com.genzlabs.clipperstudio.domain.model.QaReport
import com.genzlabs.clipperstudio.domain.model.ReelsSpecResult
import kotlin.math.abs

/**
 * Exact port of validateReelsSpec() and runQualityGates() (G0–G5).
 */
object QaGatekeeper {
    private const val MAX_REELS_BYTES = 300L * 1024L * 1024L

    fun validateReelsSpec(meta: MediaMetadata): ReelsSpecResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (meta.width <= 0 || meta.height <= 0) errors.add("Missing video dimensions.")
        if (!meta.durationSec.isFinite() || meta.durationSec < 3.0) errors.add("Reel must be at least 3 seconds long.")
        if (meta.durationSec > 900.5) errors.add("Reel exceeds the 15-minute Instagram Graph API duration limit.")
        if (meta.durationSec > 90.0 && meta.durationSec <= 900.5) {
            warnings.add("Longer than 90 seconds: accepted by API (up to 15 min), check Reels tab eligibility.")
        }
        if (meta.width > 1920) errors.add("Video width exceeds Instagram maximum of 1920 px.")
        if (meta.videoCodec != null && meta.videoCodec !in setOf("h264", "hevc", "video/avc", "video/hevc")) {
            errors.add("Unsupported video codec: ${meta.videoCodec} (use H.264 or HEVC).")
        }
        if (meta.pixelFormat != null && meta.pixelFormat != "yuv420p") {
            warnings.add("Pixel format ${meta.pixelFormat}; yuv420p is recommended.")
        }
        if (meta.hasAudio && meta.audioCodec != null && meta.audioCodec !in setOf("aac", "audio/mp4a-latm")) {
            errors.add("Unsupported audio codec: ${meta.audioCodec} (use AAC).")
        }
        if (meta.fps > 0 && (meta.fps < 22.9 || meta.fps > 60.1)) {
            errors.add("Frame rate %.1f fps is outside Instagram's 23–60 fps range.".format(meta.fps))
        }
        if (meta.sizeBytes > MAX_REELS_BYTES) {
            errors.add("File exceeds the 300 MB Instagram Reels upload limit.")
        }
        if (meta.width > 0 && meta.height > 0) {
            val ratio = meta.width.toDouble() / meta.height.toDouble()
            if (abs(ratio - 9.0 / 16.0) > 0.03) {
                warnings.add("Aspect ratio is ${meta.width}x${meta.height} (9:16 recommended for Reels).")
            }
        }
        return ReelsSpecResult(errors.isEmpty(), errors, warnings)
    }

    fun evaluate(
        meta: MediaMetadata?,
        expectedDurationSec: Double? = null,
        srt: String = "",
        aboveFrame: Boolean = false,
        target: String = "reels",
    ): QaReport {
        val gates = linkedMapOf<String, GateResult>()

        // G0 — Media Integrity
        if (meta != null) {
            val durOk = expectedDurationSec == null || abs(meta.durationSec - expectedDurationSec) <= 1.0
            gates["G0"] = GateResult(
                name = "Integrity",
                pass = meta.sizeBytes > 1024L && meta.width > 0 && meta.durationSec > 0.0 && durOk,
                detail = "%.2f MB · %.2fs".format(meta.sizeBytes / (1024.0 * 1024.0), meta.durationSec),
            )
        } else {
            gates["G0"] = GateResult("Integrity", false, "Missing media metadata.")
        }

        // G1 — Technical Spec
        if (meta != null) {
            val spec = validateReelsSpec(meta)
            val isPass = if (target == "reels") spec.ok else meta.width > 0 && meta.height > 0
            val detail = spec.errors.joinToString(" ").ifBlank {
                spec.warnings.firstOrNull() ?: "${meta.width}x${meta.height} ${meta.videoCodec ?: "h264"}/${meta.audioCodec ?: "none"}"
            }
            gates["G1"] = GateResult(if (target == "reels") "Reels Spec" else "Encoding Spec", isPass, detail)
        } else {
            gates["G1"] = GateResult("Spec", false, "Missing media metadata.")
        }

        // G2 — Audio Presence
        gates["G2"] = GateResult(
            name = "Audio",
            pass = meta?.hasAudio == true,
            detail = if (meta?.hasAudio == true) "${meta.audioCodec ?: "aac"} audio stream detected" else "No audio track detected",
        )

        // G3 — Safe Zone / Layout
        val safeOk = aboveFrame || (meta == null || meta.height >= meta.width)
        gates["G3"] = GateResult(
            name = "Safe Zone",
            pass = safeOk,
            detail = if (aboveFrame) "Header sits cleanly above video frame" else "Top safe-zone scrim overlay",
        )

        // G4 — Pacing / Short Clip Guard
        gates["G4"] = GateResult(
            name = "Pacing",
            pass = meta != null && meta.durationSec >= 3.0,
            detail = if (meta != null) "Duration %.1fs within target bounds".format(meta.durationSec) else "Unknown duration",
        )

        // G5 — Captions / SRT Integrity
        if (srt.isBlank()) {
            gates["G5"] = GateResult("Captions", true, "No SRT attached")
        } else {
            gates["G5"] = runCatching {
                val cues = SrtParser.parseSrt(srt)
                var overlaps = 0
                var truncated = 0
                for (i in cues.indices) {
                    if (i > 0 && cues[i].startSec < cues[i - 1].endSec - 0.05) overlaps++
                    if (meta != null && cues[i].endSec > meta.durationSec + 0.5) truncated++
                }
                GateResult("Captions", overlaps == 0 && truncated == 0, "${cues.size} cues · $overlaps overlap(s) · $truncated past-end")
            }.getOrElse { GateResult("Captions", false, it.message ?: "Invalid SRT") }
        }

        val passed = gates.values.count { it.pass }
        return QaReport(ok = passed == gates.size, score = "$passed/${gates.size}", gates = gates)
    }
}

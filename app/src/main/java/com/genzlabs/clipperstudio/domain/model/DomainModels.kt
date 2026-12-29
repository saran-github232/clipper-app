package com.genzlabs.clipperstudio.domain.model

data class ClipRange(
    val startSec: Double,
    val endSec: Double,
    val label: String = "",
)

data class PlannedClip(
    val part: Int,
    val startSec: Double,
    val endSec: Double,
    val durationSec: Double,
    val headerLabel: String = "Part $part",
)

data class SrtCue(
    val startSec: Double,
    val endSec: Double,
    val text: String,
)

data class MediaMetadata(
    val durationSec: Double,
    val width: Int,
    val height: Int,
    val fps: Double = 30.0,
    val hasAudio: Boolean = true,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val pixelFormat: String? = null,
    val colorTransfer: String? = null,
    val sizeBytes: Long = 0L,
) {
    val isHdr: Boolean
        get() = colorTransfer in setOf("smpte2084", "arib-std-b67", "ST2084", "HLG")
}

data class ReelsSpecResult(
    val ok: Boolean,
    val errors: List<String>,
    val warnings: List<String>,
)

data class GateResult(
    val name: String,
    val pass: Boolean,
    val detail: String,
)

data class QaReport(
    val ok: Boolean,
    val score: String,
    val gates: Map<String, GateResult>,
)

data class HookScoreResult(
    val score: Int,
    val label: String,
    val openingLine: String,
    val tips: List<String>,
)

data class TextOverlayLayer(
    val id: String,
    val text: String,
    val startSec: Double,
    val endSec: Double,
    val fontName: String = "Sans-Serif",
    val bold: Boolean = true,
    val italic: Boolean = false,
    val colorHex: String = "#FFFFFF",
    val showBox: Boolean = true,
    val xFraction: Float = 0.5f,
    val yFraction: Float = 0.8f,
    val sizeSp: Float = 24f,
)

data class StoryScene(
    val id: String,
    val order: Int,
    val title: String,
    val narration: String,
    val visualPrompt: String,
    val durationSec: Int,
    val cameraMotion: String,
    val templateId: String,
    val status: String = "pending",
    val imagePath: String? = null,
    val videoPath: String? = null,
    val error: String = "",
)

data class HeaderLayout(
    val videoTop: Int,
    val videoBottom: Int,
    val labelY: Int,
    val titleY: Int,
    val footerY: Int,
    val aboveFrame: Boolean,
)

package com.genzlabs.clipperstudio.domain.model

data class FramePreset(
    val id: String,
    val width: Int,
    val height: Int,
    val title: String,
    val description: String,
)

data class PlatformTarget(
    val key: String,
    val platform: String,
    val name: String,
    val frameId: String,
    val width: Int,
    val height: Int,
    val maxRecommendedSec: Int,
    val note: String,
)

data class VoicePreset(
    val id: String,
    val label: String,
    val description: String,
    val pitchRatio: Float,
    val eqNote: String,
    val bassGainDb: Float = 0f,
    val trebleGainDb: Float = 0f,
    val highpassHz: Int = 0,
    val lowpassHz: Int = 0,
    val echo: Boolean = false,
)

data class MotionTemplate(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val accentHex: String,
    val bgHex: String,
    val fgHex: String,
    val fontFamily: String,
    val easing: String,
    val source: String,
)

data class AgentDefinition(
    val id: String,
    val name: String,
    val role: String,
    val skillSources: List<String>,
    val summary: String,
)

object StudioCatalog {
    val FRAME_PRESETS: List<FramePreset> = listOf(
        FramePreset("16:9", 1920, 1080, "YouTube landscape", "Widescreen videos, tutorials and standard YouTube uploads."),
        FramePreset("9:16", 1080, 1920, "Reels, Shorts & Stories", "Full-height vertical video for Instagram Reels, YouTube Shorts and Stories."),
        FramePreset("1:1", 1080, 1080, "Square posts", "Square Instagram and Facebook feed layouts. 9:9 is the same shape as 1:1."),
        FramePreset("4:5", 1080, 1350, "Portrait feed posts", "A taller Instagram or Facebook feed layout. Choose 9:16 for full-screen Reels."),
        FramePreset("3:4", 1080, 1440, "Tall portrait", "Portrait compositions and photo-style layouts."),
        FramePreset("4:3", 1440, 1080, "Classic landscape", "Older footage, presentations and a traditional TV frame."),
        FramePreset("3:2", 1620, 1080, "Landscape photo layout", "Photo-based videos and moderately wide compositions."),
        FramePreset("2:3", 1080, 1620, "Portrait photo layout", "Tall photo-based videos and poster-style compositions."),
        FramePreset("21:9", 2520, 1080, "Ultrawide", "Cinematic compositions and ultrawide screens."),
        FramePreset("1.91:1", 1910, 1000, "Wide social layout", "Wide feed and link-style compositions."),
    )

    val PLATFORM_TARGETS: List<PlatformTarget> = listOf(
        PlatformTarget("original", "Original", "Keep source dimensions", "original", 0, 0, 10800, "No aspect-ratio change; uses source dimensions."),
        PlatformTarget("ig-reels", "Instagram", "Instagram Reels", "9:16", 1080, 1920, 90, "Vertical 9:16. Best for Reels tab (up to 90s recommended; API supports up to 15 min)."),
        PlatformTarget("ig-stories", "Instagram", "Instagram Stories", "9:16", 1080, 1920, 60, "Full-screen vertical 9:16 Story layout (60s per Story card)."),
        PlatformTarget("ig-portrait", "Instagram", "Instagram Portrait Feed", "4:5", 1080, 1350, 180, "Tall 4:5 feed post — maximizes screen space in the Instagram feed."),
        PlatformTarget("ig-square", "Instagram", "Instagram Square Post", "1:1", 1080, 1080, 180, "Classic 1:1 square feed post (same as 9:9)."),
        PlatformTarget("ig-landscape", "Instagram", "Instagram Landscape Feed", "1.91:1", 1910, 1000, 180, "Wide horizontal feed layout."),
        PlatformTarget("yt-video", "YouTube", "YouTube Landscape (1080p)", "16:9", 1920, 1080, 10800, "Standard 16:9 YouTube upload, tutorials & long-form videos."),
        PlatformTarget("yt-shorts", "YouTube", "YouTube Shorts", "9:16", 1080, 1920, 180, "Vertical 9:16 YouTube Shorts (up to 3 minutes)."),
        PlatformTarget("yt-cinema", "YouTube", "YouTube Ultrawide / Cinema", "21:9", 2520, 1080, 10800, "Cinematic 21:9 widescreen composition."),
        PlatformTarget("social-4-3", "Other", "Classic 4:3 Presentation", "4:3", 1440, 1080, 10800, "Traditional TV, lecture & presentation frame."),
        PlatformTarget("social-3-4", "Other", "Tall 3:4 Portrait", "3:4", 1080, 1440, 180, "Tall portrait photo-style composition."),
        PlatformTarget("social-3-2", "Other", "Photo Landscape (3:2)", "3:2", 1620, 1080, 10800, "DSLR photo-based landscape video."),
        PlatformTarget("social-2-3", "Other", "Photo Portrait (2:3)", "2:3", 1080, 1620, 180, "Poster-style tall portrait video."),
    )

    val VOICE_PRESETS: List<VoicePreset> = listOf(
        VoicePreset("deep-narrator", "Deep Narrator", "Warm, lower-register documentary tone.", 0.84f, "Bass +4 dB, Treble -1 dB", bassGainDb = 4f, trebleGainDb = -1f),
        VoicePreset("warm-radio", "Warm Radio Host", "Smooth broadcast fullness with crisp mids.", 0.92f, "Bass +3 dB, 2.2 kHz +2 dB", bassGainDb = 3f, trebleGainDb = 1.5f),
        VoicePreset("crisp-host", "Crisp Studio Host", "Balanced clarity for tutorials & explainers.", 1.00f, "Highpass 80 Hz, 3.2 kHz +3 dB", highpassHz = 80, trebleGainDb = 2f),
        VoicePreset("bright-creator", "Bright Creator", "Energetic, slightly higher-pitch short-form voice.", 1.14f, "Highpass 100 Hz, Treble +3 dB", highpassHz = 100, trebleGainDb = 3f),
        VoicePreset("soft-documentary", "Soft Documentary", "Gentle, intimate storytelling character.", 0.89f, "Lowpass 7.5 kHz, Bass +2 dB", lowpassHz = 7500, bassGainDb = 2f),
        VoicePreset("sci-fi-synth", "Sci-Fi Synthetic", "Subtle metallic modulated synthetic tone.", 0.96f, "Echo + Highpass 160 Hz", highpassHz = 160, echo = true),
    )

    val MOTION_TEMPLATES: List<MotionTemplate> = listOf(
        MotionTemplate("minimal-part-header", "Minimal Part Header", "PART N Badge", "Clean obsidian pill with crisp slide-in easing and series progress bar above the frame.", "#34D399", "#090B0F", "#F4F6F8", "Sans-Serif", "power3.out", "motionmaxxing"),
        MotionTemplate("editorial-vox", "Editorial Vox Explainer", "Explainer Card", "Warm archival paper grain feel, bold serif/sans headline sweep, yellow highlighter accent bar.", "#FACC15", "#141310", "#F7F4EC", "Serif", "power4.out", "vox-explainer-skill"),
        MotionTemplate("cinetic-dark", "Cinetic Dark Opener", "Title / Opener", "High-contrast launch-film aesthetic with tight tracking, amber pulse line, and beat-locked reveal.", "#F59E0B", "#06070A", "#FFFFFF", "Sans-Serif", "expo.out", "cinetic"),
        MotionTemplate("bang-kinetic", "Bang Kinetic Typography", "Kinetic Captions", "Punchy energetic word-by-word pop-ins with skewed highlight cards and continuous camera drift.", "#38BDF8", "#0B1020", "#F8FAFC", "Sans-Condensed", "back.out(1.6)", "bang-motion"),
        MotionTemplate("watercolor-brush", "Watercolor Brush Canvas", "Artistic Backdrop", "Organic hand-painted wash and subtle hatch accents inspired by p5.brush and huashu-art-motion.", "#FB7185", "#171216", "#FEF2F2", "Serif", "sine.inOut", "p5.brush + huashu-art-motion"),
        MotionTemplate("bauhaus-grid", "Bauhaus Geometric Grid", "Artistic Backdrop", "Bold architectural shapes, crisp primary accents, and asymmetric grid framing.", "#EF4444", "#0D0E12", "#F3F4F6", "Sans-Serif", "power2.out", "huashu-art-motion"),
        MotionTemplate("ink-wash", "Ink Wash Sketch", "Artistic Backdrop", "Subtle monochrome ink washes paired with delicate calligraphic divider lines.", "#D4D4D8", "#101012", "#FAFAFA", "Serif", "power2.inOut", "claude-drawing-skill"),
    )

    val AGENTS: List<AgentDefinition> = listOf(
        AgentDefinition(
            id = "video-analyst-hook",
            name = "Video Analyst & Hook Agent",
            role = "Long-form classification, hook scoring (0–100), chapters & EDLs",
            skillSources = listOf("youtube-agent-skill", "analyzer-skill", "librosa"),
            summary = "Samples bounded keyframes and transcript excerpts to classify video type, score the opening 3 seconds, and draft grounded sequential captions.",
        ),
        AgentDefinition(
            id = "motion-frame-director",
            name = "Motion & Frame Director Agent",
            role = "Motion templates, kinetic captions, PART N headers, procedural cards",
            skillSources = listOf("gsap-skills", "hyperframes", "bang-motion", "cinetic", "huashu-art-motion", "p5.brush"),
            summary = "Applies deterministic animation curves and clean safe-zone PART N header geometry above the video frame.",
        ),
        AgentDefinition(
            id = "script-to-video-producer",
            name = "Script-to-Video Producer Agent",
            role = "Storyboard breakdown, AI/procedural scene generation & assembly",
            skillSources = listOf("OpenMontage", "vox-explainer-skill", "ACE-Music-V1-Flash"),
            summary = "Converts scripts into 3–16 timed visual scenes with Ken Burns motion, offline motion-card fallbacks, and SRT assembly.",
        ),
        AgentDefinition(
            id = "batch-voice-engineer",
            name = "Batch Voice Engineer Agent",
            role = "1–50 video voice replacement, pitch preservation & ZIP export",
            skillSources = listOf("VoiceStudio", "whisperX", "OpenWhisper", "openai/whisper"),
            summary = "Processes 1–50 videos sequentially with consent verification, ai_voice_replaced:true metadata, and stream-preserving muxing.",
        ),
        AgentDefinition(
            id = "qa-gatekeeper",
            name = "QA Gatekeeper Agent (G0–G5)",
            role = "Automated integrity, spec, audio, safe-zone, pacing & caption audits",
            skillSources = listOf("motionmaxxing"),
            summary = "Runs G0–G5 automated pass/fail checks on every rendered video before review and manual download.",
        ),
    )

    val TEXT_FONTS: List<String> = listOf(
        "Sans-Serif", "Arial", "Verdana", "Georgia", "Times New Roman", "Courier New", "Trebuchet MS", "Impact"
    )

    val COLOR_SWATCHES: List<Pair<String, String>> = listOf(
        "White" to "#FFFFFF",
        "Black" to "#000000",
        "Yellow" to "#FFFF00",
        "Red" to "#FF3333",
        "Pink" to "#FF66CC",
        "Purple" to "#AA66FF",
        "Blue" to "#3399FF",
        "Cyan" to "#00FFFF",
        "Green" to "#33FF66",
        "Orange" to "#FF9900",
    )

    val VIDEO_TYPES: List<String> = listOf(
        "movie", "podcast", "broadcast", "tutorial", "interview",
        "vlog", "sports", "gaming", "documentary", "event", "other",
    )

    fun frameById(id: String?): FramePreset? = FRAME_PRESETS.firstOrNull { it.id == id }
    fun platformByKey(key: String?): PlatformTarget = PLATFORM_TARGETS.firstOrNull { it.key == key } ?: PLATFORM_TARGETS.first()
    fun voiceById(id: String?): VoicePreset = VOICE_PRESETS.firstOrNull { it.id == id } ?: VOICE_PRESETS.first()
    fun templateById(id: String?): MotionTemplate = MOTION_TEMPLATES.firstOrNull { it.id == id } ?: MOTION_TEMPLATES.first()
}

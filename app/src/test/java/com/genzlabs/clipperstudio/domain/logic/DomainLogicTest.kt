package com.genzlabs.clipperstudio.domain.logic

import com.genzlabs.clipperstudio.domain.model.ClipRange
import com.genzlabs.clipperstudio.domain.model.MediaMetadata
import com.genzlabs.clipperstudio.security.SecretRedactor
import com.genzlabs.clipperstudio.security.UrlGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainLogicTest {

    @Test
    fun windowedAutoSplit_respectsExactFromAndTo() {
        val clips = ClipPlanner.planWindowedClips(
            durationSec = 180.0,
            fromSec = 20.0,
            toSec = 160.0,
            clipLengthSec = 90.0,
        )
        assertEquals(2, clips.size)
        assertEquals(20.0, clips[0].startSec, 0.01)
        assertEquals(90.0, clips[0].durationSec, 0.01)
        assertEquals(110.0, clips[1].startSec, 0.01)
        assertEquals(50.0, clips[1].durationSec, 0.01)
        assertEquals("Part 1", clips[0].headerLabel)
        assertEquals("Part 2", clips[1].headerLabel)
    }

    @Test
    fun windowedAutoSplit_handlesDropAndMergePrev() {
        val kept = ClipPlanner.planWindowedClips(130.0, 0.0, 130.0, 120.0, remainderMode = "keep")
        assertEquals(2, kept.size)

        val dropped = ClipPlanner.planWindowedClips(130.0, 0.0, 130.0, 120.0, remainderMode = "drop")
        assertEquals(1, dropped.size)

        val merged = ClipPlanner.planWindowedClips(130.0, 0.0, 130.0, 120.0, remainderMode = "merge_prev")
        assertEquals(1, merged.size)
        assertEquals(130.0, merged[0].durationSec, 0.01)
    }

    @Test(expected = IllegalArgumentException::class)
    fun mergeRanges_rejectsClipOverThreeMinutes() {
        ClipPlanner.planRanges(
            durationSec = 600.0,
            ranges = listOf(ClipRange(0.0, 190.0), ClipRange(200.0, 260.0)),
            merge = true,
        )
    }

    @Test
    fun labelSeries_incrementsAndZeroPads() {
        assertEquals(listOf("Part 1", "Part 2", "Part 3"), LabelSeries.buildPreview("Part 1", "series", 3))
        assertEquals(listOf("Part 05", "Part 06", "Part 07"), LabelSeries.buildPreview("Part 05", "series", 3))
        assertEquals(listOf("Episode 1", "Episode 2"), LabelSeries.buildPreview("Episode", "series", 2))
        assertEquals(listOf("Ep 4", "Ep 5"), LabelSeries.buildPreview("Ep {n}", "series", 2, startNumber = 4))
        assertEquals(listOf("Highlights", "Highlights"), LabelSeries.buildPreview("Highlights", "fixed", 2))
        assertEquals("Custom B", LabelSeries.resolveClipLabel("Part 1", "custom", 1, customLabel = "Custom B"))
    }

    @Test
    fun srtParser_rebasesAndSanitizesCaption() {
        val srt = """
            1
            00:00:10,000 --> 00:00:14,000
            Hello <b>world</b>

            2
            00:01:05,000 --> 00:01:08,500
            Next scene!
        """.trimIndent()
        val cues = SrtParser.parseSrt(srt)
        assertEquals(2, cues.size)
        assertEquals("Hello world", cues[0].text)

        val rebased = SrtParser.clipSrt(cues, 8.0, 10.0)
        assertTrue(rebased.contains("00:00:02,000 --> 00:00:06,000"))
        assertFalse(rebased.contains("Next scene"))

        val tags = (1..35).joinToString(" ") { "#tag$it" }
        val sanitized = SrtParser.sanitizeCaption("Line $tags")
        assertTrue(sanitized.contains("#tag30"))
        assertFalse(sanitized.contains("#tag31"))
    }

    @Test
    fun hookScorer_rewardsCuriosityAndPenalizesGenericIntro() {
        val strong = HookScorer.score("Why 90% of creators make this 1 editing mistake?")
        assertTrue(strong.score >= 80)
        assertEquals("Strong", strong.label)

        val weak = HookScorer.score("Hey guys welcome back to my channel today")
        assertTrue(weak.score < strong.score)
        assertTrue(weak.tips.isNotEmpty())
    }

    @Test
    fun qaGatekeeper_evaluatesAllSixGates() {
        val goodMeta = MediaMetadata(
            durationSec = 45.0,
            width = 1080,
            height = 1920,
            fps = 30.0,
            hasAudio = true,
            videoCodec = "h264",
            audioCodec = "aac",
            pixelFormat = "yuv420p",
            sizeBytes = 12_000_000L,
        )
        val report = QaGatekeeper.evaluate(
            meta = goodMeta,
            expectedDurationSec = 45.0,
            srt = "1\n00:00:01,000 --> 00:00:04,000\nHook line\n",
            aboveFrame = true,
            target = "reels",
        )
        assertTrue(report.ok)
        assertEquals("6/6", report.score)
    }

    @Test
    fun securityGuards_redactSecretsAndBlockPrivateHosts() {
        val dirty = "Header Bearer secretToken12345 key=AIzaSyABCDEFGHIJKLMNOPQRSTUVWX"
        val clean = SecretRedactor.redact(dirty)
        assertFalse(clean.contains("secretToken12345"))
        assertFalse(clean.contains("AIzaSy"))
        assertTrue(clean.contains("[REDACTED]"))

        UrlGuard.assertAllowedMetaUrl("https://graph.facebook.com/v21.0/me")
        UrlGuard.validatePublicHttpsUrl("https://example.com/video.mp4")

        val blocked = runCatching { UrlGuard.validatePublicHttpsUrl("http://127.0.0.1/admin") }
        assertTrue(blocked.isFailure)

        val metaBlocked = runCatching { UrlGuard.assertAllowedMetaUrl("https://evil.example/steal") }
        assertTrue(metaBlocked.isFailure)
    }

    @Test
    fun catalogParity_matchesWebV2Counts() {
        assertEquals(10, com.genzlabs.clipperstudio.domain.model.StudioCatalog.FRAME_PRESETS.size)
        assertEquals(13, com.genzlabs.clipperstudio.domain.model.StudioCatalog.PLATFORM_TARGETS.size)
        assertEquals(6, com.genzlabs.clipperstudio.domain.model.StudioCatalog.VOICE_PRESETS.size)
        assertEquals(7, com.genzlabs.clipperstudio.domain.model.StudioCatalog.MOTION_TEMPLATES.size)
        assertEquals(5, com.genzlabs.clipperstudio.domain.model.StudioCatalog.AGENTS.size)
        assertEquals(8, com.genzlabs.clipperstudio.domain.model.StudioCatalog.TEXT_FONTS.size)
        assertEquals(10, com.genzlabs.clipperstudio.domain.model.StudioCatalog.COLOR_SWATCHES.size)
    }

    @Test
    fun computeHeaderLayout_placesPartLabelAboveFrameInContainMode() {
        val fit = ClipPlanner.computeHeaderLayout(srcWidth = 1920, srcHeight = 1080, outWidth = 1080, outHeight = 1920, fit = "contain")
        assertTrue(fit.aboveFrame)
        assertTrue(fit.labelY < fit.videoTop)

        val fill = ClipPlanner.computeHeaderLayout(srcWidth = 1920, srcHeight = 1080, outWidth = 1080, outHeight = 1920, fit = "cover")
        assertFalse(fill.aboveFrame)
    }
}

package com.genzlabs.clipperstudio.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import com.google.common.collect.ImmutableList
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.genzlabs.clipperstudio.domain.model.PlannedClip
import com.genzlabs.clipperstudio.domain.model.StoryScene
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.domain.model.TextOverlayLayer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Hardware-accelerated AndroidX Media3 engine (replaces retired ffmpeg-kit artifacts).
 * Supports keyframe copy trimming (preserving rotation), exact cuts, Fit/Fill framing,
 * resolution scaling, PART N labels, multi-layer text overlays, merging, storyboard assembly,
 * and Sonic pitch shifting.
 */
@OptIn(UnstableApi::class)
@Singleton
class Media3Engine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val overlayRenderer: OverlayRenderer,
) {
    /**
     * Ultra-fast lossless packet copy (equivalent to FFmpeg `-c copy` keyframe cut).
     * Preserves source orientation metadata for portrait phone videos.
     */
    suspend fun copySegment(
        sourceUri: Uri,
        outputFile: File,
        startMs: Long,
        endMs: Long,
    ): File = withContext(Dispatchers.IO) {
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()
        val extractor = MediaExtractor()
        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            // Preserve phone rotation hint so vertical clips stay vertical.
            val retriever = MediaMetadataRetriever()
            runCatching {
                retriever.setDataSource(context, sourceUri)
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rotation in setOf(90, 180, 270)) muxer.setOrientationHint(rotation)
            }
            runCatching { retriever.release() }

            extractor.setDataSource(context, sourceUri, null)
            val trackMap = mutableMapOf<Int, Int>()
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    trackMap[i] = muxer.addTrack(fmt)
                }
            }
            muxer.start()
            val startUs = startMs * 1000L
            val endUs = endMs * 1000L
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var basePts = -1L
            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val pts = extractor.sampleTime
                if (pts > endUs) break
                if (pts >= startUs) {
                    if (basePts < 0L) basePts = pts
                    val dstTrack = trackMap[extractor.sampleTrackIndex]
                    if (dstTrack != null) {
                        info.offset = 0
                        info.size = sampleSize
                        info.presentationTimeUs = (pts - basePts).coerceAtLeast(0L)
                        info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else 0
                        muxer.writeSampleData(dstTrack, buffer, info)
                    }
                }
                extractor.advance()
            }
            outputFile
        } finally {
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Exact Media3 Transformer export with source-aware dimensions, Fit/Fill framing,
     * optional resolution cap, PART N badge overlay, timed/multi-layer text overlays, and Sonic pitch shift.
     */
    suspend fun exportClip(
        sourceUri: Uri,
        outputFile: File,
        startMs: Long,
        endMs: Long,
        srcWidth: Int = 1080,
        srcHeight: Int = 1920,
        resolution: String = "original",
        frameId: String = "original",
        frameFit: String = "contain",
        labelText: String = "",
        labelPosition: String = "above",
        layers: List<TextOverlayLayer> = emptyList(),
        pitchRatio: Float = 1.0f,
        onProgress: ((Float) -> Unit)? = null,
    ): File = withContext(Dispatchers.Main) {
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val mediaItem = MediaItem.Builder()
            .setUri(sourceUri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs.coerceAtLeast(0L))
                    .setEndPositionMs(endMs.coerceAtLeast(startMs + 100L))
                    .build(),
            )
            .build()

        val videoEffects = mutableListOf<Effect>()
        val preset = StudioCatalog.frameById(frameId)
        val safeSrcW = if (srcWidth > 0) srcWidth else 1080
        val safeSrcH = if (srcHeight > 0) srcHeight else 1920

        val (outW, outH) = when {
            preset != null -> preset.width to preset.height
            resolution != "original" -> {
                val targetMin = resolution.toIntOrNull() ?: minOf(safeSrcW, safeSrcH)
                val ratio = minOf(1.0, targetMin.toDouble() / minOf(safeSrcW, safeSrcH).toDouble())
                val w = maxOf(2, ((safeSrcW * ratio).toInt() / 2) * 2)
                val h = maxOf(2, ((safeSrcH * ratio).toInt() / 2) * 2)
                w to h
            }
            else -> safeSrcW to safeSrcH
        }

        if (preset != null || resolution != "original") {
            val layout = if (frameFit == "cover") {
                Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            } else {
                Presentation.LAYOUT_SCALE_TO_FIT
            }
            videoEffects.add(Presentation.createForWidthAndHeight(outW, outH, layout))
        }

        val overlays = mutableListOf<androidx.media3.effect.TextureOverlay>()
        if (labelText.isNotBlank()) {
            val bmp = overlayRenderer.renderLabelBadgeBitmap(outW, outH, labelText, labelPosition)
            overlays.add(BitmapOverlay.createStaticBitmapOverlay(bmp))
        }
        layers.take(20).forEach { layer ->
            val bmp = overlayRenderer.renderTextLayerBitmap(outW, outH, layer)
            overlays.add(BitmapOverlay.createStaticBitmapOverlay(bmp))
        }
        if (overlays.isNotEmpty()) {
            videoEffects.add(OverlayEffect(ImmutableList.copyOf(overlays)))
        }

        val audioProcessors = mutableListOf<AudioProcessor>()
        if (kotlin.math.abs(pitchRatio - 1.0f) > 0.01f) {
            audioProcessors.add(SonicAudioProcessor().apply {
                setPitch(pitchRatio.coerceIn(0.65f, 1.50f))
            })
        }

        val editedItem = EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(audioProcessors, videoEffects))
            .build()

        runTransformer(Composition.Builder(EditedMediaItemSequence(editedItem)).build(), outputFile, onProgress)
    }

    suspend fun mergeClips(
        sourceUri: Uri,
        clips: List<PlannedClip>,
        outputFile: File,
        frameId: String = "original",
        frameFit: String = "contain",
        onProgress: ((Float) -> Unit)? = null,
    ): File = withContext(Dispatchers.Main) {
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val preset = StudioCatalog.frameById(frameId)
        val videoEffects = mutableListOf<Effect>()
        if (preset != null) {
            val layout = if (frameFit == "cover") Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
            videoEffects.add(Presentation.createForWidthAndHeight(preset.width, preset.height, layout))
        }
        val items = clips.map { c ->
            val mi = MediaItem.Builder()
                .setUri(sourceUri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs((c.startSec * 1000).toLong())
                        .setEndPositionMs((c.endSec * 1000).toLong())
                        .build(),
                )
                .build()
            EditedMediaItem.Builder(mi).setEffects(Effects(emptyList(), videoEffects)).build()
        }
        runTransformer(Composition.Builder(EditedMediaItemSequence(items)).build(), outputFile, onProgress)
    }

    /**
     * Assembles a real playable MP4 storyboard video directly from Script-to-Video scenes
     * using offline motion cards (no cloud GPU required).
     */
    suspend fun assembleStoryboardVideo(
        scenes: List<StoryScene>,
        outputFile: File,
        width: Int = 1080,
        height: Int = 1920,
        onProgress: ((Float) -> Unit)? = null,
    ): File = withContext(Dispatchers.Main) {
        require(scenes.isNotEmpty()) { "Plan at least 1 scene first." }
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val cardDir = File(context.cacheDir, "clipper-previews/s2v-cards").apply { mkdirs() }
        val items = withContext(Dispatchers.IO) {
            scenes.mapIndexed { idx, scene ->
                val tpl = StudioCatalog.templateById(scene.templateId)
                val bmp = overlayRenderer.renderMotionCardBitmap(width, height, tpl, scene.title, scene.narration)
                val imgFile = File(cardDir, "scene-${idx + 1}.png")
                FileOutputStream(imgFile).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 95, it) }
                val mi = MediaItem.Builder()
                    .setUri(Uri.fromFile(imgFile))
                    .setImageDurationMs(scene.durationSec.coerceIn(3, 12) * 1000L)
                    .build()
                EditedMediaItem.Builder(mi)
                    .setFrameRate(30)
                    .build()
            }
        }
        runTransformer(Composition.Builder(EditedMediaItemSequence(items)).build(), outputFile, onProgress)
    }

    private suspend fun runTransformer(
        composition: Composition,
        outputFile: File,
        onProgress: ((Float) -> Unit)?,
    ): File = suspendCancellableCoroutine { cont ->
        val handler = Handler(Looper.getMainLooper())
        val progressHolder = ProgressHolder()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    handler.removeCallbacksAndMessages(null)
                    onProgress?.invoke(1f)
                    if (cont.isActive) cont.resume(outputFile)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    handler.removeCallbacksAndMessages(null)
                    if (cont.isActive) cont.resumeWithException(exportException)
                }
            })
            .build()

        transformer.start(composition, outputFile.absolutePath)

        val poll = object : Runnable {
            override fun run() {
                if (!cont.isActive) return
                val state = transformer.getProgress(progressHolder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress?.invoke((progressHolder.progress / 100f).coerceIn(0f, 1f))
                }
                handler.postDelayed(this, 250L)
            }
        }
        handler.postDelayed(poll, 250L)

        cont.invokeOnCancellation {
            handler.removeCallbacksAndMessages(null)
            handler.post { transformer.cancel() }
        }
    }
}

package com.genzlabs.clipperstudio.media

import android.content.Context
import android.graphics.Bitmap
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
import com.google.common.collect.ImmutableList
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
 * Renders overlay bitmaps off the Main thread (capped to prevent OOM on mid-range devices),
 * uses FD-first MediaExtractor copy trimming, and guards Transformer start/cancel cleanly.
 */
@OptIn(UnstableApi::class)
@Singleton
class Media3Engine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val overlayRenderer: OverlayRenderer,
) {
    /**
     * Ultra-fast lossless packet copy (equivalent to FFmpeg `-c copy` keyframe cut).
     * Uses FD-first access for Android 14/15 content URIs and preserves source orientation metadata.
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
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var samplesWritten = 0
        try {
            val retriever = MediaMetadataRetriever()
            var orientation = 0
            runCatching {
                if (sourceUri.scheme == "file") {
                    retriever.setDataSource(sourceUri.path)
                } else {
                    context.contentResolver.openFileDescriptor(sourceUri, "r")?.use {
                        retriever.setDataSource(it.fileDescriptor)
                    } ?: retriever.setDataSource(context, sourceUri)
                }
                orientation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            }
            runCatching { retriever.release() }

            if (sourceUri.scheme == "file") {
                extractor.setDataSource(sourceUri.path.orEmpty())
            } else {
                val pfdOk = runCatching {
                    val pfd = context.contentResolver.openFileDescriptor(sourceUri, "r") ?: error("no fd")
                    pfd.use { extractor.setDataSource(it.fileDescriptor) }
                }.isSuccess
                if (!pfdOk) extractor.setDataSource(context, sourceUri, null)
            }

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (orientation in setOf(90, 180, 270)) muxer.setOrientationHint(orientation)

            val trackMap = mutableMapOf<Int, Int>()
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    runCatching {
                        val dst = muxer.addTrack(fmt)
                        extractor.selectTrack(i)
                        trackMap[i] = dst
                    }
                }
            }
            require(trackMap.isNotEmpty()) { "No MP4-compatible video or audio tracks found for fast copy. Use Precise cuts instead." }
            muxer.start()
            muxerStarted = true

            val startUs = startMs.coerceAtLeast(0L) * 1000L
            val endUs = endMs.coerceAtLeast(startMs + 100L) * 1000L
            val stopUs = endUs + 500_000L
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = ByteBuffer.allocate(2 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var basePts = -1L

            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val pts = extractor.sampleTime
                if (pts > stopUs) break
                if (pts in startUs..endUs) {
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
                        samplesWritten += 1
                    }
                }
                extractor.advance()
            }
            if (samplesWritten == 0) {
                throw IllegalStateException("No frames were found in this range. Try Precise cuts mode.")
            }
            outputFile
        } catch (t: Throwable) {
            runCatching { outputFile.delete() }
            throw t
        } finally {
            if (muxerStarted && samplesWritten > 0) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Exact Media3 Transformer export with off-main-thread bitmap overlay generation,
     * source-aware dimensions, Fit/Fill framing, resolution cap, PART N badges,
     * multi-layer text overlays, and Sonic pitch shift.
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
    ): File {
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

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

        // Render overlays on a worker thread and cap bitmap size to avoid ANRs/OOM on 4K sources.
        val overlayBitmaps = withContext(Dispatchers.Default) {
            val maxSide = maxOf(outW, outH)
            val scale = if (maxSide > 1440) 1440.0 / maxSide else 1.0
            val ovW = maxOf(2, ((outW * scale).toInt() / 2) * 2)
            val ovH = maxOf(2, ((outH * scale).toInt() / 2) * 2)
            val list = mutableListOf<Bitmap>()
            if (labelText.isNotBlank()) {
                list.add(overlayRenderer.renderLabelBadgeBitmap(ovW, ovH, labelText, labelPosition))
            }
            layers.take(20).forEach { layer ->
                list.add(overlayRenderer.renderTextLayerBitmap(ovW, ovH, layer))
            }
            list
        }

        var transformerFinished = false
        return try {
            withContext(Dispatchers.Main) {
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
                if (preset != null || resolution != "original") {
                    val layout = if (frameFit == "cover") {
                        Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                    } else {
                        Presentation.LAYOUT_SCALE_TO_FIT
                    }
                    videoEffects.add(Presentation.createForWidthAndHeight(outW, outH, layout))
                }

                if (overlayBitmaps.isNotEmpty()) {
                    val overlays = overlayBitmaps.map { BitmapOverlay.createStaticBitmapOverlay(it) }
                    videoEffects.add(OverlayEffect(ImmutableList.copyOf(overlays)))
                }

                val audioProcessors = mutableListOf<AudioProcessor>()
                if (kotlin.math.abs(pitchRatio - 1.0f) > 0.01f) {
                    audioProcessors.add(
                        SonicAudioProcessor().apply {
                            setPitch(pitchRatio.coerceIn(0.65f, 1.50f))
                        },
                    )
                }

                val editedItem = EditedMediaItem.Builder(mediaItem)
                    .setEffects(Effects(audioProcessors, videoEffects))
                    .build()

                val res = runTransformer(Composition.Builder(EditedMediaItemSequence(editedItem)).build(), outputFile, onProgress)
                transformerFinished = true
                res
            }
        } finally {
            if (transformerFinished) {
                overlayBitmaps.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
            }
        }
    }

    suspend fun mergeClips(
        sourceUri: Uri,
        clips: List<PlannedClip>,
        outputFile: File,
        frameId: String = "original",
        frameFit: String = "contain",
        onProgress: ((Float) -> Unit)? = null,
    ): File = withContext(Dispatchers.Main) {
        require(clips.isNotEmpty()) { "Add at least one clip range to merge." }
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
                        .setStartPositionMs((c.startSec * 1000).toLong().coerceAtLeast(0L))
                        .setEndPositionMs((c.endSec * 1000).toLong().coerceAtLeast((c.startSec * 1000).toLong() + 100L))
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
    ): File {
        require(scenes.isNotEmpty()) { "Plan at least 1 scene first." }
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val cardDir = File(context.cacheDir, "clipper-previews/s2v-cards").apply { mkdirs() }
        val items = withContext(Dispatchers.IO) {
            scenes.mapIndexed { idx, scene ->
                val tpl = StudioCatalog.templateById(scene.templateId)
                val bmp = overlayRenderer.renderMotionCardBitmap(width, height, tpl, scene.title, scene.narration)
                val imgFile = File(cardDir, "scene-${idx + 1}.png")
                try {
                    FileOutputStream(imgFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 92, it) }
                } finally {
                    runCatching { if (!bmp.isRecycled) bmp.recycle() }
                }
                val mi = MediaItem.Builder()
                    .setUri(Uri.fromFile(imgFile))
                    .setImageDurationMs(scene.durationSec.coerceIn(3, 12) * 1000L)
                    .build()
                EditedMediaItem.Builder(mi)
                    .setFrameRate(30)
                    .build()
            }
        }
        return withContext(Dispatchers.Main) {
            runTransformer(Composition.Builder(EditedMediaItemSequence(items)).build(), outputFile, onProgress)
        }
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
                    runCatching { outputFile.delete() }
                    if (cont.isActive) cont.resumeWithException(exportException)
                }
            })
            .build()

        try {
            transformer.start(composition, outputFile.absolutePath)
        } catch (t: Throwable) {
            handler.removeCallbacksAndMessages(null)
            runCatching { outputFile.delete() }
            if (cont.isActive) cont.resumeWithException(t)
            return@suspendCancellableCoroutine
        }

        val poll = object : Runnable {
            override fun run() {
                if (!cont.isActive) return
                val state = runCatching { transformer.getProgress(progressHolder) }.getOrDefault(Transformer.PROGRESS_STATE_UNAVAILABLE)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress?.invoke((progressHolder.progress / 100f).coerceIn(0f, 1f))
                }
                handler.postDelayed(this, 350L)
            }
        }
        handler.postDelayed(poll, 350L)

        cont.invokeOnCancellation {
            handler.removeCallbacksAndMessages(null)
            handler.post { runCatching { transformer.cancel() } }
        }
    }
}

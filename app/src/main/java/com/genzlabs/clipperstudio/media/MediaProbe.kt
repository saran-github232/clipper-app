package com.genzlabs.clipperstudio.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.genzlabs.clipperstudio.domain.model.MediaMetadata
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class DisplayInfo(
    val displayName: String,
    val sizeBytes: Long,
)

@Singleton
class MediaProbe @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun resolveDisplayInfo(uri: Uri): DisplayInfo = withContext(Dispatchers.IO) {
        var name: String? = null
        var size = 0L
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                    }
                }
            }
        } else if (uri.scheme == "file") {
            val f = File(uri.path.orEmpty())
            name = f.name
            size = f.length()
        }
        if (size <= 0L) {
            size = runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize.coerceAtLeast(0L) } ?: 0L
            }.getOrDefault(0L)
        }
        val fallbackName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "clipper-video.mp4"
        DisplayInfo(
            displayName = name?.takeIf { it.isNotBlank() } ?: fallbackName,
            sizeBytes = size.coerceAtLeast(0L),
        )
    }

    suspend fun probe(uri: Uri, sizeBytes: Long = 0L): MediaMetadata = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        var videoCodec: String? = null
        var audioCodec: String? = null
        var hasAudio = false
        var colorTransfer: String? = null
        var fps = 30.0
        var lastError: Throwable? = null
        try {
            // FD-first probing is significantly more reliable for content:// URIs on Android 14/15 OEM ROMs (incl. Vivo Funtouch OS).
            val retrieverReady = setRetrieverSource(retriever, uri) { lastError = it }
            if (!retrieverReady) {
                throw IllegalArgumentException(
                    "Unable to open this video (${lastError?.message ?: "permission or unsupported container"}).",
                )
            }

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val swapped = rot == 90 || rot == 270
            var w = if (swapped) rawH else rawW
            var h = if (swapped) rawW else rawH

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val transfer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()
                colorTransfer = when (transfer) {
                    MediaFormat.COLOR_TRANSFER_ST2084 -> "smpte2084"
                    MediaFormat.COLOR_TRANSFER_HLG -> "arib-std-b67"
                    else -> null
                }
            }

            var extractorDurationMs = 0L
            runCatching {
                val extractorReady = setExtractorSource(extractor, uri)
                if (extractorReady) {
                    for (i in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(i)
                        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        if (mime.startsWith("video/") && videoCodec == null) {
                            videoCodec = when {
                                mime.contains("avc") -> "h264"
                                mime.contains("hevc") -> "hevc"
                                mime.contains("av01") -> "av1"
                                else -> mime
                            }
                            fps = readFrameRate(fmt)
                            if (w <= 0 && fmt.containsKey(MediaFormat.KEY_WIDTH)) {
                                val fw = fmt.getInteger(MediaFormat.KEY_WIDTH)
                                val fh = if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) fmt.getInteger(MediaFormat.KEY_HEIGHT) else 0
                                w = if (swapped) fh else fw
                                h = if (swapped) fw else fh
                            }
                            if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                                extractorDurationMs = maxOf(extractorDurationMs, fmt.getLong(MediaFormat.KEY_DURATION) / 1000L)
                            }
                        } else if (mime.startsWith("audio/") && audioCodec == null) {
                            hasAudio = true
                            audioCodec = if (mime.contains("mp4a")) "aac" else mime
                        }
                    }
                }
            }

            val finalDurationMs = if (durationMs > 0L) durationMs else extractorDurationMs
            val actualSize = if (sizeBytes > 0L) sizeBytes else runCatching {
                if (uri.scheme == "file") File(uri.path.orEmpty()).length() else 0L
            }.getOrDefault(0L)

            MediaMetadata(
                durationSec = finalDurationMs / 1000.0,
                width = w,
                height = h,
                fps = if (fps.isFinite() && fps > 0.0) fps else 30.0,
                hasAudio = hasAudio,
                videoCodec = videoCodec,
                audioCodec = audioCodec,
                pixelFormat = "yuv420p",
                colorTransfer = colorTransfer,
                sizeBytes = actualSize,
            )
        } finally {
            runCatching { extractor.release() }
            runCatching { retriever.release() }
        }
    }

    /**
     * Copies a video URI into app cache (used only as a fallback when direct FD/URI probing fails
     * or when the picker returns a short-lived cloud/virtual URI).
     */
    suspend fun copyToCache(
        uri: Uri,
        displayName: String,
        expectedSize: Long = -1L,
        maxBytes: Long = MAX_FALLBACK_COPY_BYTES,
        onProgress: ((copied: Long, total: Long, speedBps: Long) -> Unit)? = null,
    ): File = withContext(Dispatchers.IO) {
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]+"), "_").take(64).ifBlank { "imported.mp4" }
        val ext = if (safeName.contains('.')) "" else ".mp4"
        val dir = File(context.cacheDir, "clipper-imports").apply { mkdirs() }
        val target = File(dir, "${System.currentTimeMillis()}-$safeName$ext")
        val free = dir.usableSpace
        if (expectedSize > 0L && expectedSize > maxBytes) {
            throw IllegalArgumentException("Video is too large for fallback copy (${expectedSize / (1024 * 1024)} MB). Choose a local MP4 file.")
        }
        if (expectedSize > 0L && free > 0L && free < expectedSize + 128L * 1024L * 1024L) {
            throw IllegalArgumentException("Not enough free storage to cache this video locally.")
        }
        val startNs = System.nanoTime()
        var lastEmitMs = 0L
        var copied = 0L
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Storage provider returned an empty stream for this file.")
            input.use { ins ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val read = ins.read(buf)
                        if (read <= 0) break
                        copied += read
                        if (copied > maxBytes) {
                            error("Video exceeds the 750 MB fallback copy limit. Select a local device MP4.")
                        }
                        out.write(buf, 0, read)
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastEmitMs >= 150L) {
                            lastEmitMs = nowMs
                            val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                            onProgress?.invoke(copied, expectedSize, (copied / elapsedSec).toLong())
                        }
                    }
                }
            }
            if (copied == 0L) error("Selected video file is empty (0 bytes).")
            val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
            onProgress?.invoke(copied, copied, (copied / elapsedSec).toLong())
            target
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
    }

    private fun setRetrieverSource(retriever: MediaMetadataRetriever, uri: Uri, onError: (Throwable) -> Unit): Boolean {
        if (uri.scheme == "file") {
            return runCatching { retriever.setDataSource(uri.path) }.onFailure(onError).isSuccess
        }
        val fdOk = runCatching {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("File descriptor unavailable")
            pfd.use { retriever.setDataSource(it.fileDescriptor) }
        }.onFailure(onError).isSuccess
        if (fdOk) return true
        return runCatching { retriever.setDataSource(context, uri) }.onFailure(onError).isSuccess
    }

    private fun setExtractorSource(extractor: MediaExtractor, uri: Uri): Boolean {
        if (uri.scheme == "file") {
            return runCatching { extractor.setDataSource(uri.path.orEmpty()) }.isSuccess
        }
        val fdOk = runCatching {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("File descriptor unavailable")
            pfd.use { extractor.setDataSource(it.fileDescriptor) }
        }.isSuccess
        if (fdOk) return true
        return runCatching { extractor.setDataSource(context, uri, null) }.isSuccess
    }

    private fun readFrameRate(fmt: MediaFormat): Double {
        if (!fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) return 30.0
        val intVal = runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrNull()
        if (intVal != null && intVal > 0.0) return intVal
        val floatVal = runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrNull()
        return if (floatVal != null && floatVal > 0.0) floatVal else 30.0
    }

    fun getAvailableBytes(dir: File = context.cacheDir): Long = runCatching { dir.usableSpace }.getOrDefault(0L)

    companion object {
        const val MAX_FALLBACK_COPY_BYTES = 750L * 1024L * 1024L
    }
}

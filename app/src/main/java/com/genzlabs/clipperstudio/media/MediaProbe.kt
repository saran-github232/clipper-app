package com.genzlabs.clipperstudio.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.genzlabs.clipperstudio.domain.model.MediaMetadata
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaProbe @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun probe(uri: Uri, sizeBytes: Long = 0L): MediaMetadata = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        var videoCodec: String? = null
        var audioCodec: String? = null
        var hasAudio = false
        var colorTransfer: String? = null
        var fps = 30.0
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val swapped = rot == 90 || rot == 270
            val w = if (swapped) rawH else rawW
            val h = if (swapped) rawW else rawH

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val transfer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()
                colorTransfer = when (transfer) {
                    MediaFormat.COLOR_TRANSFER_ST2084 -> "smpte2084"
                    MediaFormat.COLOR_TRANSFER_HLG -> "arib-std-b67"
                    else -> null
                }
            }

            val extractor = MediaExtractor()
            runCatching {
                extractor.setDataSource(context, uri, null)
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
                        if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                            fps = fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble()
                        }
                    } else if (mime.startsWith("audio/") && audioCodec == null) {
                        hasAudio = true
                        audioCodec = if (mime.contains("mp4a")) "aac" else mime
                    }
                }
            }
            extractor.release()

            val actualSize = if (sizeBytes > 0L) sizeBytes else runCatching {
                if (uri.scheme == "file") File(uri.path.orEmpty()).length() else 0L
            }.getOrDefault(0L)

            MediaMetadata(
                durationSec = durationMs / 1000.0,
                width = w,
                height = h,
                fps = if (fps > 0) fps else 30.0,
                hasAudio = hasAudio,
                videoCodec = videoCodec,
                audioCodec = audioCodec,
                pixelFormat = "yuv420p",
                colorTransfer = colorTransfer,
                sizeBytes = actualSize,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun getAvailableBytes(dir: File = context.cacheDir): Long = runCatching { dir.usableSpace }.getOrDefault(0L)
}

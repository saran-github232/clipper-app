package com.genzlabs.clipperstudio.worker

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.genzlabs.clipperstudio.ClipperApp
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.data.db.dao.JobDao
import com.genzlabs.clipperstudio.data.db.dao.MediaDao
import com.genzlabs.clipperstudio.data.db.dao.VoiceBatchDao
import com.genzlabs.clipperstudio.domain.logic.ClipPlanner
import com.genzlabs.clipperstudio.domain.logic.LabelSeries
import com.genzlabs.clipperstudio.domain.logic.SrtParser
import com.genzlabs.clipperstudio.domain.model.PlannedClip
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.media.Media3Engine
import com.genzlabs.clipperstudio.media.OverlayRenderer
import com.genzlabs.clipperstudio.media.ZipBundler
import com.genzlabs.clipperstudio.security.AuditLogger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

@HiltWorker
class CacheCleanupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val jobDao: JobDao,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = runCatching {
        val cutoff = System.currentTimeMillis() - 86_400_000L
        val previewDir = File(applicationContext.cacheDir, "clipper-previews")
        jobDao.findExpired(cutoff).forEach { job ->
            File(previewDir, job.id).deleteRecursively()
            jobDao.upsert(job.copy(status = "expired", outputsJson = "[]", message = "Temporary preview expired after 24h."))
        }
        previewDir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
        // Clean stale fallback-copied imports older than 24h.
        val importDir = File(applicationContext.cacheDir, "clipper-imports")
        importDir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
        Result.success()
    }.getOrElse { Result.success() }
}

@HiltWorker
class BatchClipWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val jobDao: JobDao,
    private val mediaDao: MediaDao,
    private val media3Engine: Media3Engine,
    private val overlayRenderer: OverlayRenderer,
    private val auditLogger: AuditLogger,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val jobId = inputData.getString("job_id") ?: return Result.failure()
        val job = jobDao.findById(jobId) ?: return Result.failure()
        val media = mediaDao.findById(job.mediaId) ?: run {
            jobDao.upsert(job.copy(status = "failed", message = "Source video record is missing. Re-import the video."))
            return Result.failure()
        }

        if (overlayRenderer.freeBytes() < ClipPlanner.MIN_FREE_SPACE_BYTES) {
            jobDao.upsert(job.copy(status = "failed", message = "At least 512 MB of free storage is required."))
            return Result.failure()
        }

        val clips = parseClips(job.clipsJson)
        if (clips.isEmpty()) {
            jobDao.upsert(job.copy(status = "failed", message = "No clip ranges to render."))
            return Result.failure()
        }

        // Android 14/15 OEM ROMs (incl. Vivo Funtouch OS) can block FGS promotion if notifications are denied.
        runCatching { setForeground(createForegroundInfo("Rendering ${job.name}…", 0)) }

        val outDir = overlayRenderer.getPreviewDir(job.id)
        val sourceUri = media.localPath?.takeIf { File(it).exists() }?.let { Uri.fromFile(File(it)) } ?: Uri.parse(media.sourceUri)
        val cues = runCatching { SrtParser.parseSrt(job.srtText) }.getOrDefault(emptyList())
        val customLabels = parseLabels(job.clipLabelsJson)
        val outputs = JSONArray()
        var lastProgressEmitMs = 0L

        return try {
            jobDao.upsert(job.copy(status = "running", progress = 0f, message = "Starting render…", updatedAt = System.currentTimeMillis()))
            if (job.workflow == "merge") {
                val mergedFile = File(outDir, "Merged.mp4")
                media3Engine.mergeClips(sourceUri, clips, mergedFile, job.frameId, job.frameFit) { p ->
                    val now = System.currentTimeMillis()
                    if (p >= 1f || now - lastProgressEmitMs >= 400L) {
                        lastProgressEmitMs = now
                        setProgressAsync(workDataOf("progress" to p))
                    }
                }
                outputs.put(JSONObject().put("name", "Merged.mp4").put("path", mergedFile.absolutePath).put("durationSec", clips.sumOf { it.durationSec }))
            } else {
                clips.forEachIndexed { idx, clip ->
                    if (isStopped) {
                        jobDao.upsert(job.copy(status = "paused", outputsJson = outputs.toString(), message = "Paused. Finished clips are safe."))
                        return Result.failure()
                    }
                    val fileName = "Part-${clip.part.toString().padStart(4, '0')}.mp4"
                    val outFile = File(outDir, fileName)
                    val label = LabelSeries.resolveClipLabel(job.labelText, job.labelMode, idx, job.labelStart, customLabels.getOrElse(idx) { "" })
                    if (job.mode == "copy" && label.isBlank() && job.frameId == "original" && job.resolution == "original") {
                        media3Engine.copySegment(sourceUri, outFile, (clip.startSec * 1000).toLong(), (clip.endSec * 1000).toLong())
                    } else {
                        media3Engine.exportClip(
                            sourceUri = sourceUri,
                            outputFile = outFile,
                            startMs = (clip.startSec * 1000).toLong(),
                            endMs = (clip.endSec * 1000).toLong(),
                            srcWidth = media.width,
                            srcHeight = media.height,
                            resolution = job.resolution,
                            frameId = job.frameId,
                            frameFit = job.frameFit,
                            labelText = label,
                            labelPosition = job.labelPosition,
                            onProgress = { subP ->
                                val now = System.currentTimeMillis()
                                if (now - lastProgressEmitMs >= 500L) {
                                    lastProgressEmitMs = now
                                    val overall = (idx + subP) / clips.size.coerceAtLeast(1)
                                    setProgressAsync(workDataOf("progress" to overall))
                                }
                            },
                        )
                    }
                    val srtName = if (cues.isNotEmpty()) {
                        val rebased = SrtParser.clipSrt(cues, clip.startSec, clip.durationSec)
                        if (rebased.isNotBlank()) {
                            File(outDir, fileName.replace(".mp4", ".srt")).writeText(rebased)
                            fileName.replace(".mp4", ".srt")
                        } else ""
                    } else ""
                    outputs.put(
                        JSONObject()
                            .put("name", fileName)
                            .put("path", outFile.absolutePath)
                            .put("label", label)
                            .put("subtitle", srtName)
                            .put("subtitlePath", if (srtName.isNotBlank()) File(outDir, srtName).absolutePath else "")
                            .put("durationSec", clip.durationSec),
                    )
                    val progress = (idx + 1).toFloat() / clips.size.coerceAtLeast(1)
                    jobDao.upsert(job.copy(status = "running", progress = progress, outputsJson = outputs.toString(), message = "Rendered ${idx + 1}/${clips.size}", updatedAt = System.currentTimeMillis()))
                    setProgressAsync(workDataOf("progress" to progress))
                    runCatching { setForeground(createForegroundInfo("Rendered ${idx + 1}/${clips.size} clips", (progress * 100).toInt())) }
                }
            }
            jobDao.upsert(job.copy(status = "completed", progress = 1f, outputsJson = outputs.toString(), message = "Export complete. Ready for review.", updatedAt = System.currentTimeMillis()))
            runCatching { auditLogger.log("batch", "render_${job.workflow}", "completed", "${clips.size} clip(s) · ${job.platformLabel.ifBlank { job.frameId }}") }
            Result.success()
        } catch (oom: OutOfMemoryError) {
            jobDao.upsert(job.copy(status = "failed", outputsJson = outputs.toString(), message = "Out of memory during render. Try 720p or Original copy mode.", updatedAt = System.currentTimeMillis()))
            Result.failure()
        } catch (e: Exception) {
            jobDao.upsert(job.copy(status = "failed", outputsJson = outputs.toString(), message = e.message?.take(300) ?: "Render failed.", updatedAt = System.currentTimeMillis()))
            runCatching { auditLogger.log("batch", "render_${job.workflow}", "failed", e.message ?: "unknown") }
            Result.failure()
        }
    }

    private fun parseClips(json: String): List<PlannedClip> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            PlannedClip(o.getInt("part"), o.getDouble("startSec"), o.getDouble("endSec"), o.getDouble("durationSec"), o.optString("headerLabel", "Part ${i + 1}"))
        }
    }.getOrDefault(emptyList())

    private fun parseLabels(json: String): List<String> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).map { arr.optString(it, "") }
    }.getOrDefault(emptyList())

    private fun createForegroundInfo(text: String, progress: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, ClipperApp.CHANNEL_RENDER)
            .setSmallIcon(R.drawable.ic_scissors)
            .setContentTitle("Clipper Studio")
            .setContentText(text)
            .setProgress(100, progress, false)
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(1001, notification)
        }
    }
}

@HiltWorker
class VoiceBatchWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val voiceBatchDao: VoiceBatchDao,
    private val media3Engine: Media3Engine,
    private val overlayRenderer: OverlayRenderer,
    private val auditLogger: AuditLogger,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val batchId = inputData.getString("batch_id") ?: return Result.failure()
        val batch = voiceBatchDao.findById(batchId) ?: return Result.failure()
        if (!batch.consentConfirmed) {
            voiceBatchDao.upsert(batch.copy(status = "failed", message = "Voice consent confirmation is required."))
            return Result.failure()
        }
        val items = runCatching { JSONArray(batch.itemsJson) }.getOrNull() ?: run {
            voiceBatchDao.upsert(batch.copy(status = "failed", message = "Invalid batch items list."))
            return Result.failure()
        }
        if (items.length() == 0) {
            voiceBatchDao.upsert(batch.copy(status = "failed", message = "No videos in this voice batch."))
            return Result.failure()
        }
        val outDir = overlayRenderer.getPreviewDir("voice-batches/$batchId")
        val preset = StudioCatalog.voiceById(batch.presetId)
        val pitch = if (batch.customPitchRatio > 0f) batch.customPitchRatio else preset.pitchRatio
        val renderedFiles = mutableListOf<File>()

        voiceBatchDao.upsert(batch.copy(status = "running", progress = 0f, message = "Starting voice transform…"))
        return try {
            for (i in 0 until items.length()) {
                if (isStopped) break
                val item = items.getJSONObject(i)
                val name = item.optString("name", "video_${i + 1}.mp4").replace(Regex("[^a-zA-Z0-9._-]+"), "_").take(50)
                val outFile = File(outDir, "${(i + 1).toString().padStart(2, '0')}-$name-voiced.mp4")
                val srcUri = Uri.parse(item.getString("uri"))
                val durationMs = item.optLong("durationMs", 60_000L).coerceAtLeast(1000L)
                media3Engine.exportClip(srcUri, outFile, 0L, durationMs, pitchRatio = pitch)
                item.put("status", "completed").put("outputPath", outFile.absolutePath).put("aiVoiceReplaced", true)
                renderedFiles.add(outFile)
                val p = (i + 1).toFloat() / items.length().coerceAtLeast(1)
                voiceBatchDao.upsert(batch.copy(status = "running", progress = p, itemsJson = items.toString(), message = "Processed ${i + 1}/${items.length()}"))
                setProgressAsync(workDataOf("progress" to p))
            }
            val zipFile = if (renderedFiles.isNotEmpty()) ZipBundler.bundle(renderedFiles, File(outDir, "voice-batch-$batchId.zip")) else null
            voiceBatchDao.upsert(batch.copy(status = "completed", progress = 1f, itemsJson = items.toString(), zipPath = zipFile?.absolutePath, message = "Processed ${renderedFiles.size} video(s) with ai_voice_replaced:true."))
            runCatching { auditLogger.log("voice_studio", "batch_voice_transform", "completed", "count=${renderedFiles.size} preset=${batch.presetId} aiVoiceReplaced=true") }
            Result.success()
        } catch (oom: OutOfMemoryError) {
            voiceBatchDao.upsert(batch.copy(status = "failed", itemsJson = items.toString(), message = "Out of memory processing voice batch. Try fewer or shorter videos."))
            Result.failure()
        } catch (e: Exception) {
            voiceBatchDao.upsert(batch.copy(status = "failed", itemsJson = items.toString(), message = e.message?.take(300) ?: "Voice batch failed."))
            Result.failure()
        }
    }
}

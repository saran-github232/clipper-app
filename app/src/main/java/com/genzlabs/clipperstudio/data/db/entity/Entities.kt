package com.genzlabs.clipperstudio.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val frameId: String = "9:16",
    val fps: Int = 30,
    val backgroundHex: String = "#000000",
    val timelineJson: String = "[]",
    val thumbnailPath: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "media_assets")
data class MediaAssetEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val sourceUri: String,
    val localPath: String? = null,
    val ext: String,
    val kind: String,
    val mime: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Double,
    val codec: String? = null,
    val audioCodec: String? = null,
    val hasAudio: Boolean = true,
    val colorTransfer: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "batch_jobs")
data class BatchJobEntity(
    @PrimaryKey val id: String,
    val mediaId: String,
    val name: String,
    val workflow: String, // ranges, merge, batch, edited
    val status: String,   // queued, running, paused, completed, failed, expired
    val intervalSec: Int = 120,
    val splitFromMs: Long = 0L,
    val splitToMs: Long = 0L,
    val resolution: String = "original",
    val frameId: String = "original",
    val frameFit: String = "contain",
    val platformKey: String = "original",
    val platformLabel: String = "",
    val mode: String = "exact",
    val labelText: String = "",
    val labelMode: String = "series",
    val labelPosition: String = "above",
    val labelStart: Int? = null,
    val clipLabelsJson: String = "[]",
    val srtText: String = "",
    val clipsJson: String = "[]",
    val outputsJson: String = "[]",
    val progress: Float = 0f,
    val message: String = "",
    val isTemporary: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "script_projects")
data class ScriptProjectEntity(
    @PrimaryKey val id: String,
    val title: String,
    val scriptText: String,
    val templateId: String = "editorial-vox",
    val styleLock: String = "Clean cinematic editorial",
    val frameId: String = "9:16",
    val provider: String = "local-heuristic",
    val scenesJson: String = "[]",
    val finalVideoPath: String? = null,
    val finalSrtPath: String? = null,
    val qaScore: String? = null,
    val status: String = "draft",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "voice_batches")
data class VoiceBatchEntity(
    @PrimaryKey val id: String,
    val presetId: String,
    val customPitchRatio: Float,
    val consentConfirmed: Boolean,
    val itemsJson: String = "[]",
    val zipPath: String? = null,
    val status: String = "queued",
    val progress: Float = 0f,
    val message: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "agent_pipelines")
data class AgentPipelineEntity(
    @PrimaryKey val id: String,
    val mediaId: String,
    val name: String,
    val fromMs: Long,
    val toMs: Long,
    val clipLengthSec: Int,
    val remainderMode: String = "keep",
    val snapEnabled: Boolean = true,
    val seriesTitle: String = "",
    val frameFit: String = "contain",
    val backdrop: String = "black",
    val burnCaptions: Boolean = true,
    val normalizeAudio: Boolean = true,
    val dryRun: Boolean = true,
    val videoType: String = "other",
    val analysisSummary: String = "",
    val partsJson: String = "[]",
    val status: String = "planned",
    val progress: Float = 0f,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "audit_events")
data class AuditEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val category: String,
    val action: String,
    val status: String,
    val detailRedacted: String,
)

package com.genzlabs.clipperstudio.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.genzlabs.clipperstudio.data.db.entity.AgentPipelineEntity
import com.genzlabs.clipperstudio.data.db.entity.AuditEventEntity
import com.genzlabs.clipperstudio.data.db.entity.BatchJobEntity
import com.genzlabs.clipperstudio.data.db.entity.MediaAssetEntity
import com.genzlabs.clipperstudio.data.db.entity.ProjectEntity
import com.genzlabs.clipperstudio.data.db.entity.ScriptProjectEntity
import com.genzlabs.clipperstudio.data.db.entity.VoiceBatchEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun findById(id: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface MediaDao {
    @Query("SELECT * FROM media_assets ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<MediaAssetEntity>>

    @Query("SELECT * FROM media_assets WHERE id = :id")
    suspend fun findById(id: String): MediaAssetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MediaAssetEntity)

    @Query("DELETE FROM media_assets WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface JobDao {
    @Query("SELECT * FROM batch_jobs ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<BatchJobEntity>>

    @Query("SELECT * FROM batch_jobs WHERE id = :id")
    suspend fun findById(id: String): BatchJobEntity?

    @Query("SELECT * FROM batch_jobs WHERE isTemporary = 1 AND createdAt < :cutoff AND status NOT IN ('queued','running','expired')")
    suspend fun findExpired(cutoff: Long): List<BatchJobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: BatchJobEntity)

    @Query("DELETE FROM batch_jobs WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ScriptProjectDao {
    @Query("SELECT * FROM script_projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ScriptProjectEntity>>

    @Query("SELECT * FROM script_projects WHERE id = :id")
    suspend fun findById(id: String): ScriptProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ScriptProjectEntity)

    @Query("DELETE FROM script_projects WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface VoiceBatchDao {
    @Query("SELECT * FROM voice_batches ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<VoiceBatchEntity>>

    @Query("SELECT * FROM voice_batches WHERE id = :id")
    suspend fun findById(id: String): VoiceBatchEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: VoiceBatchEntity)

    @Query("DELETE FROM voice_batches WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface PipelineDao {
    @Query("SELECT * FROM agent_pipelines ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<AgentPipelineEntity>>

    @Query("SELECT * FROM agent_pipelines WHERE id = :id")
    suspend fun findById(id: String): AgentPipelineEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: AgentPipelineEntity)

    @Query("DELETE FROM agent_pipelines WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AuditDao {
    @Query("SELECT * FROM audit_events ORDER BY timestamp DESC LIMIT 500")
    fun observeRecent(): Flow<List<AuditEventEntity>>

    @Query("SELECT * FROM audit_events ORDER BY timestamp ASC")
    suspend fun listAll(): List<AuditEventEntity>

    @Insert
    suspend fun insert(event: AuditEventEntity)
}

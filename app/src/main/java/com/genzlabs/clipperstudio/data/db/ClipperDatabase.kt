package com.genzlabs.clipperstudio.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.genzlabs.clipperstudio.data.db.dao.AuditDao
import com.genzlabs.clipperstudio.data.db.dao.JobDao
import com.genzlabs.clipperstudio.data.db.dao.MediaDao
import com.genzlabs.clipperstudio.data.db.dao.PipelineDao
import com.genzlabs.clipperstudio.data.db.dao.ProjectDao
import com.genzlabs.clipperstudio.data.db.dao.ScriptProjectDao
import com.genzlabs.clipperstudio.data.db.dao.VoiceBatchDao
import com.genzlabs.clipperstudio.data.db.entity.AgentPipelineEntity
import com.genzlabs.clipperstudio.data.db.entity.AuditEventEntity
import com.genzlabs.clipperstudio.data.db.entity.BatchJobEntity
import com.genzlabs.clipperstudio.data.db.entity.MediaAssetEntity
import com.genzlabs.clipperstudio.data.db.entity.ProjectEntity
import com.genzlabs.clipperstudio.data.db.entity.ScriptProjectEntity
import com.genzlabs.clipperstudio.data.db.entity.VoiceBatchEntity

@Database(
    entities = [
        ProjectEntity::class,
        MediaAssetEntity::class,
        BatchJobEntity::class,
        ScriptProjectEntity::class,
        VoiceBatchEntity::class,
        AgentPipelineEntity::class,
        AuditEventEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class ClipperDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun mediaDao(): MediaDao
    abstract fun jobDao(): JobDao
    abstract fun scriptProjectDao(): ScriptProjectDao
    abstract fun voiceBatchDao(): VoiceBatchDao
    abstract fun pipelineDao(): PipelineDao
    abstract fun auditDao(): AuditDao
}

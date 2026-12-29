package com.genzlabs.clipperstudio.di

import android.content.Context
import androidx.room.Room
import com.genzlabs.clipperstudio.data.db.ClipperDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ClipperDatabase =
        Room.databaseBuilder(context, ClipperDatabase::class.java, "clipper_studio.db")
            .fallbackToDestructiveMigration()
            .build()

    @Provides fun provideProjectDao(db: ClipperDatabase) = db.projectDao()
    @Provides fun provideMediaDao(db: ClipperDatabase) = db.mediaDao()
    @Provides fun provideJobDao(db: ClipperDatabase) = db.jobDao()
    @Provides fun provideScriptProjectDao(db: ClipperDatabase) = db.scriptProjectDao()
    @Provides fun provideVoiceBatchDao(db: ClipperDatabase) = db.voiceBatchDao()
    @Provides fun providePipelineDao(db: ClipperDatabase) = db.pipelineDao()
    @Provides fun provideAuditDao(db: ClipperDatabase) = db.auditDao()
}

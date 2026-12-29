package com.genzlabs.clipperstudio

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.genzlabs.clipperstudio.worker.CacheCleanupWorker
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class ClipperApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        installCrashRecorder()
        createNotificationChannels()
        scheduleCacheCleanup()
    }

    /**
     * Records the last uncaught crash stack trace locally (never uploads, never swallows crashes)
     * so device-specific issues can be inspected from Settings -> Last Crash Log.
     */
    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val report = buildString {
                    appendLine("Time: ${Date()}")
                    appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
                    appendLine("Thread: ${thread.name}")
                    appendLine()
                    append(sw.toString().take(12_000))
                }
                File(filesDir, LAST_CRASH_FILE).writeText(report, Charsets.UTF_8)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun createNotificationChannels() {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val renderChannel = NotificationChannel(
                CHANNEL_RENDER,
                "Video & Voice Renders",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Live progress for batch clips, voice changes, storyboards, and QA renders."
            }
            manager.createNotificationChannel(renderChannel)
        }
    }

    private fun scheduleCacheCleanup() {
        runCatching {
            val request = PeriodicWorkRequestBuilder<CacheCleanupWorker>(12, TimeUnit.HOURS).build()
            WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                "clipper_24h_preview_cleanup",
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }

    companion object {
        const val CHANNEL_RENDER = "clipper_renders"
        const val LAST_CRASH_FILE = "last_crash.txt"
    }
}

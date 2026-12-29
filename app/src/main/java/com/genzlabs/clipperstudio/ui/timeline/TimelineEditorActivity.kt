package com.genzlabs.clipperstudio.ui.timeline

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import com.genzlabs.clipperstudio.data.db.dao.ProjectDao
import com.genzlabs.clipperstudio.data.db.entity.ProjectEntity
import com.genzlabs.clipperstudio.databinding.ActivityTimelineEditorBinding
import com.genzlabs.clipperstudio.media.Media3Engine
import com.genzlabs.clipperstudio.media.MediaProbe
import com.genzlabs.clipperstudio.media.MediaStoreExporter
import com.genzlabs.clipperstudio.media.OverlayRenderer
import com.genzlabs.clipperstudio.ui.common.EdgeToEdgeHelper
import com.genzlabs.clipperstudio.ui.common.TimecodeFormatter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import javax.inject.Inject

/**
 * Dedicated ad-free landscape Multitrack Timeline Editor (adapted from Artcraft + Pro Tools).
 * Includes working SeekBar scrubbing, live timecode ticker, live Pro Tools preset previews,
 * unsaved-changes guard, pitch-preserved speed, Room persistence, and Media3 export.
 */
@AndroidEntryPoint
class TimelineEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTimelineEditorBinding
    @Inject lateinit var projectDao: ProjectDao
    @Inject lateinit var media3Engine: Media3Engine
    @Inject lateinit var mediaProbe: MediaProbe
    @Inject lateinit var overlayRenderer: OverlayRenderer

    private var project: ProjectEntity? = null
    private var player: ExoPlayer? = null
    private var clipUri: Uri? = null
    private val speeds = listOf(0.25f, 0.5f, 1.0f, 1.5f, 2.0f, 4.0f)
    private var speedIdx = 2
    private var activePreset = "none"
    private var isDirty = false
    private var draggingSeek = false
    private val handler = Handler(Looper.getMainLooper())

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            clipUri = uri
            player?.setMediaItem(MediaItem.fromUri(uri))
            player?.prepare()
            isDirty = true
            updateStatus()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            if (p != null) {
                val dur = p.duration.coerceAtLeast(0L)
                val pos = p.currentPosition.coerceAtLeast(0L)
                if (!draggingSeek && dur > 0L) {
                    binding.seekTimeline.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                }
                binding.btnPlay.text = if (p.isPlaying) "Pause" else "Play"
                updateStatus(pos, dur)
                handler.postDelayed(this, 200L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        EdgeToEdgeHelper.enableDarkEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        binding = ActivityTimelineEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdgeHelper.applySystemBarInsets(binding.root, applyTop = true, applyBottom = true, applySides = true)

        val projectId = intent.getStringExtra("project_id").orEmpty()
        player = ExoPlayer.Builder(this).build().also { binding.playerView.player = it }

        lifecycleScope.launch {
            project = projectDao.findById(projectId)
            binding.tvProjectTitle.text = project?.name ?: "Untitled Sequence"
            project?.timelineJson?.let { raw ->
                runCatching {
                    val o = JSONObject(raw)
                    activePreset = o.optString("preset", "none")
                    val savedSpeed = o.optDouble("speed", 1.0).toFloat()
                    speedIdx = speeds.indexOfFirst { it == savedSpeed }.takeIf { it >= 0 } ?: 2
                    player?.playbackParameters = PlaybackParameters(speeds[speedIdx])
                    binding.btnSpeed.text = "Speed ${speeds[speedIdx]}x"
                    val uriStr = o.optString("clipUri")
                    if (uriStr.isNotBlank()) {
                        clipUri = Uri.parse(uriStr)
                        player?.setMediaItem(MediaItem.fromUri(clipUri!!))
                        player?.prepare()
                    }
                }
            }
            updateStatus()
        }

        binding.seekTimeline.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = player?.duration?.coerceAtLeast(0L) ?: 0L
                    if (dur > 0L) player?.seekTo((progress / 1000.0 * dur).toLong())
                }
            }
            override fun onStartTrackingTouch(s: SeekBar?) { draggingSeek = true }
            override fun onStopTrackingTouch(s: SeekBar?) { draggingSeek = false }
        })

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmExit()
        })

        binding.btnBack.setOnClickListener { confirmExit() }
        binding.btnImportClip.setOnClickListener {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
        binding.btnPlay.setOnClickListener {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        binding.btnPresetFade.setOnClickListener { applyPreset("fade") }
        binding.btnPresetAudioFade.setOnClickListener { applyPreset("audio_fade") }
        binding.btnPresetRise.setOnClickListener { applyPreset("rise") }
        binding.btnPresetZoom.setOnClickListener { applyPreset("zoom") }
        binding.btnSpeed.setOnClickListener {
            speedIdx = (speedIdx + 1) % speeds.size
            val s = speeds[speedIdx]
            player?.playbackParameters = PlaybackParameters(s)
            binding.btnSpeed.text = "Speed ${s}x"
            isDirty = true
            updateStatus()
        }

        binding.btnSaveProject.setOnClickListener { saveProject(showToast = true) }

        binding.btnExportSequence.setOnClickListener {
            val uri = clipUri ?: run {
                Toast.makeText(this, "Import a clip first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            binding.btnExportSequence.isEnabled = false
            val outFile = File(overlayRenderer.getPreviewDir("sequences"), "Sequence-${System.currentTimeMillis()}.mp4")
            lifecycleScope.launch {
                runCatching {
                    val meta = mediaProbe.probe(uri)
                    val durMs = (meta.durationSec * 1000).toLong().coerceAtLeast(1000L)
                    media3Engine.exportClip(
                        sourceUri = uri,
                        outputFile = outFile,
                        startMs = 0L,
                        endMs = durMs,
                        srcWidth = meta.width,
                        srcHeight = meta.height,
                        frameId = project?.frameId ?: "9:16",
                    )
                    MediaStoreExporter.saveVideoToGallery(this@TimelineEditorActivity, outFile, outFile.name)
                    Toast.makeText(this@TimelineEditorActivity, "Exported ${outFile.name} to Movies/ClipperStudio", Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(this@TimelineEditorActivity, it.message ?: "Export failed.", Toast.LENGTH_LONG).show()
                }
                binding.btnExportSequence.isEnabled = true
            }
        }

        handler.post(tick)
    }

    private fun applyPreset(name: String) {
        activePreset = name
        isDirty = true
        val pv = binding.playerView
        pv.alpha = 1f; pv.scaleX = 1f; pv.scaleY = 1f; pv.translationY = 0f
        when (name) {
            "fade" -> { pv.alpha = 0f; pv.animate().alpha(1f).setDuration(600L).start() }
            "rise" -> { pv.translationY = 80f; pv.alpha = 0.2f; pv.animate().translationY(0f).alpha(1f).setDuration(550L).start() }
            "zoom" -> pv.animate().scaleX(1.12f).scaleY(1.12f).setDuration(900L).withEndAction { pv.animate().scaleX(1f).scaleY(1f).setDuration(400L).start() }.start()
            "audio_fade" -> { player?.volume = 0.2f; handler.postDelayed({ player?.volume = 1.0f }, 500L) }
        }
        Toast.makeText(this, "Applied preset: $name", Toast.LENGTH_SHORT).show()
        updateStatus()
    }

    private fun saveProject(showToast: Boolean, onDone: (() -> Unit)? = null) {
        val p = project ?: run { onDone?.invoke(); return }
        val json = JSONObject()
            .put("preset", activePreset)
            .put("speed", speeds[speedIdx])
            .put("clipUri", clipUri?.toString().orEmpty())
            .toString()
        lifecycleScope.launch {
            val updated = p.copy(timelineJson = json, updatedAt = System.currentTimeMillis())
            projectDao.upsert(updated)
            project = updated
            isDirty = false
            if (showToast) Toast.makeText(this@TimelineEditorActivity, "Project saved locally.", Toast.LENGTH_SHORT).show()
            onDone?.invoke()
        }
    }

    private fun confirmExit() {
        if (!isDirty) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Unsaved changes")
            .setMessage("Save your sequence changes before leaving?")
            .setPositiveButton("Save & exit") { _, _ -> saveProject(showToast = false) { finish() } }
            .setNegativeButton("Discard") { _, _ -> finish() }
            .setNeutralButton("Keep editing", null)
            .show()
    }

    private fun updateStatus(posMs: Long = 0L, durMs: Long = 0L) {
        val clipState = if (clipUri != null) "Loaded" else "Empty"
        val tc = if (durMs > 0L) "${TimecodeFormatter.formatMs(posMs)} / ${TimecodeFormatter.formatMs(durMs)}" else "00:00:00.000"
        binding.tvTimelineStatus.text = "$tc · V1: $clipState · Preset: $activePreset · Speed ${speeds[speedIdx]}x"
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }
}

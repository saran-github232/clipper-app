package com.genzlabs.clipperstudio.ui.timeline

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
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
import com.genzlabs.clipperstudio.media.MediaStoreExporter
import com.genzlabs.clipperstudio.media.OverlayRenderer
import com.genzlabs.clipperstudio.ui.common.EdgeToEdgeHelper
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * Dedicated ad-free landscape Multitrack Timeline Editor (adapted from Artcraft + Pro Tools).
 */
@AndroidEntryPoint
class TimelineEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTimelineEditorBinding
    @Inject lateinit var projectDao: ProjectDao
    @Inject lateinit var media3Engine: Media3Engine
    @Inject lateinit var overlayRenderer: OverlayRenderer

    private var project: ProjectEntity? = null
    private var player: ExoPlayer? = null
    private var clipUri: Uri? = null
    private val speeds = listOf(0.25f, 0.5f, 1.0f, 1.5f, 2.0f, 4.0f)
    private var speedIdx = 2
    private var activePreset = "none"

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            clipUri = uri
            player?.setMediaItem(MediaItem.fromUri(uri))
            player?.prepare()
            updateStatus()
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
        }

        binding.btnBack.setOnClickListener { finish() }
        binding.btnImportClip.setOnClickListener {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
        binding.btnPlay.setOnClickListener { player?.let { if (it.isPlaying) it.pause() else it.play() } }
        binding.btnPresetFade.setOnClickListener { activePreset = "fade"; updateStatus() }
        binding.btnPresetAudioFade.setOnClickListener { activePreset = "audio_fade"; updateStatus() }
        binding.btnPresetRise.setOnClickListener { activePreset = "rise"; updateStatus() }
        binding.btnPresetZoom.setOnClickListener { activePreset = "zoom"; updateStatus() }
        binding.btnSpeed.setOnClickListener {
            speedIdx = (speedIdx + 1) % speeds.size
            val s = speeds[speedIdx]
            player?.playbackParameters = PlaybackParameters(s)
            binding.btnSpeed.text = "Speed ${s}x"
            updateStatus()
        }

        binding.btnSaveProject.setOnClickListener {
            val p = project ?: return@setOnClickListener
            lifecycleScope.launch {
                projectDao.upsert(p.copy(updatedAt = System.currentTimeMillis()))
                Toast.makeText(this@TimelineEditorActivity, "Project saved locally.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnExportSequence.setOnClickListener {
            val uri = clipUri ?: run {
                Toast.makeText(this, "Import a clip first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val outFile = File(overlayRenderer.getPreviewDir("sequences"), "Sequence-${System.currentTimeMillis()}.mp4")
            lifecycleScope.launch {
                runCatching {
                    val dur = player?.duration?.coerceAtLeast(1000L) ?: 10_000L
                    media3Engine.exportClip(uri, outFile, 0L, dur, frameId = project?.frameId ?: "9:16")
                    MediaStoreExporter.saveVideoToGallery(this@TimelineEditorActivity, outFile, outFile.name)
                    Toast.makeText(this@TimelineEditorActivity, "Exported ${outFile.name} to Movies/ClipperStudio", Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(this@TimelineEditorActivity, it.message ?: "Export failed.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun updateStatus() {
        val clipState = if (clipUri != null) "Loaded" else "Empty"
        binding.tvTimelineStatus.text = "V1: $clipState · Preset: $activePreset · Speed ${speeds[speedIdx]}x"
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}

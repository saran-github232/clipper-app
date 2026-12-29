package com.genzlabs.clipperstudio.ui.clipeditor

import android.net.Uri
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.databinding.ActivityClipEditorBinding
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.domain.model.TextOverlayLayer
import com.genzlabs.clipperstudio.media.Media3Engine
import com.genzlabs.clipperstudio.media.MediaStoreExporter
import com.genzlabs.clipperstudio.media.OverlayRenderer
import com.genzlabs.clipperstudio.ui.common.EdgeToEdgeHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.UUID
import javax.inject.Inject

/**
 * Ad-free finished-clip overlay & aspect-ratio editor (max 20 text/emoji layers, offline Emoji 16.0 catalog).
 */
@AndroidEntryPoint
class ClipEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityClipEditorBinding
    @Inject lateinit var media3Engine: Media3Engine
    @Inject lateinit var overlayRenderer: OverlayRenderer

    private var player: ExoPlayer? = null
    private val layers = mutableListOf<TextOverlayLayer>()
    private var videoPath: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        EdgeToEdgeHelper.enableDarkEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        binding = ActivityClipEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdgeHelper.applySystemBarInsets(binding.root, includeIme = true)

        videoPath = intent.getStringExtra("video_path").orEmpty()
        binding.btnBack.setOnClickListener { finish() }

        val ratios = listOf("original") + StudioCatalog.FRAME_PRESETS.map { "${it.id} (${it.width}×${it.height})" }
        binding.spAspectRatio.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, ratios)
        binding.spFont.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, StudioCatalog.TEXT_FONTS)

        if (videoPath.isNotBlank() && File(videoPath).exists()) {
            player = ExoPlayer.Builder(this).build().also {
                binding.playerView.player = it
                it.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(videoPath))))
                it.prepare()
            }
        }

        binding.btnEmojiPicker.setOnClickListener { openOfflineEmojiPicker() }
        binding.btnAddLayer.setOnClickListener {
            if (layers.size >= 20) {
                Toast.makeText(this, "Maximum 20 text layers allowed.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val text = binding.etLayerText.text?.toString()?.trim().orEmpty()
            if (text.isEmpty()) return@setOnClickListener
            layers.add(
                TextOverlayLayer(
                    id = UUID.randomUUID().toString(),
                    text = text,
                    startSec = 0.0,
                    endSec = 5.0,
                    fontName = StudioCatalog.TEXT_FONTS[binding.spFont.selectedItemPosition],
                ),
            )
            binding.etLayerText.setText("")
            renderLayersList()
        }

        binding.btnRenderEdit.setOnClickListener { renderEditedClip() }
    }

    private fun openOfflineEmojiPicker() {
        lifecycleScope.launch {
            val emojis = withContext(Dispatchers.IO) {
                runCatching {
                    val json = resources.openRawResource(R.raw.emojis).bufferedReader().use { it.readText() }
                    val arr = JSONArray(json)
                    (0 until minOf(120, arr.length())).map { arr.getJSONObject(it).getString("emoji") }
                }.getOrDefault(listOf("🔥", "🎬", "✨", "❤️", "😂", "👍", "⚡", "🎯"))
            }
            MaterialAlertDialogBuilder(this@ClipEditorActivity)
                .setTitle("Offline Unicode Emoji Picker")
                .setItems(emojis.toTypedArray()) { _, which ->
                    binding.etLayerText.append(emojis[which])
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun renderLayersList() {
        binding.tvLayerCount.text = "Layers: ${layers.size} / 20"
        binding.llLayers.removeAllViews()
        layers.forEachIndexed { idx, l ->
            binding.llLayers.addView(TextView(this).apply {
                text = "#${idx + 1} · ${l.fontName}: ${l.text}"
                setPadding(16, 14, 16, 14)
                setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                setBackgroundResource(R.drawable.bg_card)
                setOnClickListener {
                    layers.removeAt(idx)
                    renderLayersList()
                }
            })
        }
    }

    private fun renderEditedClip() {
        val src = File(videoPath)
        if (!src.exists()) {
            Toast.makeText(this, "Source clip not found.", Toast.LENGTH_SHORT).show()
            return
        }
        val frameId = if (binding.spAspectRatio.selectedItemPosition == 0) "original"
        else StudioCatalog.FRAME_PRESETS[binding.spAspectRatio.selectedItemPosition - 1].id
        val fit = if (binding.rbEditCover.isChecked) "cover" else "contain"
        val outFile = File(overlayRenderer.getPreviewDir("edited"), "Final-${System.currentTimeMillis()}.mp4")
        val combinedLabel = layers.joinToString(" ") { it.text }.take(100)

        lifecycleScope.launch {
            runCatching {
                media3Engine.exportClip(
                    sourceUri = Uri.fromFile(src),
                    outputFile = outFile,
                    startMs = 0L,
                    endMs = player?.duration?.coerceAtLeast(1000L) ?: 30_000L,
                    frameId = frameId,
                    frameFit = fit,
                    labelText = combinedLabel,
                )
                MediaStoreExporter.saveVideoToGallery(this@ClipEditorActivity, outFile, outFile.name)
                Toast.makeText(this@ClipEditorActivity, "Saved ${outFile.name} to Movies/ClipperStudio", Toast.LENGTH_LONG).show()
                finish()
            }.onFailure {
                Toast.makeText(this@ClipEditorActivity, it.message ?: "Edit render failed.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}

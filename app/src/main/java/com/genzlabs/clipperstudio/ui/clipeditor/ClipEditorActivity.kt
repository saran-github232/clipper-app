package com.genzlabs.clipperstudio.ui.clipeditor

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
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
import com.genzlabs.clipperstudio.media.MediaProbe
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
 * Ad-free finished-clip overlay & aspect-ratio editor matching web ClipEditor:
 * up to 20 layers, 8 fonts, 10 color swatches, bold/italic/dark box, start/end timing,
 * 10 aspect ratios (Fit/Fill), and searchable offline Unicode Emoji 16.0 catalog.
 */
@AndroidEntryPoint
class ClipEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityClipEditorBinding
    @Inject lateinit var media3Engine: Media3Engine
    @Inject lateinit var mediaProbe: MediaProbe
    @Inject lateinit var overlayRenderer: OverlayRenderer

    private var player: ExoPlayer? = null
    private val layers = mutableListOf<TextOverlayLayer>()
    private var selectedColorHex = "#FFFFFF"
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
        buildColorSwatches()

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
            val start = binding.etLayerStart.text?.toString()?.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
            val end = binding.etLayerEnd.text?.toString()?.toDoubleOrNull()?.coerceAtLeast(start + 0.5) ?: (start + 5.0)
            layers.add(
                TextOverlayLayer(
                    id = UUID.randomUUID().toString(),
                    text = text,
                    startSec = start,
                    endSec = end,
                    fontName = StudioCatalog.TEXT_FONTS[binding.spFont.selectedItemPosition],
                    bold = binding.cbBold.isChecked,
                    italic = binding.cbItalic.isChecked,
                    colorHex = selectedColorHex,
                    showBox = binding.cbShowBox.isChecked,
                ),
            )
            binding.etLayerText.setText("")
            renderLayersList()
        }

        binding.btnRenderEdit.setOnClickListener { renderEditedClip() }
    }

    private fun buildColorSwatches() {
        binding.llColorSwatches.removeAllViews()
        StudioCatalog.COLOR_SWATCHES.forEach { (name, hex) ->
            val selected = hex.equals(selectedColorHex, ignoreCase = true)
            val view = View(this).apply {
                contentDescription = "$name text color"
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(hex))
                    setStroke(if (selected) 6 else 2, if (selected) ContextCompat.getColor(this@ClipEditorActivity, R.color.cs_accent) else Color.DKGRAY)
                }
                layoutParams = LinearLayout.LayoutParams(76, 76).apply { marginEnd = 16 }
                setOnClickListener {
                    selectedColorHex = hex
                    buildColorSwatches()
                }
            }
            binding.llColorSwatches.addView(view)
        }
    }

    private fun openOfflineEmojiPicker() {
        lifecycleScope.launch {
            val all = withContext(Dispatchers.IO) {
                runCatching {
                    val json = resources.openRawResource(R.raw.emojis).bufferedReader().use { it.readText() }
                    val arr = JSONArray(json)
                    (0 until arr.length()).map { i ->
                        val o = arr.getJSONObject(i)
                        o.getString("emoji") to o.optString("name", "")
                    }
                }.getOrDefault(listOf("🔥" to "fire", "🎬" to "clapper", "✨" to "sparkles", "❤️" to "heart", "😂" to "joy", "👍" to "thumbs up"))
            }
            val search = EditText(this@ClipEditorActivity).apply { hint = "Search emojis (e.g. fire, heart, smile)…" }
            val container = LinearLayout(this@ClipEditorActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 16, 24, 16)
                addView(search)
            }
            val resultsText = TextView(this@ClipEditorActivity).apply {
                textSize = 22f
                setPadding(0, 16, 0, 16)
                setTextColor(ContextCompat.getColor(this@ClipEditorActivity, R.color.cs_text_primary))
            }
            var shown = all.take(80)
            fun updateList(query: String) {
                shown = if (query.isBlank()) all.take(80)
                else all.filter { it.second.contains(query, true) || it.first.contains(query) }.take(80)
                resultsText.text = shown.joinToString("  ") { it.first }.ifBlank { "No emojis match." }
            }
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = updateList(s?.toString().orEmpty())
                override fun afterTextChanged(s: Editable?) = Unit
            })
            updateList("")
            container.addView(resultsText)
            MaterialAlertDialogBuilder(this@ClipEditorActivity)
                .setTitle("Offline Unicode Emoji 16.0 (${all.size})")
                .setView(container)
                .setPositiveButton("Pick from matches") { _, _ ->
                    val picks = shown.map { "${it.first}  ${it.second}" }.toTypedArray()
                    if (picks.isNotEmpty()) {
                        MaterialAlertDialogBuilder(this@ClipEditorActivity)
                            .setItems(picks) { _, idx -> binding.etLayerText.append(shown[idx].first) }
                            .show()
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun renderLayersList() {
        binding.tvLayerCount.text = "Layers: ${layers.size} / 20 (tap to remove)"
        binding.llLayers.removeAllViews()
        layers.forEachIndexed { idx, l ->
            binding.llLayers.addView(TextView(this).apply {
                text = "#${idx + 1} · ${l.startSec}s–${l.endSec}s · ${l.fontName} (${l.colorHex})\n${l.text}"
                setPadding(20, 16, 20, 16)
                setTextColor(runCatching { Color.parseColor(l.colorHex) }.getOrDefault(Color.WHITE))
                setBackgroundResource(R.drawable.bg_card)
                setOnClickListener {
                    layers.removeAt(idx)
                    renderLayersList()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 }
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
        binding.btnRenderEdit.isEnabled = false

        lifecycleScope.launch {
            runCatching {
                val meta = mediaProbe.probe(Uri.fromFile(src), src.length())
                media3Engine.exportClip(
                    sourceUri = Uri.fromFile(src),
                    outputFile = outFile,
                    startMs = 0L,
                    endMs = (meta.durationSec * 1000).toLong().coerceAtLeast(1000L),
                    srcWidth = meta.width,
                    srcHeight = meta.height,
                    frameId = frameId,
                    frameFit = fit,
                    layers = layers.toList(),
                )
                MediaStoreExporter.saveVideoToGallery(this@ClipEditorActivity, outFile, outFile.name)
                Toast.makeText(this@ClipEditorActivity, "Saved ${outFile.name} to Movies/ClipperStudio", Toast.LENGTH_LONG).show()
                finish()
            }.onFailure {
                Toast.makeText(this@ClipEditorActivity, it.message ?: "Edit render failed.", Toast.LENGTH_LONG).show()
            }
            binding.btnRenderEdit.isEnabled = true
        }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}

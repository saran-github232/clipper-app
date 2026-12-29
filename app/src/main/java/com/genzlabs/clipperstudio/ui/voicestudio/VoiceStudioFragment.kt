package com.genzlabs.clipperstudio.ui.voicestudio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.ads.AdManager
import com.genzlabs.clipperstudio.data.db.dao.VoiceBatchDao
import com.genzlabs.clipperstudio.data.db.entity.VoiceBatchEntity
import com.genzlabs.clipperstudio.databinding.FragmentVoiceStudioBinding
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.media.MediaProbe
import com.genzlabs.clipperstudio.worker.VoiceBatchWorker
import com.google.android.material.button.MaterialButton
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class VoiceStudioFragment : Fragment() {
    private var _binding: FragmentVoiceStudioBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var voiceBatchDao: VoiceBatchDao
    @Inject lateinit var mediaProbe: MediaProbe
    @Inject lateinit var adManager: AdManager

    private val selectedUris = mutableListOf<Uri>()
    private var pitchRatio = 0.84f
    private var lastBatchesKey = ""

    private val docMultiPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        selectedUris.clear()
        selectedUris.addAll(uris.take(50))
        _binding?.tvSelectedCount?.text = "${selectedUris.size} / 50 videos selected"
    }

    private val fallbackMultiPicker = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        selectedUris.clear()
        selectedUris.addAll(uris.take(50))
        _binding?.tvSelectedCount?.text = "${selectedUris.size} / 50 videos selected"
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentVoiceStudioBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.btnPickVideos.setOnClickListener {
            val ok = runCatching { docMultiPicker.launch(arrayOf("video/*")) }.isSuccess
            if (!ok) {
                runCatching {
                    fallbackMultiPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }.onFailure { toast("No video picker found.") }
            }
        }

        binding.spVoicePreset.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            StudioCatalog.VOICE_PRESETS.map { "${it.label} (${it.pitchRatio}x) · ${it.eqNote}" },
        )
        binding.spVoicePreset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val b = _binding ?: return
                val safePos = pos.coerceIn(0, StudioCatalog.VOICE_PRESETS.lastIndex)
                pitchRatio = StudioCatalog.VOICE_PRESETS[safePos].pitchRatio
                b.seekPitch.progress = ((pitchRatio - 0.65f) * 100f).toInt().coerceIn(0, 85)
                b.tvPitchLabel.text = "Pitch ratio: %.2fx (0.65x – 1.50x)".format(pitchRatio)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.seekPitch.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    pitchRatio = (0.65f + progress / 100f).coerceIn(0.65f, 1.50f)
                    _binding?.tvPitchLabel?.text = "Pitch ratio: %.2fx (0.65x – 1.50x)".format(pitchRatio)
                }
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })

        binding.btnStartVoiceBatch.setOnClickListener {
            if (selectedUris.isEmpty()) {
                toast("Select at least 1 video (up to 50).")
                return@setOnClickListener
            }
            if (!binding.cbConsent.isChecked) {
                toast("Please confirm voice ownership/consent before processing.")
                return@setOnClickListener
            }
            val start = { enqueueBatch() }
            val act = activity
            if (selectedUris.size > 5 && !adManager.isAdFree && act != null) {
                adManager.showRewarded(act, onRewarded = start, onUnavailable = start)
            } else start()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                voiceBatchDao.observeAll().distinctUntilChanged().collect { batches ->
                    val b = _binding ?: return@collect
                    val key = batches.joinToString("|") { "${it.id}:${it.status}:${(it.progress * 100).toInt()}:${it.zipPath}" }
                    if (key == lastBatchesKey) return@collect
                    lastBatchesKey = key
                    b.llBatches.removeAllViews()
                    val ctx = context ?: return@collect
                    batches.forEach { batch ->
                        val card = LinearLayout(ctx).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(24, 20, 24, 20)
                            setBackgroundResource(R.drawable.bg_card)
                            addView(
                                TextView(ctx).apply {
                                    text = "${StudioCatalog.voiceById(batch.presetId).label} · ${batch.status.uppercase()} (${(batch.progress * 100).toInt()}%)\n${batch.message}"
                                    setTextColor(ContextCompat.getColor(ctx, R.color.cs_text_primary))
                                },
                            )
                            val zipPath = batch.zipPath
                            if (!zipPath.isNullOrBlank() && File(zipPath).exists()) {
                                addView(
                                    MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                                        text = "Share / Save Batch ZIP"
                                        setOnClickListener {
                                            runCatching {
                                                val uri = FileProvider.getUriForFile(
                                                    ctx,
                                                    "${ctx.packageName}.fileprovider",
                                                    File(zipPath),
                                                )
                                                startActivity(
                                                    Intent.createChooser(
                                                        Intent(Intent.ACTION_SEND).apply {
                                                            type = "application/zip"
                                                            putExtra(Intent.EXTRA_STREAM, uri)
                                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                        },
                                                        "Export Voice Studio ZIP",
                                                    ),
                                                )
                                            }.onFailure {
                                                toast("Share failed: ${it.message ?: "unknown error"}")
                                            }
                                        }
                                    },
                                )
                            }
                        }
                        b.llBatches.addView(
                            card.apply {
                                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
                            },
                        )
                    }
                }
            }
        }
    }

    private fun enqueueBatch() {
        val b = _binding ?: return
        val presetIdx = b.spVoicePreset.selectedItemPosition.coerceIn(0, StudioCatalog.VOICE_PRESETS.lastIndex)
        val preset = StudioCatalog.VOICE_PRESETS[presetIdx]
        val snapshot = selectedUris.toList()
        val appCtx = requireContext().applicationContext
        b.btnStartVoiceBatch.isEnabled = false
        b.tvSelectedCount.text = "Inspecting ${snapshot.size} video(s)…"

        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val arr = JSONArray()
                var skippedNoAudio = 0
                snapshot.forEachIndexed { idx, uri ->
                    runCatching { appCtx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    val info = mediaProbe.resolveDisplayInfo(uri)
                    val meta = runCatching { mediaProbe.probe(uri, info.sizeBytes) }.getOrNull()
                    if (meta == null || !meta.hasAudio) {
                        skippedNoAudio += 1
                        return@forEachIndexed
                    }
                    arr.put(
                        JSONObject()
                            .put("index", idx + 1)
                            .put("name", info.displayName)
                            .put("uri", uri.toString())
                            .put("durationMs", (meta.durationSec * 1000).toLong().coerceAtLeast(1000L))
                            .put("status", "queued"),
                    )
                }
                if (arr.length() == 0) {
                    if (isAdded) toast("None of the selected videos have a readable audio track.")
                    return@runCatching
                }
                val batch = VoiceBatchEntity(
                    id = UUID.randomUUID().toString(),
                    presetId = preset.id,
                    customPitchRatio = pitchRatio,
                    consentConfirmed = true,
                    itemsJson = arr.toString(),
                )
                voiceBatchDao.upsert(batch)
                WorkManager.getInstance(appCtx).enqueue(
                    OneTimeWorkRequestBuilder<VoiceBatchWorker>()
                        .setInputData(workDataOf("batch_id" to batch.id))
                        .build(),
                )
                val note = if (skippedNoAudio > 0) " (skipped $skippedNoAudio silent/unreadable)" else ""
                if (isAdded) toast("Queued ${arr.length()} video(s) for voice transformation.$note")
            }.onFailure {
                if (isAdded) toast(it.message ?: "Failed to queue voice batch.")
            }
            _binding?.tvSelectedCount?.text = "${selectedUris.size} / 50 videos selected"
            _binding?.btnStartVoiceBatch?.isEnabled = true
        }
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        lastBatchesKey = ""
        super.onDestroyView()
        _binding = null
    }
}

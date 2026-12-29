package com.genzlabs.clipperstudio.ui.voicestudio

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
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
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

    private val picker = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        selectedUris.clear()
        selectedUris.addAll(uris.take(50))
        binding.tvSelectedCount.text = "${selectedUris.size} / 50 videos selected"
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentVoiceStudioBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.btnPickVideos.setOnClickListener {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }

        binding.spVoicePreset.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            StudioCatalog.VOICE_PRESETS.map { "${it.label} (${it.pitchRatio}x) · ${it.eqNote}" },
        )
        binding.spVoicePreset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                pitchRatio = StudioCatalog.VOICE_PRESETS[pos].pitchRatio
                binding.seekPitch.progress = ((pitchRatio - 0.65f) * 100f).toInt().coerceIn(0, 85)
                binding.tvPitchLabel.text = "Pitch ratio: %.2fx (0.65x – 1.50x)".format(pitchRatio)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.seekPitch.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    pitchRatio = (0.65f + progress / 100f).coerceIn(0.65f, 1.50f)
                    binding.tvPitchLabel.text = "Pitch ratio: %.2fx (0.65x – 1.50x)".format(pitchRatio)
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
            if (selectedUris.size > 5 && !adManager.isAdFree) {
                adManager.showRewarded(requireActivity(), onRewarded = start, onUnavailable = start)
            } else start()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                voiceBatchDao.observeAll().collect { batches ->
                    binding.llBatches.removeAllViews()
                    batches.forEach { b ->
                        val card = LinearLayout(requireContext()).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(24, 20, 24, 20)
                            setBackgroundResource(R.drawable.bg_card)
                            addView(TextView(context).apply {
                                text = "${StudioCatalog.voiceById(b.presetId).label} · ${b.status.uppercase()} (${(b.progress * 100).toInt()}%)\n${b.message}"
                                setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                            })
                            val zipPath = b.zipPath
                            if (!zipPath.isNullOrBlank() && java.io.File(zipPath).exists()) {
                                addView(com.google.android.material.button.MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                                    text = "Share / Save Batch ZIP"
                                    setOnClickListener {
                                        val uri = androidx.core.content.FileProvider.getUriForFile(
                                            requireContext(),
                                            "${requireContext().packageName}.fileprovider",
                                            java.io.File(zipPath),
                                        )
                                        startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                            type = "application/zip"
                                            putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }, "Export Voice Studio ZIP"))
                                    }
                                })
                            }
                        }
                        binding.llBatches.addView(card.apply {
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
                        })
                    }
                }
            }
        }
    }

    private fun enqueueBatch() {
        val preset = StudioCatalog.VOICE_PRESETS[binding.spVoicePreset.selectedItemPosition]
        viewLifecycleOwner.lifecycleScope.launch {
            val arr = JSONArray()
            var skippedNoAudio = 0
            selectedUris.forEachIndexed { idx, uri ->
                runCatching { requireContext().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                val meta = mediaProbe.probe(uri)
                if (!meta.hasAudio) {
                    skippedNoAudio += 1
                    return@forEachIndexed
                }
                arr.put(
                    JSONObject()
                        .put("index", idx + 1)
                        .put("name", uri.lastPathSegment?.substringAfterLast('/') ?: "clip_${idx + 1}.mp4")
                        .put("uri", uri.toString())
                        .put("durationMs", (meta.durationSec * 1000).toLong().coerceAtLeast(1000L))
                        .put("status", "queued"),
                )
            }
            if (arr.length() == 0) {
                toast("None of the selected videos have an audio track.")
                return@launch
            }
            val batch = VoiceBatchEntity(
                id = UUID.randomUUID().toString(),
                presetId = preset.id,
                customPitchRatio = pitchRatio,
                consentConfirmed = true,
                itemsJson = arr.toString(),
            )
            voiceBatchDao.upsert(batch)
            WorkManager.getInstance(requireContext()).enqueue(
                OneTimeWorkRequestBuilder<VoiceBatchWorker>()
                    .setInputData(workDataOf("batch_id" to batch.id))
                    .build(),
            )
            val note = if (skippedNoAudio > 0) " (skipped $skippedNoAudio silent video(s))" else ""
            toast("Queued ${arr.length()} video(s) for voice transformation.$note")
        }
    }

    private fun toast(msg: String) = Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

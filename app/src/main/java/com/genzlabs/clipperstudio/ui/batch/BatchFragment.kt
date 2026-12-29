package com.genzlabs.clipperstudio.ui.batch

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.ads.AdManager
import com.genzlabs.clipperstudio.data.db.dao.JobDao
import com.genzlabs.clipperstudio.data.db.dao.MediaDao
import com.genzlabs.clipperstudio.data.db.entity.BatchJobEntity
import com.genzlabs.clipperstudio.data.db.entity.MediaAssetEntity
import com.genzlabs.clipperstudio.data.prefs.UserPreferences
import com.genzlabs.clipperstudio.databinding.FragmentBatchBinding
import com.genzlabs.clipperstudio.domain.logic.ClipPlanner
import com.genzlabs.clipperstudio.domain.logic.LabelSeries
import com.genzlabs.clipperstudio.domain.logic.SrtParser
import com.genzlabs.clipperstudio.domain.model.ClipRange
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.media.MediaProbe
import com.genzlabs.clipperstudio.ui.common.TimecodeFormatter
import com.genzlabs.clipperstudio.ui.review.ReviewClipDialogFragment
import com.genzlabs.clipperstudio.worker.BatchClipWorker
import com.google.android.material.button.MaterialButton
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class BatchFragment : Fragment() {
    private var _binding: FragmentBatchBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var mediaDao: MediaDao
    @Inject lateinit var jobDao: JobDao
    @Inject lateinit var mediaProbe: MediaProbe
    @Inject lateinit var userPreferences: UserPreferences
    @Inject lateinit var adManager: AdManager

    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var selectedMedia: MediaAssetEntity? = null
    private var currentPositionSec = 0.0
    private var stopAtSec: Double? = null
    private var workflow = "batch"
    private val ranges = mutableListOf(ClipRange(0.0, 30.0))

    private val intervalValues = listOf(60, 90, 120, 150, 180)
    private val resolutionValues = listOf("original", "720", "1080", "2160")
    private val labelModes = listOf("series", "fixed", "custom")
    private val labelPositions = listOf("above", "top", "bottom")

    private val videoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) importVideo(uri)
    }

    private val srtPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importSrtFile(uri)
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && _binding != null) {
                val dur = (selectedMedia?.durationMs ?: 0L) / 1000.0
                currentPositionSec = (p.currentPosition / 1000.0).coerceAtLeast(0.0)
                val limit = stopAtSec
                if (limit != null && currentPositionSec >= limit && p.isPlaying) {
                    p.pause()
                    stopAtSec = null
                }
                binding.scrubber.updateState(dur, currentPositionSec, p.isPlaying)
                handler.postDelayed(this, 200L)
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentBatchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        player = ExoPlayer.Builder(requireContext()).build().also { binding.playerView.player = it }

        binding.btnImportFootage.setOnClickListener {
            videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
        binding.btnImportSrt.setOnClickListener {
            srtPicker.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream"))
        }

        binding.scrubber.onSeek = { sec ->
            stopAtSec = null
            player?.seekTo((sec * 1000).toLong())
            currentPositionSec = sec
        }
        binding.scrubber.onTogglePlay = {
            stopAtSec = null
            player?.let { if (it.isPlaying) it.pause() else it.play() }
        }

        binding.toggleWorkflow.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            workflow = when (checkedId) {
                R.id.btnModeRanges -> "ranges"
                R.id.btnModeMerge -> "merge"
                else -> "batch"
            }
            binding.cardAutoSplit.visibility = if (workflow == "batch") View.VISIBLE else View.GONE
            binding.cardRanges.visibility = if (workflow == "batch") View.GONE else View.VISIBLE
            binding.tvRangesTitle.text = if (workflow == "merge") "Merge in this order (≤ 3 min each)" else "Keep these time ranges"
            if (workflow == "merge") binding.rbExact.isChecked = true
            refreshRangesUi()
            updateSummary()
        }

        binding.spClipLength.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            intervalValues.map { "${it / 60.0} min ($it s)" },
        )
        binding.spResolution.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Original dimensions", "720p", "1080p", "4K (2160p)"),
        )
        binding.spClipLength.setSelection(2)
        binding.spClipLength.onItemSelectedListener = simpleListener { updateSummary() }

        binding.spLabelMode.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Continuous numbering (Part 1, Part 2…)", "Same text on every clip", "Custom text per range"),
        )
        binding.spLabelPosition.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Above frame (clean top bar)", "Top inside frame", "Bottom inside frame"),
        )
        binding.spLabelMode.onItemSelectedListener = simpleListener { updateLabelPreview() }

        binding.spPlatform.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            StudioCatalog.PLATFORM_TARGETS.map { if (it.key == "original") it.name else "${it.platform}: ${it.name} (${it.width}×${it.height})" },
        )
        binding.spPlatform.onItemSelectedListener = simpleListener { updatePlatformNote() }

        binding.cbAddText.setOnCheckedChangeListener { _, checked ->
            binding.llAddTextFields.visibility = if (checked) View.VISIBLE else View.GONE
            if (checked) binding.rbExact.isChecked = true
            updateLabelPreview()
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateSummary()
                updateLabelPreview()
                updatePlatformNote()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        }
        binding.etSplitFrom.addTextChangedListener(watcher)
        binding.etSplitTo.addTextChangedListener(watcher)
        binding.etLabelText.addTextChangedListener(watcher)
        binding.etLabelStart.addTextChangedListener(watcher)

        binding.btnMarkStart.setOnClickListener { binding.etSplitFrom.setText(TimecodeFormatter.formatSec(currentPositionSec)) }
        binding.btnMarkEnd.setOnClickListener { binding.etSplitTo.setText(TimecodeFormatter.formatSec(currentPositionSec)) }
        binding.btnFullVideo.setOnClickListener {
            val m = selectedMedia ?: return@setOnClickListener
            binding.etSplitFrom.setText("00:00:00.000")
            binding.etSplitTo.setText(TimecodeFormatter.formatSec(m.durationMs / 1000.0))
        }
        binding.btnPreviewSplitStart.setOnClickListener { previewSplitWindow(fromStart = true) }
        binding.btnPreviewSplitEnd.setOnClickListener { previewSplitWindow(fromStart = false) }

        binding.btnAddRange.setOnClickListener {
            val dur = (selectedMedia?.durationMs ?: 60_000L) / 1000.0
            ranges.add(ClipRange(currentPositionSec, (currentPositionSec + 30.0).coerceAtMost(dur)))
            refreshRangesUi()
        }

        binding.btnRenderBatch.setOnClickListener { enqueueJob() }

        // Apply saved defaults
        viewLifecycleOwner.lifecycleScope.launch {
            val prefs = userPreferences.preferences.first()
            val intIdx = intervalValues.indexOf(prefs.intervalSec)
            if (intIdx >= 0) binding.spClipLength.setSelection(intIdx)
            val resIdx = resolutionValues.indexOf(prefs.resolution)
            if (resIdx >= 0) binding.spResolution.setSelection(resIdx)
            if (prefs.cutMode == "copy") binding.rbCopy.isChecked = true
        }

        refreshRangesUi()
        handler.post(tickRunnable)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                jobDao.observeAll().collect { jobs ->
                    binding.tvJobsHeader.text = "Review & download (${jobs.size})"
                    renderJobs(jobs)
                }
            }
        }
    }

    private fun previewSplitWindow(fromStart: Boolean) {
        val m = selectedMedia ?: return
        val p = player ?: return
        runCatching {
            val from = TimecodeFormatter.parseToSeconds(binding.etSplitFrom.text.toString())
            val to = TimecodeFormatter.parseToSeconds(binding.etSplitTo.text.toString()).coerceAtMost(m.durationMs / 1000.0)
            if (fromStart) {
                p.seekTo((from * 1000).toLong())
                stopAtSec = minOf(to, from + 10.0)
            } else {
                val start = maxOf(from, to - 10.0)
                p.seekTo((start * 1000).toLong())
                stopAtSec = to
            }
            p.play()
        }.onFailure { toast(it.message ?: "Check timeframe.") }
    }

    private fun importVideo(uri: Uri) {
        runCatching { requireContext().contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                binding.uploadProgressCard.visibility = View.VISIBLE
                binding.uploadProgressCard.update("Selected video", "Inspecting media…", 0L, 100L, 0L)
                val meta = mediaProbe.probe(uri)
                require(meta.durationSec > 0 && meta.width > 0) { "No readable video track found." }
                require(meta.durationSec <= ClipPlanner.MAX_SOURCE_SECONDS) { "Maximum video duration is 3 hours." }

                val entity = MediaAssetEntity(
                    id = UUID.randomUUID().toString(),
                    displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "clipper-video.mp4",
                    sourceUri = uri.toString(),
                    ext = ".mp4",
                    kind = "video",
                    mime = "video/mp4",
                    sizeBytes = meta.sizeBytes,
                    durationMs = (meta.durationSec * 1000).toLong(),
                    width = meta.width,
                    height = meta.height,
                    fps = meta.fps,
                    codec = meta.videoCodec,
                    audioCodec = meta.audioCodec,
                    hasAudio = meta.hasAudio,
                    colorTransfer = meta.colorTransfer,
                )
                mediaDao.upsert(entity)
                selectedMedia = entity
                player?.setMediaItem(MediaItem.fromUri(uri))
                player?.prepare()
                binding.tvSourceMeta.text = "${entity.displayName} · ${entity.width}×${entity.height} · ${entity.codec ?: "video"} · ${TimecodeFormatter.formatSec(meta.durationSec)}"
                binding.etSplitFrom.setText("00:00:00.000")
                binding.etSplitTo.setText(TimecodeFormatter.formatSec(meta.durationSec))
                ranges.clear()
                ranges.add(ClipRange(0.0, meta.durationSec.coerceAtMost(30.0)))
                refreshRangesUi()
                updateSummary()
            }.onFailure {
                toast(it.message ?: "Could not import video.")
            }
            binding.uploadProgressCard.visibility = View.GONE
        }
    }

    private fun importSrtFile(uri: Uri) {
        runCatching {
            val content = requireContext().contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            require(content.length <= 2_000_000) { "SRT file must be under 2 MB." }
            SrtParser.parseSrt(content)
            binding.etSrt.setText(content)
            toast("SRT imported.")
        }.onFailure { toast(it.message ?: "Invalid SRT file.") }
    }

    private fun refreshRangesUi() {
        val box = binding.llRangesContainer
        box.removeAllViews()
        ranges.forEachIndexed { i, r ->
            val row = TextView(requireContext()).apply {
                text = "#${i + 1}  ${TimecodeFormatter.formatSec(r.startSec)} → ${TimecodeFormatter.formatSec(r.endSec)}  (tap to remove)"
                setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                setPadding(20, 16, 20, 16)
                setBackgroundResource(R.drawable.bg_card)
                setOnClickListener {
                    if (ranges.size > 1) {
                        ranges.removeAt(i)
                        refreshRangesUi()
                    }
                }
            }
            box.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 })
        }
    }

    private fun updateLabelPreview() {
        val mode = labelModes.getOrElse(binding.spLabelMode.selectedItemPosition) { "series" }
        val text = binding.etLabelText.text?.toString().orEmpty()
        val explicitStart = binding.etLabelStart.text?.toString()?.toIntOrNull()
        val preview = LabelSeries.buildPreview(text, mode, 3, explicitStart).filter { it.isNotBlank() }.joinToString(" · ")
        binding.tvLabelPreview.text = "Preview: ${preview.ifBlank { "Enter text above" }}"
    }

    private fun updatePlatformNote() {
        val pos = binding.spPlatform.selectedItemPosition.coerceAtLeast(0)
        val target = StudioCatalog.PLATFORM_TARGETS[pos]
        if (target.frameId != "original") binding.rbExact.isChecked = true
        val estSec = if (workflow == "batch") intervalValues[binding.spClipLength.selectedItemPosition] else 30
        val warn = if (target.key != "original" && estSec > target.maxRecommendedSec) {
            "\n⚠ Clip length (${estSec}s) exceeds ${target.name}'s recommended ${target.maxRecommendedSec}s target."
        } else ""
        binding.tvPlatformNote.text = target.note + warn
    }

    private fun updateSummary() {
        val m = selectedMedia ?: return
        runCatching {
            val from = TimecodeFormatter.parseToSeconds(binding.etSplitFrom.text.toString())
            val to = TimecodeFormatter.parseToSeconds(binding.etSplitTo.text.toString())
            val len = intervalValues[binding.spClipLength.selectedItemPosition]
            val clips = ClipPlanner.planWindowedClips(m.durationMs / 1000.0, from, to, len.toDouble())
            binding.tvSplitSummary.text = "Window ${TimecodeFormatter.formatSec(to - from)} → ${clips.size} clip(s) of ${len / 60.0} min"
        }.onFailure {
            binding.tvSplitSummary.text = it.message ?: "Check timeframe"
        }
    }

    private fun enqueueJob() {
        val m = selectedMedia ?: run { toast("Import a video first."); return }
        val srt = binding.etSrt.text?.toString().orEmpty()
        runCatching {
            SrtParser.parseSrt(srt)
            val durSec = m.durationMs / 1000.0
            val intervalSec = intervalValues[binding.spClipLength.selectedItemPosition]
            val resolution = resolutionValues[binding.spResolution.selectedItemPosition]
            val from = if (workflow == "batch") TimecodeFormatter.parseToSeconds(binding.etSplitFrom.text.toString()) else 0.0
            val to = if (workflow == "batch") TimecodeFormatter.parseToSeconds(binding.etSplitTo.text.toString()) else durSec
            val clips = if (workflow == "batch") {
                ClipPlanner.planWindowedClips(durSec, from, to, intervalSec.toDouble())
            } else {
                ClipPlanner.planRanges(durSec, ranges, merge = workflow == "merge")
            }
            val platform = StudioCatalog.PLATFORM_TARGETS[binding.spPlatform.selectedItemPosition]
            val addText = binding.cbAddText.isChecked
            val mode = if (addText || platform.frameId != "original" || resolution != "original" || binding.rbExact.isChecked) "exact" else "copy"
            val clipsArr = JSONArray().apply {
                clips.forEach { c ->
                    put(JSONObject().put("part", c.part).put("startSec", c.startSec).put("endSec", c.endSec).put("durationSec", c.durationSec).put("headerLabel", c.headerLabel))
                }
            }
            val job = BatchJobEntity(
                id = UUID.randomUUID().toString(),
                mediaId = m.id,
                name = m.displayName,
                workflow = workflow,
                status = "queued",
                intervalSec = intervalSec,
                splitFromMs = (from * 1000).toLong(),
                splitToMs = (to * 1000).toLong(),
                resolution = resolution,
                frameId = platform.frameId,
                frameFit = if (binding.rbFitCover.isChecked) "cover" else "contain",
                platformKey = platform.key,
                platformLabel = if (platform.key == "original") "" else platform.name,
                mode = mode,
                labelText = if (addText) binding.etLabelText.text?.toString().orEmpty() else "",
                labelMode = labelModes.getOrElse(binding.spLabelMode.selectedItemPosition) { "series" },
                labelPosition = labelPositions.getOrElse(binding.spLabelPosition.selectedItemPosition) { "above" },
                labelStart = binding.etLabelStart.text?.toString()?.toIntOrNull(),
                srtText = if (mode == "copy") "" else srt,
                clipsJson = clipsArr.toString(),
            )
            viewLifecycleOwner.lifecycleScope.launch {
                jobDao.upsert(job)
                WorkManager.getInstance(requireContext()).enqueue(
                    OneTimeWorkRequestBuilder<BatchClipWorker>()
                        .setInputData(workDataOf("job_id" to job.id))
                        .build(),
                )
                toast("Queued ${clips.size} clip(s) for rendering.")
            }
        }.onFailure { toast(it.message ?: "Invalid batch settings.") }
    }

    private fun renderJobs(jobs: List<BatchJobEntity>) {
        val box = binding.llJobsContainer
        box.removeAllViews()
        jobs.take(10).forEach { j ->
            val card = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 20, 24, 20)
                setBackgroundResource(R.drawable.bg_card)
                addView(TextView(context).apply {
                    text = "${j.name} · ${j.status.uppercase()} (${(j.progress * 100).toInt()}%)"
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                    textSize = 13f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                addView(TextView(context).apply {
                    text = "${j.workflow} · ${j.platformLabel.ifBlank { j.frameId }} · ${j.message.ifBlank { j.mode }}"
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_secondary))
                    textSize = 11f
                })
                val outputs = runCatching { JSONArray(j.outputsJson) }.getOrNull()
                val actionRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 8, 0, 0)
                }
                if (outputs != null && outputs.length() > 0) {
                    val btnReview = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        text = "Review (${outputs.length()})"
                        setOnClickListener {
                            val dlg = ReviewClipDialogFragment.newInstance(j.outputsJson)
                            dlg.onDismissedAfterReview = { adManager.showInterstitialIfAllowed(requireActivity()) }
                            dlg.show(parentFragmentManager, "review_clip")
                        }
                    }
                    actionRow.addView(btnReview)
                }
                if (j.status != "running") {
                    val btnDiscard = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        text = "Discard"
                        setOnClickListener {
                            viewLifecycleOwner.lifecycleScope.launch {
                                File(requireContext().cacheDir, "clipper-previews/${j.id}").deleteRecursively()
                                jobDao.deleteById(j.id)
                            }
                        }
                    }
                    actionRow.addView(btnDiscard)
                }
                addView(actionRow)
            }
            box.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 })
        }
    }

    private fun simpleListener(onChange: () -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = onChange()
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }

    private fun toast(msg: String) = Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()

    override fun onDestroyView() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        _binding = null
        super.onDestroyView()
    }
}

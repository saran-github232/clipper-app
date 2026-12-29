package com.genzlabs.clipperstudio.ui.batch

import android.content.Intent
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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    private var importJob: Job? = null
    private var currentPositionSec = 0.0
    private var stopAtSec: Double? = null
    private var workflow = "batch"
    private var lastJobsRenderKey: String = ""
    private var tickerRunning = false
    private val ranges = mutableListOf(ClipRange(0.0, 30.0))

    private val intervalValues = listOf(60, 90, 120, 150, 180)
    private val resolutionValues = listOf("original", "720", "1080", "2160")
    private val labelModes = listOf("series", "fixed", "custom")
    private val labelPositions = listOf("above", "top", "bottom")

    // SAF OpenDocument grants real persistable read permissions across restarts & WorkManager (no broad storage permission).
    private val documentVideoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importVideo(uri)
    }

    private val fallbackMediaPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) importVideo(uri)
    }

    private val srtPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importSrtFile(uri)
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            val p = player
            val b = _binding
            if (p == null || b == null || !isResumed) {
                tickerRunning = false
                return
            }
            val dur = (selectedMedia?.durationMs ?: 0L).coerceAtLeast(p.duration.coerceAtLeast(0L)) / 1000.0
            currentPositionSec = (p.currentPosition / 1000.0).coerceAtLeast(0.0)
            val limit = stopAtSec
            if (limit != null && currentPositionSec >= limit && p.isPlaying) {
                p.pause()
                stopAtSec = null
            }
            if (dur > 0.0) {
                b.scrubber.updateState(dur, currentPositionSec, p.isPlaying)
            }
            if (p.isPlaying) {
                handler.postDelayed(this, 250L)
            } else {
                tickerRunning = false
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentBatchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setupPlayer()

        binding.btnDismissError.setOnClickListener {
            binding.cardImportError.visibility = View.GONE
        }
        binding.uploadProgressCard.onCancel = {
            importJob?.cancel()
            importJob = null
            _binding?.uploadProgressCard?.visibility = View.GONE
            showError("Import cancelled.")
        }

        binding.btnImportFootage.setOnClickListener {
            binding.cardImportError.visibility = View.GONE
            val launched = runCatching {
                documentVideoPicker.launch(arrayOf("video/*"))
            }.isSuccess
            if (!launched) {
                runCatching {
                    fallbackMediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }.onFailure {
                    showError("No video picker app found on this device.")
                }
            }
        }
        binding.btnImportSrt.setOnClickListener {
            runCatching {
                srtPicker.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream"))
            }.onFailure {
                showError("Unable to open file picker for SRT subtitles.")
            }
        }

        binding.scrubber.onSeek = { sec ->
            stopAtSec = null
            player?.seekTo((sec * 1000).toLong().coerceAtLeast(0L))
            currentPositionSec = sec
        }
        binding.scrubber.onTogglePlay = {
            stopAtSec = null
            val m = selectedMedia
            val p = player
            if (m == null || p == null) {
                toast("Import a video first.")
            } else if (p.isPlaying) {
                p.pause()
            } else {
                if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) {
                    if (p.mediaItemCount == 0) {
                        val playUri = m.localPath?.takeIf { File(it).exists() }?.let { Uri.fromFile(File(it)) } ?: Uri.parse(m.sourceUri)
                        p.setMediaItem(MediaItem.fromUri(playUri))
                    }
                    p.prepare()
                    if (p.playbackState == Player.STATE_ENDED) p.seekTo(0L)
                }
                p.play()
                startTicker()
            }
        }

        binding.toggleWorkflow.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || _binding == null) return@addOnButtonCheckedListener
            workflow = when (checkedId) {
                R.id.btnModeRanges -> "ranges"
                R.id.btnModeMerge -> "merge"
                else -> "batch"
            }
            binding.cardAutoSplit.visibility = if (workflow == "batch") View.VISIBLE else View.GONE
            binding.cardRanges.visibility = if (workflow == "batch") View.GONE else View.VISIBLE
            binding.tvRangesTitle.text = if (workflow == "merge") "Merge in this order (≤ 3 min each)" else "Keep these time ranges"
            if (workflow == "merge" && !binding.rbExact.isChecked) binding.rbExact.isChecked = true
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
            if (checked && !binding.rbExact.isChecked) binding.rbExact.isChecked = true
            updateLabelPreview()
        }

        val splitWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (_binding != null) updateSummary()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        }
        val labelWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (_binding != null) updateLabelPreview()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        }
        binding.etSplitFrom.addTextChangedListener(splitWatcher)
        binding.etSplitTo.addTextChangedListener(splitWatcher)
        binding.etLabelText.addTextChangedListener(labelWatcher)
        binding.etLabelStart.addTextChangedListener(labelWatcher)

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

        // Apply saved defaults safely
        viewLifecycleOwner.lifecycleScope.launch {
            val prefs = runCatching { userPreferences.preferences.first() }.getOrNull() ?: return@launch
            val b = _binding ?: return@launch
            val intIdx = intervalValues.indexOf(prefs.intervalSec)
            if (intIdx >= 0) b.spClipLength.setSelection(intIdx)
            val resIdx = resolutionValues.indexOf(prefs.resolution)
            if (resIdx >= 0) b.spResolution.setSelection(resIdx)
            if (prefs.cutMode == "copy") b.rbCopy.isChecked = true
        }

        // Restore most recently imported media metadata if still readable (without auto-crashing if expired)
        if (selectedMedia == null) {
            viewLifecycleOwner.lifecycleScope.launch {
                val latest = runCatching { mediaDao.observeAll().first().firstOrNull { it.kind == "video" } }.getOrNull()
                if (latest != null && _binding != null && isAdded) {
                    val hasLocal = latest.localPath?.let { File(it).exists() } == true
                    val uri = if (hasLocal) Uri.fromFile(File(latest.localPath!!)) else Uri.parse(latest.sourceUri)
                    val stillReadable = withContext(Dispatchers.IO) {
                        hasLocal || runCatching {
                            requireContext().contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
                        }.getOrDefault(false)
                    }
                    if (stillReadable && selectedMedia == null && _binding != null && isAdded) {
                        bindLoadedMedia(latest, uri, autoPlay = false)
                    }
                }
            }
        }

        refreshRangesUi()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                jobDao.observeAll()
                    .distinctUntilChanged()
                    .collect { jobs ->
                        val b = _binding ?: return@collect
                        b.tvJobsHeader.text = "Review & download (${jobs.size})"
                        val renderKey = jobs.take(10).joinToString("|") {
                            "${it.id}:${it.status}:${(it.progress * 100).toInt()}:${it.outputsJson.length}:${it.message}"
                        }
                        if (renderKey != lastJobsRenderKey) {
                            lastJobsRenderKey = renderKey
                            renderJobs(jobs)
                        }
                    }
            }
        }
    }

    private fun setupPlayer() {
        runCatching {
            player = ExoPlayer.Builder(requireContext()).build().also { exo ->
                binding.playerView.player = exo
                exo.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        val b = _binding ?: return
                        val dur = (selectedMedia?.durationMs ?: 0L).coerceAtLeast(exo.duration.coerceAtLeast(0L)) / 1000.0
                        currentPositionSec = (exo.currentPosition / 1000.0).coerceAtLeast(0.0)
                        b.scrubber.updateState(dur, currentPositionSec, isPlaying)
                        if (isPlaying) startTicker()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        val b = _binding ?: return
                        val detail = error.cause?.message ?: error.errorCodeName
                        b.tvSourceMeta.text = "Preview unavailable ($detail). You can still try rendering."
                        showError("Video preview error: $detail")
                    }
                })
            }
        }.onFailure {
            showError("Video player failed to initialize: ${it.message ?: "unknown error"}")
        }
    }

    private fun startTicker() {
        if (!tickerRunning && isResumed && _binding != null) {
            tickerRunning = true
            handler.post(tickRunnable)
        }
    }

    private fun stopTicker() {
        tickerRunning = false
        handler.removeCallbacks(tickRunnable)
    }

    private fun previewSplitWindow(fromStart: Boolean) {
        val m = selectedMedia ?: run { toast("Import a video first."); return }
        val p = player ?: return
        runCatching {
            val from = TimecodeFormatter.parseToSeconds(binding.etSplitFrom.text.toString())
            val to = TimecodeFormatter.parseToSeconds(binding.etSplitTo.text.toString()).coerceAtMost(m.durationMs / 1000.0)
            if (fromStart) {
                p.seekTo((from * 1000).toLong().coerceAtLeast(0L))
                stopAtSec = minOf(to, from + 10.0)
            } else {
                val start = maxOf(from, to - 10.0)
                p.seekTo((start * 1000).toLong().coerceAtLeast(0L))
                stopAtSec = to
            }
            p.play()
            startTicker()
        }.onFailure { toast(it.message ?: "Check timeframe.") }
    }

    private fun importVideo(uri: Uri) {
        importJob?.cancel()
        val appCtx = requireContext().applicationContext
        runCatching {
            appCtx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        importJob = viewLifecycleOwner.lifecycleScope.launch {
            val b0 = _binding ?: return@launch
            b0.cardImportError.visibility = View.GONE
            b0.btnImportFootage.isEnabled = false
            b0.uploadProgressCard.visibility = View.VISIBLE
            b0.uploadProgressCard.update("Selected video", "Inspecting file info…", 0L, 100L, 0L)

            try {
                val info = mediaProbe.resolveDisplayInfo(uri)
                _binding?.uploadProgressCard?.update(info.displayName, "Reading video tracks…", 20L, 100L, 0L)

                var activeUri = uri
                var localFallbackFile: File? = null
                var meta = runCatching { mediaProbe.probe(uri, info.sizeBytes) }.getOrNull()

                // Fallback: if direct content:// FD probing fails or reports empty tracks on Vivo/cloud providers, copy locally and re-probe.
                if (meta == null || meta.durationSec <= 0.0 || meta.width <= 0) {
                    _binding?.uploadProgressCard?.update(info.displayName, "Caching locally for compatibility…", 0L, info.sizeBytes.coerceAtLeast(1L), 0L)
                    localFallbackFile = mediaProbe.copyToCache(
                        uri = uri,
                        displayName = info.displayName,
                        expectedSize = info.sizeBytes,
                    ) { copied, total, speed ->
                        handler.post {
                            _binding?.uploadProgressCard?.update(
                                info.displayName,
                                "Preparing local copy…",
                                copied,
                                if (total > 0L) total else copied,
                                speed,
                            )
                        }
                    }
                    activeUri = Uri.fromFile(localFallbackFile)
                    meta = mediaProbe.probe(activeUri, localFallbackFile.length())
                }

                if (meta.durationSec <= 0.0 || meta.width <= 0) {
                    localFallbackFile?.delete()
                    error("No readable video track found in \"${info.displayName}\". Try a standard MP4 (H.264/HEVC) file.")
                }
                if (meta.durationSec > ClipPlanner.MAX_SOURCE_SECONDS) {
                    localFallbackFile?.delete()
                    error("Maximum video duration is 3 hours (this video is ${TimecodeFormatter.formatShort(meta.durationSec)}).")
                }

                val entity = MediaAssetEntity(
                    id = UUID.randomUUID().toString(),
                    displayName = info.displayName,
                    sourceUri = uri.toString(),
                    localPath = localFallbackFile?.absolutePath,
                    ext = "." + info.displayName.substringAfterLast('.', "mp4").lowercase().take(5),
                    kind = "video",
                    mime = "video/mp4",
                    sizeBytes = meta.sizeBytes.coerceAtLeast(info.sizeBytes),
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
                if (_binding != null && isAdded) {
                    bindLoadedMedia(entity, activeUri, autoPlay = false)
                    toast("Imported ${entity.displayName}")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (_binding != null && isAdded) {
                    val msg = t.message?.takeIf { it.isNotBlank() } ?: "Could not import this video."
                    showError("Import failed: $msg")
                }
            } finally {
                _binding?.uploadProgressCard?.visibility = View.GONE
                _binding?.btnImportFootage?.isEnabled = true
            }
        }
    }

    private fun bindLoadedMedia(entity: MediaAssetEntity, playbackUri: Uri, autoPlay: Boolean) {
        val b = _binding ?: return
        selectedMedia = entity
        currentPositionSec = 0.0
        stopAtSec = null
        val durSec = (entity.durationMs / 1000.0).coerceAtLeast(0.1)
        runCatching {
            player?.apply {
                setMediaItem(MediaItem.fromUri(playbackUri))
                prepare()
                if (autoPlay) play()
            }
        }.onFailure {
            showError("Could not load preview player: ${it.message ?: "unsupported format"}")
        }
        val sizeStr = if (entity.sizeBytes > 0L) " · ${TimecodeFormatter.formatBytes(entity.sizeBytes)}" else ""
        b.tvSourceMeta.text = "${entity.displayName} · ${entity.width}×${entity.height} · ${entity.codec ?: "video"}$sizeStr · ${TimecodeFormatter.formatSec(durSec)}"
        b.etSplitFrom.setText("00:00:00.000")
        b.etSplitTo.setText(TimecodeFormatter.formatSec(durSec))
        b.scrubber.updateState(durSec, 0.0, false)
        ranges.clear()
        ranges.add(ClipRange(0.0, durSec.coerceAtMost(30.0)))
        refreshRangesUi()
        updateSummary()
        updatePlatformNote()
    }

    private fun showError(message: String) {
        val b = _binding ?: return
        b.tvImportError.text = message
        b.cardImportError.visibility = View.VISIBLE
    }

    private fun importSrtFile(uri: Uri) {
        val appCtx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val content = withContext(Dispatchers.IO) {
                    appCtx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                }
                require(content.length <= 2_000_000) { "SRT file must be under 2 MB." }
                SrtParser.parseSrt(content)
                _binding?.etSrt?.setText(content)
                if (isAdded) toast("SRT imported.")
            }.onFailure {
                if (isAdded) showError("SRT import failed: ${it.message ?: "Invalid SRT file."}")
            }
        }
    }

    private fun refreshRangesUi() {
        val b = _binding ?: return
        val box = b.llRangesContainer
        box.removeAllViews()
        ranges.forEachIndexed { i, r ->
            val row = TextView(requireContext()).apply {
                text = "#${i + 1}  ${TimecodeFormatter.formatSec(r.startSec)} → ${TimecodeFormatter.formatSec(r.endSec)}  (tap to remove)"
                setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                setPadding(20, 16, 20, 16)
                setBackgroundResource(R.drawable.bg_card)
                setOnClickListener {
                    if (ranges.size > 1 && i < ranges.size) {
                        ranges.removeAt(i)
                        refreshRangesUi()
                    }
                }
            }
            box.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 })
        }
    }

    private fun updateLabelPreview() {
        val b = _binding ?: return
        val mode = labelModes.getOrElse(b.spLabelMode.selectedItemPosition) { "series" }
        val text = b.etLabelText.text?.toString().orEmpty()
        val explicitStart = b.etLabelStart.text?.toString()?.toIntOrNull()
        val preview = LabelSeries.buildPreview(text, mode, 3, explicitStart).filter { it.isNotBlank() }.joinToString(" · ")
        b.tvLabelPreview.text = "Preview: ${preview.ifBlank { "Enter text above" }}"
    }

    private fun updatePlatformNote() {
        val b = _binding ?: return
        val pos = b.spPlatform.selectedItemPosition.coerceIn(0, StudioCatalog.PLATFORM_TARGETS.lastIndex)
        val target = StudioCatalog.PLATFORM_TARGETS[pos]
        if (target.frameId != "original" && !b.rbExact.isChecked) b.rbExact.isChecked = true
        val intIdx = b.spClipLength.selectedItemPosition.coerceIn(0, intervalValues.lastIndex)
        val estSec = if (workflow == "batch") intervalValues[intIdx] else 30
        val warn = if (target.key != "original" && estSec > target.maxRecommendedSec) {
            "\n⚠ Clip length (${estSec}s) exceeds ${target.name}'s recommended ${target.maxRecommendedSec}s target."
        } else ""
        b.tvPlatformNote.text = target.note + warn
    }

    private fun updateSummary() {
        val b = _binding ?: return
        val m = selectedMedia ?: return
        runCatching {
            val from = TimecodeFormatter.parseToSeconds(b.etSplitFrom.text.toString())
            val to = TimecodeFormatter.parseToSeconds(b.etSplitTo.text.toString())
            val len = intervalValues[b.spClipLength.selectedItemPosition.coerceIn(0, intervalValues.lastIndex)]
            val clips = ClipPlanner.planWindowedClips(m.durationMs / 1000.0, from, to, len.toDouble())
            b.tvSplitSummary.text = "Window ${TimecodeFormatter.formatSec(to - from)} → ${clips.size} clip(s) of ${len / 60.0} min"
        }.onFailure {
            b.tvSplitSummary.text = it.message ?: "Check timeframe"
        }
    }

    private fun enqueueJob() {
        val b = _binding ?: return
        val m = selectedMedia ?: run { showError("Import a video first before rendering."); return }
        val srt = b.etSrt.text?.toString().orEmpty()
        runCatching {
            SrtParser.parseSrt(srt)
            val durSec = m.durationMs / 1000.0
            val intervalSec = intervalValues[b.spClipLength.selectedItemPosition.coerceIn(0, intervalValues.lastIndex)]
            val resolution = resolutionValues[b.spResolution.selectedItemPosition.coerceIn(0, resolutionValues.lastIndex)]
            val from = if (workflow == "batch") TimecodeFormatter.parseToSeconds(b.etSplitFrom.text.toString()) else 0.0
            val to = if (workflow == "batch") TimecodeFormatter.parseToSeconds(b.etSplitTo.text.toString()) else durSec
            val clips = if (workflow == "batch") {
                ClipPlanner.planWindowedClips(durSec, from, to, intervalSec.toDouble())
            } else {
                ClipPlanner.planRanges(durSec, ranges, merge = workflow == "merge")
            }
            val platform = StudioCatalog.PLATFORM_TARGETS[b.spPlatform.selectedItemPosition.coerceIn(0, StudioCatalog.PLATFORM_TARGETS.lastIndex)]
            val addText = b.cbAddText.isChecked
            val mode = if (addText || platform.frameId != "original" || resolution != "original" || b.rbExact.isChecked) "exact" else "copy"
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
                frameFit = if (b.rbFitCover.isChecked) "cover" else "contain",
                platformKey = platform.key,
                platformLabel = if (platform.key == "original") "" else platform.name,
                mode = mode,
                labelText = if (addText) b.etLabelText.text?.toString().orEmpty() else "",
                labelMode = labelModes.getOrElse(b.spLabelMode.selectedItemPosition) { "series" },
                labelPosition = labelPositions.getOrElse(b.spLabelPosition.selectedItemPosition) { "above" },
                labelStart = b.etLabelStart.text?.toString()?.toIntOrNull(),
                srtText = if (mode == "copy") "" else srt,
                clipsJson = clipsArr.toString(),
            )
            b.btnRenderBatch.isEnabled = false
            val appCtx = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                runCatching {
                    jobDao.upsert(job)
                    WorkManager.getInstance(appCtx).enqueue(
                        OneTimeWorkRequestBuilder<BatchClipWorker>()
                            .setInputData(workDataOf("job_id" to job.id))
                            .build(),
                    )
                    if (isAdded) toast("Queued ${clips.size} clip(s) for rendering.")
                }.onFailure {
                    if (isAdded) showError("Failed to queue render job: ${it.message ?: "unknown error"}")
                }
                _binding?.btnRenderBatch?.isEnabled = true
            }
        }.onFailure {
            showError(it.message ?: "Invalid batch settings.")
        }
    }

    private fun renderJobs(jobs: List<BatchJobEntity>) {
        val b = _binding ?: return
        val box = b.llJobsContainer
        box.removeAllViews()
        val ctx = context ?: return
        jobs.take(10).forEach { j ->
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 20, 24, 20)
                setBackgroundResource(R.drawable.bg_card)
                addView(
                    TextView(ctx).apply {
                        text = "${j.name} · ${j.status.uppercase()} (${(j.progress * 100).toInt()}%)"
                        setTextColor(ContextCompat.getColor(ctx, if (j.status == "failed") R.color.cs_danger else R.color.cs_text_primary))
                        textSize = 13f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    },
                )
                addView(
                    TextView(ctx).apply {
                        text = "${j.workflow} · ${j.platformLabel.ifBlank { j.frameId }} · ${j.message.ifBlank { j.mode }}"
                        setTextColor(ContextCompat.getColor(ctx, R.color.cs_text_secondary))
                        textSize = 11f
                    },
                )
                val outputs = runCatching { JSONArray(j.outputsJson) }.getOrNull()
                val actionRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 8, 0, 0)
                }
                if (outputs != null && outputs.length() > 0) {
                    val btnReview = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        text = "Review (${outputs.length()})"
                        setOnClickListener {
                            if (!isAdded || parentFragmentManager.isStateSaved) return@setOnClickListener
                            runCatching {
                                val dlg = ReviewClipDialogFragment.newInstance(j.outputsJson)
                                dlg.onDismissedAfterReview = {
                                    activity?.let { act -> adManager.showInterstitialIfAllowed(act) }
                                }
                                dlg.show(parentFragmentManager, "review_clip")
                            }.onFailure {
                                showError("Unable to open clip review: ${it.message ?: "unknown error"}")
                            }
                        }
                    }
                    actionRow.addView(btnReview)
                }
                if (j.status != "running") {
                    val btnDiscard = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        text = "Discard"
                        setOnClickListener {
                            isEnabled = false
                            val cacheDir = ctx.cacheDir
                            viewLifecycleOwner.lifecycleScope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching { File(cacheDir, "clipper-previews/${j.id}").deleteRecursively() }
                                }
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
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            if (_binding != null) onChange()
        }
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onPause() {
        stopTicker()
        runCatching { player?.pause() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (player?.isPlaying == true) startTicker()
    }

    override fun onDestroyView() {
        importJob?.cancel()
        importJob = null
        stopTicker()
        runCatching { player?.release() }
        player = null
        lastJobsRenderKey = ""
        _binding = null
        super.onDestroyView()
    }
}

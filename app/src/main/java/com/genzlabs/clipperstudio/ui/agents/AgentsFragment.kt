package com.genzlabs.clipperstudio.ui.agents

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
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
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.data.db.dao.PipelineDao
import com.genzlabs.clipperstudio.data.db.entity.AgentPipelineEntity
import com.genzlabs.clipperstudio.databinding.FragmentAgentsBinding
import com.genzlabs.clipperstudio.domain.logic.ClipPlanner
import com.genzlabs.clipperstudio.domain.logic.QaGatekeeper
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.media.Media3Engine
import com.genzlabs.clipperstudio.media.MediaProbe
import com.genzlabs.clipperstudio.media.OverlayRenderer
import com.genzlabs.clipperstudio.security.AuditLogger
import com.genzlabs.clipperstudio.ui.common.TimecodeFormatter
import com.genzlabs.clipperstudio.ui.review.ReviewClipDialogFragment
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class AgentsFragment : Fragment() {
    private var _binding: FragmentAgentsBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var mediaProbe: MediaProbe
    @Inject lateinit var media3Engine: Media3Engine
    @Inject lateinit var overlayRenderer: OverlayRenderer
    @Inject lateinit var pipelineDao: PipelineDao
    @Inject lateinit var auditLogger: AuditLogger

    private var pickedUri: Uri? = null
    private var pickedName: String = "video.mp4"
    private val clipLengths = listOf(60, 90, 120, 150, 180)
    private val remainderModes = listOf("keep", "merge_prev", "drop")

    private val documentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onVideoPicked(uri)
    }

    private val fallbackPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onVideoPicked(uri)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAgentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.spVideoType.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, StudioCatalog.VIDEO_TYPES)
        binding.spAgentClipLength.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, clipLengths.map { "${it / 60.0} min ($it s)" })
        binding.spAgentClipLength.setSelection(2)
        binding.spRemainderMode.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, listOf("Remainder: Keep short final part", "Remainder: Merge into previous", "Remainder: Drop (< 15s)"))

        binding.btnPickPipelineVideo.setOnClickListener {
            val ok = runCatching { documentPicker.launch(arrayOf("video/*")) }.isSuccess
            if (!ok) {
                runCatching { fallbackPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
                    .onFailure { toast("No video picker found.") }
            }
        }

        binding.btnRunQaPipeline.setOnClickListener { runQaAnalysis() }
        binding.btnRenderPart1.setOnClickListener { renderPart1Preview() }

        binding.btnExportAuditCsv.setOnClickListener {
            binding.btnExportAuditCsv.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                runCatching {
                    val csv = auditLogger.exportCsv()
                    val ctx = requireContext()
                    val shareUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", csv)
                    startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/csv"
                                putExtra(Intent.EXTRA_STREAM, shareUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            },
                            "Export Audit Log CSV",
                        ),
                    )
                }.onFailure {
                    if (isAdded) toast("CSV export failed: ${it.message ?: "unknown error"}")
                }
                _binding?.btnExportAuditCsv?.isEnabled = true
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                pipelineDao.observeAll().distinctUntilChanged().collect { list ->
                    val b = _binding ?: return@collect
                    val ctx = context ?: return@collect
                    b.llPipelinesHistory.removeAllViews()
                    list.take(8).forEach { p ->
                        b.llPipelinesHistory.addView(
                            TextView(ctx).apply {
                                text = "${p.name} (${p.videoType})\n${p.status.uppercase()} · ${p.analysisSummary} · DryRun=${p.dryRun}"
                                setPadding(24, 20, 24, 20)
                                setTextColor(ContextCompat.getColor(ctx, R.color.cs_text_primary))
                                setBackgroundResource(R.drawable.bg_card)
                            }.apply {
                                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 }
                            },
                        )
                    }
                }
            }
        }
    }

    private fun onVideoPicked(uri: Uri) {
        val appCtx = requireContext().applicationContext
        runCatching { appCtx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        pickedUri = uri
        viewLifecycleOwner.lifecycleScope.launch {
            val info = mediaProbe.resolveDisplayInfo(uri)
            pickedName = info.displayName
            _binding?.btnPickPipelineVideo?.text = "Selected: ${info.displayName}"
        }
    }

    private fun runQaAnalysis() {
        val uri = pickedUri ?: run { toast("Pick a video first."); return }
        val b = _binding ?: return
        val lenSec = clipLengths[b.spAgentClipLength.selectedItemPosition.coerceIn(0, clipLengths.lastIndex)]
        val remMode = remainderModes[b.spRemainderMode.selectedItemPosition.coerceIn(0, remainderModes.lastIndex)]
        val vType = StudioCatalog.VIDEO_TYPES[b.spVideoType.selectedItemPosition.coerceIn(0, StudioCatalog.VIDEO_TYPES.lastIndex)]
        val fromRaw = b.etAgentFrom.text.toString()
        val toRaw = b.etAgentTo.text?.toString()?.trim().orEmpty()
        val seriesTitle = b.etSeriesTitle.text?.toString().orEmpty()
        val dryRun = b.cbDryRun.isChecked

        b.btnRunQaPipeline.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val meta = mediaProbe.probe(uri)
                val fromSec = runCatching { TimecodeFormatter.parseToSeconds(fromRaw) }.getOrDefault(0.0)
                val toSec = if (toRaw.isEmpty()) meta.durationSec else TimecodeFormatter.parseToSeconds(toRaw)
                val parts = ClipPlanner.planWindowedClips(meta.durationSec.coerceAtLeast(15.0), fromSec, toSec.coerceAtLeast(fromSec + 1.0), lenSec.toDouble(), remainderMode = remMode)
                val qa = QaGatekeeper.evaluate(meta, aboveFrame = true, target = "reels")
                val lines = buildString {
                    appendLine("QA Score: ${qa.score} (${if (qa.ok) "ALL PASS" else "REVIEW NEEDED"})")
                    appendLine("Planned Parts: ${parts.size} (PART 1..PART ${parts.size} · $remMode)")
                    appendLine()
                    qa.gates.forEach { (id, g) ->
                        appendLine("${if (g.pass) "✓" else "✗"} $id ${g.name}: ${g.detail}")
                    }
                }
                _binding?.tvQaSummary?.text = lines.trim()

                pipelineDao.upsert(
                    AgentPipelineEntity(
                        id = UUID.randomUUID().toString(),
                        mediaId = uri.toString(),
                        name = pickedName,
                        fromMs = (fromSec * 1000).toLong(),
                        toMs = (toSec * 1000).toLong(),
                        clipLengthSec = lenSec,
                        remainderMode = remMode,
                        seriesTitle = seriesTitle,
                        dryRun = dryRun,
                        videoType = vType,
                        analysisSummary = "QA ${qa.score} · ${parts.size} parts",
                        status = if (qa.ok) "qa_passed" else "needs_review",
                    ),
                )
                runCatching { auditLogger.log("agents", "run_qa_pipeline", if (qa.ok) "pass" else "warn", "score=${qa.score} dryRun=$dryRun") }
            }.onFailure {
                if (isAdded) toast(it.message ?: "Analysis failed.")
            }
            _binding?.btnRunQaPipeline?.isEnabled = true
        }
    }

    private fun renderPart1Preview() {
        val uri = pickedUri ?: run { toast("Pick a video first."); return }
        val b = _binding ?: return
        val fromRaw = b.etAgentFrom.text.toString()
        val lenSec = clipLengths[b.spAgentClipLength.selectedItemPosition.coerceIn(0, clipLengths.lastIndex)].toDouble()
        val title = b.etSeriesTitle.text?.toString()?.trim().orEmpty()
        b.btnRenderPart1.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val meta = mediaProbe.probe(uri)
                val fromSec = runCatching { TimecodeFormatter.parseToSeconds(fromRaw) }.getOrDefault(0.0)
                val endSec = minOf(meta.durationSec, fromSec + lenSec)
                val badge = if (title.isNotBlank()) "PART 1 · $title" else "PART 1"
                val outFile = File(overlayRenderer.getPreviewDir("agents"), "PART-0001-${System.currentTimeMillis()}.mp4")
                media3Engine.exportClip(
                    sourceUri = uri,
                    outputFile = outFile,
                    startMs = (fromSec * 1000).toLong(),
                    endMs = (endSec * 1000).toLong(),
                    srcWidth = meta.width,
                    srcHeight = meta.height,
                    frameId = "9:16",
                    frameFit = "contain",
                    labelText = badge,
                    labelPosition = "above",
                )
                val arr = JSONArray().put(
                    JSONObject().put("name", outFile.name).put("path", outFile.absolutePath).put("label", badge).put("durationSec", endSec - fromSec),
                )
                if (isAdded && !parentFragmentManager.isStateSaved) {
                    ReviewClipDialogFragment.newInstance(arr.toString()).show(parentFragmentManager, "review_part1")
                }
                runCatching { auditLogger.log("agents", "render_part1", "completed", badge) }
            }.onFailure {
                if (isAdded) toast(it.message ?: "PART 1 render failed.")
            }
            _binding?.btnRenderPart1?.isEnabled = true
        }
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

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
    private val clipLengths = listOf(60, 90, 120, 150, 180)
    private val remainderModes = listOf("keep", "merge_prev", "drop")

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching { requireContext().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            pickedUri = uri
            binding.btnPickPipelineVideo.text = "Selected: ${uri.lastPathSegment?.substringAfterLast('/') ?: "video.mp4"}"
        }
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
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }

        binding.btnRunQaPipeline.setOnClickListener { runQaAnalysis() }
        binding.btnRenderPart1.setOnClickListener { renderPart1Preview() }

        binding.btnExportAuditCsv.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val csv = auditLogger.exportCsv()
                val shareUri = FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.fileprovider", csv)
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Export Audit Log CSV"))
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                pipelineDao.observeAll().collect { list ->
                    binding.llPipelinesHistory.removeAllViews()
                    list.take(8).forEach { p ->
                        binding.llPipelinesHistory.addView(TextView(requireContext()).apply {
                            text = "${p.name} (${p.videoType})\n${p.status.uppercase()} · ${p.analysisSummary} · DryRun=${p.dryRun}"
                            setPadding(24, 20, 24, 20)
                            setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                            setBackgroundResource(R.drawable.bg_card)
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 8 }
                        })
                    }
                }
            }
        }
    }

    private fun runQaAnalysis() {
        val uri = pickedUri ?: run { toast("Pick a video first."); return }
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val meta = mediaProbe.probe(uri)
                val fromSec = runCatching { TimecodeFormatter.parseToSeconds(binding.etAgentFrom.text.toString()) }.getOrDefault(0.0)
                val toRaw = binding.etAgentTo.text?.toString()?.trim().orEmpty()
                val toSec = if (toRaw.isEmpty()) meta.durationSec else TimecodeFormatter.parseToSeconds(toRaw)
                val lenSec = clipLengths[binding.spAgentClipLength.selectedItemPosition]
                val remMode = remainderModes[binding.spRemainderMode.selectedItemPosition]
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
                binding.tvQaSummary.text = lines.trim()

                pipelineDao.upsert(
                    AgentPipelineEntity(
                        id = UUID.randomUUID().toString(),
                        mediaId = uri.toString(),
                        name = uri.lastPathSegment?.substringAfterLast('/') ?: "video.mp4",
                        fromMs = (fromSec * 1000).toLong(),
                        toMs = (toSec * 1000).toLong(),
                        clipLengthSec = lenSec,
                        remainderMode = remMode,
                        seriesTitle = binding.etSeriesTitle.text?.toString().orEmpty(),
                        dryRun = binding.cbDryRun.isChecked,
                        videoType = StudioCatalog.VIDEO_TYPES[binding.spVideoType.selectedItemPosition],
                        analysisSummary = "QA ${qa.score} · ${parts.size} parts",
                        status = if (qa.ok) "qa_passed" else "needs_review",
                    ),
                )
                auditLogger.log("agents", "run_qa_pipeline", if (qa.ok) "pass" else "warn", "score=${qa.score} dryRun=${binding.cbDryRun.isChecked}")
            }.onFailure { toast(it.message ?: "Analysis failed.") }
        }
    }

    private fun renderPart1Preview() {
        val uri = pickedUri ?: run { toast("Pick a video first."); return }
        binding.btnRenderPart1.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val meta = mediaProbe.probe(uri)
                val fromSec = runCatching { TimecodeFormatter.parseToSeconds(binding.etAgentFrom.text.toString()) }.getOrDefault(0.0)
                val lenSec = clipLengths[binding.spAgentClipLength.selectedItemPosition].toDouble()
                val endSec = minOf(meta.durationSec, fromSec + lenSec)
                val title = binding.etSeriesTitle.text?.toString()?.trim().orEmpty()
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
                ReviewClipDialogFragment.newInstance(arr.toString()).show(parentFragmentManager, "review_part1")
                auditLogger.log("agents", "render_part1", "completed", badge)
            }.onFailure { toast(it.message ?: "PART 1 render failed.") }
            binding.btnRenderPart1.isEnabled = true
        }
    }

    private fun toast(msg: String) = Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

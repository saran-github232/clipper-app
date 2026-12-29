package com.genzlabs.clipperstudio.ui.agents

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.genzlabs.clipperstudio.data.db.dao.PipelineDao
import com.genzlabs.clipperstudio.data.db.entity.AgentPipelineEntity
import com.genzlabs.clipperstudio.databinding.FragmentAgentsBinding
import com.genzlabs.clipperstudio.domain.logic.ClipPlanner
import com.genzlabs.clipperstudio.domain.logic.QaGatekeeper
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.media.MediaProbe
import com.genzlabs.clipperstudio.security.AuditLogger
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class AgentsFragment : Fragment() {
    private var _binding: FragmentAgentsBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var mediaProbe: MediaProbe
    @Inject lateinit var pipelineDao: PipelineDao
    @Inject lateinit var auditLogger: AuditLogger

    private var pickedUri: Uri? = null

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            pickedUri = uri
            binding.btnPickPipelineVideo.text = "Selected: ${uri.lastPathSegment?.substringAfterLast('/') ?: "video.mp4"}"
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentAgentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.spVideoType.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            StudioCatalog.VIDEO_TYPES,
        )
        binding.btnPickPipelineVideo.setOnClickListener {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }

        binding.btnRunQaPipeline.setOnClickListener {
            val uri = pickedUri ?: run {
                Toast.makeText(requireContext(), "Pick a video first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewLifecycleOwner.lifecycleScope.launch {
                val meta = mediaProbe.probe(uri)
                val qa = QaGatekeeper.evaluate(meta, aboveFrame = true, target = "reels")
                val parts = ClipPlanner.planWindowedClips(meta.durationSec.coerceAtLeast(15.0), 0.0, meta.durationSec.coerceAtLeast(15.0), 120.0)
                val lines = buildString {
                    appendLine("QA Score: ${qa.score} (${if (qa.ok) "ALL PASS" else "REVIEW NEEDED"})")
                    appendLine("Planned Parts: ${parts.size} (PART 1..PART ${parts.size} above frame)")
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
                        fromMs = 0L,
                        toMs = (meta.durationSec * 1000).toLong(),
                        clipLengthSec = 120,
                        seriesTitle = binding.etSeriesTitle.text?.toString().orEmpty(),
                        dryRun = binding.cbDryRun.isChecked,
                        videoType = StudioCatalog.VIDEO_TYPES[binding.spVideoType.selectedItemPosition],
                        analysisSummary = "QA ${qa.score} · ${parts.size} parts",
                        status = if (qa.ok) "qa_passed" else "needs_review",
                    ),
                )
                auditLogger.log("agents", "run_qa_pipeline", if (qa.ok) "pass" else "warn", "score=${qa.score} dryRun=${binding.cbDryRun.isChecked}")
            }
        }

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
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

package com.genzlabs.clipperstudio.ui.queue

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.data.db.dao.JobDao
import com.genzlabs.clipperstudio.data.db.dao.PipelineDao
import com.genzlabs.clipperstudio.data.db.dao.ScriptProjectDao
import com.genzlabs.clipperstudio.data.db.dao.VoiceBatchDao
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Unified global Activity Queue BottomSheet aggregating all 4 studio pipelines:
 * Batch Clips, Voice Studio, Script-to-Video, and Agent QA Pipelines.
 */
@AndroidEntryPoint
class JobQueueBottomSheetFragment : BottomSheetDialogFragment() {
    @Inject lateinit var jobDao: JobDao
    @Inject lateinit var voiceBatchDao: VoiceBatchDao
    @Inject lateinit var scriptProjectDao: ScriptProjectDao
    @Inject lateinit var pipelineDao: PipelineDao

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val scroll = ScrollView(ctx).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.cs_bg_sidebar))
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 48)
        }
        scroll.addView(box)

        box.addView(
            TextView(ctx).apply {
                text = "Render & Activity Queue"
                textSize = 18f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
            },
        )

        fun addRow(heading: String, detail: String) {
            val c = context ?: return
            box.addView(
                TextView(c).apply {
                    text = "$heading\n$detail"
                    setPadding(24, 20, 24, 20)
                    setTextColor(ContextCompat.getColor(c, R.color.cs_text_primary))
                    setBackgroundResource(R.drawable.bg_card)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 14 }
                },
            )
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val jobs = runCatching { jobDao.observeAll().first() }.getOrDefault(emptyList())
            val voices = runCatching { voiceBatchDao.observeAll().first() }.getOrDefault(emptyList())
            val scripts = runCatching { scriptProjectDao.observeAll().first() }.getOrDefault(emptyList())
            val pipelines = runCatching { pipelineDao.observeAll().first() }.getOrDefault(emptyList())
            if (!isAdded || view == null) return@launch

            if (jobs.isEmpty() && voices.isEmpty() && scripts.isEmpty() && pipelines.isEmpty()) {
                context?.let { c ->
                    box.addView(
                        TextView(c).apply {
                            text = "No queued or completed jobs yet."
                            setPadding(0, 24, 0, 0)
                            setTextColor(ContextCompat.getColor(c, R.color.cs_text_secondary))
                        },
                    )
                }
                return@launch
            }
            jobs.take(8).forEach { j ->
                addRow("Batch · ${j.name}", "${j.status.uppercase()} · ${(j.progress * 100).toInt()}% · ${j.platformLabel.ifBlank { j.frameId }}")
            }
            voices.take(8).forEach { v ->
                addRow("Voice Studio · ${v.presetId}", "${v.status.uppercase()} · ${(v.progress * 100).toInt()}%")
            }
            scripts.take(8).forEach { s ->
                addRow("Script to Video · ${s.title}", "${s.status.uppercase()} · ${s.provider} · QA ${s.qaScore ?: "pending"}")
            }
            pipelines.take(8).forEach { p ->
                addRow("Agent Pipeline · ${p.name}", "${p.status.uppercase()} · ${p.analysisSummary}")
            }
        }
        return scroll
    }
}

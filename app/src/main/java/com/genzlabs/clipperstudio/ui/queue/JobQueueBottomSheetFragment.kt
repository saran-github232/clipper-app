package com.genzlabs.clipperstudio.ui.queue

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.data.db.dao.JobDao
import com.genzlabs.clipperstudio.data.db.dao.VoiceBatchDao
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Mobile equivalent of global Job Queue Drawer aggregating Batch Clips & Voice Studio jobs.
 */
@AndroidEntryPoint
class JobQueueBottomSheetFragment : BottomSheetDialogFragment() {
    @Inject lateinit var jobDao: JobDao
    @Inject lateinit var voiceBatchDao: VoiceBatchDao

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val box = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 36, 40, 48)
            setBackgroundColor(ContextCompat.getColor(context, R.color.cs_bg_sidebar))
        }
        val title = TextView(requireContext()).apply {
            text = "Render & Activity Queue"
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
        }
        box.addView(title)

        viewLifecycleOwner.lifecycleScope.launch {
            val jobs = jobDao.observeAll().first()
            val voices = voiceBatchDao.observeAll().first()
            if (jobs.isEmpty() && voices.isEmpty()) {
                box.addView(TextView(requireContext()).apply {
                    text = "No queued or completed jobs yet."
                    setPadding(0, 24, 0, 0)
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_secondary))
                })
                return@launch
            }
            jobs.take(10).forEach { j ->
                box.addView(TextView(requireContext()).apply {
                    text = "Batch · ${j.name}\n${j.status.uppercase()} · ${(j.progress * 100).toInt()}% · ${j.platformLabel.ifBlank { j.frameId }}"
                    setPadding(24, 20, 24, 20)
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                    setBackgroundResource(R.drawable.bg_card)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 16 }
                })
            }
            voices.take(10).forEach { v ->
                box.addView(TextView(requireContext()).apply {
                    text = "Voice Studio · ${v.presetId}\n${v.status.uppercase()} · ${(v.progress * 100).toInt()}%"
                    setPadding(24, 20, 24, 20)
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                    setBackgroundResource(R.drawable.bg_card)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = 16 }
                })
            }
        }
        return box
    }
}

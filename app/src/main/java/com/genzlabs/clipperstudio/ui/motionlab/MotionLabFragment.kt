package com.genzlabs.clipperstudio.ui.motionlab

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.databinding.FragmentMotionLabBinding
import com.genzlabs.clipperstudio.domain.logic.HookScorer
import com.genzlabs.clipperstudio.domain.model.StudioCatalog

class MotionLabFragment : Fragment() {
    private var _binding: FragmentMotionLabBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentMotionLabBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.btnScoreHook.setOnClickListener {
            val res = HookScorer.score(binding.etHookLine.text?.toString().orEmpty())
            val tips = if (res.tips.isEmpty()) "Great punchy opening!" else res.tips.joinToString("\n• ", prefix = "• ")
            binding.tvHookResult.text = "Score: ${res.score}/100 (${res.label})\n$tips"
        }

        StudioCatalog.MOTION_TEMPLATES.forEach { t ->
            val card = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 20, 24, 20)
                setBackgroundResource(R.drawable.bg_card)
                addView(TextView(context).apply {
                    text = "${t.name} · ${t.category}"
                    setTextColor(runCatching { Color.parseColor(t.accentHex) }.getOrDefault(Color.WHITE))
                    textSize = 14f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                addView(TextView(context).apply {
                    text = "${t.description}\nEasing: ${t.easing} · Source: ${t.source}"
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_secondary))
                    textSize = 12f
                    setPadding(0, 6, 0, 0)
                })
            }
            binding.llTemplates.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 })
        }

        StudioCatalog.AGENTS.forEach { a ->
            val card = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 20, 24, 20)
                setBackgroundResource(R.drawable.bg_card)
                addView(TextView(context).apply {
                    text = a.name
                    setTextColor(ContextCompat.getColor(context, R.color.cs_accent))
                    textSize = 14f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                addView(TextView(context).apply {
                    text = "${a.summary}\nSources: ${a.skillSources.joinToString(", ")}"
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_secondary))
                    textSize = 12f
                    setPadding(0, 6, 0, 0)
                })
            }
            binding.llAgents.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 })
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

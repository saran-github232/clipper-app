package com.genzlabs.clipperstudio.ui.motionlab

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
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
            val accent = runCatching { Color.parseColor(t.accentHex) }.getOrDefault(Color.GREEN)
            val bg = runCatching { Color.parseColor(t.bgHex) }.getOrDefault(Color.BLACK)
            val fg = runCatching { Color.parseColor(t.fgHex) }.getOrDefault(Color.WHITE)

            val previewStage = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(24, 36, 24, 36)
                background = GradientDrawable().apply {
                    setColor(bg)
                    cornerRadius = 20f
                    setStroke(2, accent)
                }
                val pill = TextView(context).apply {
                    text = "PART 1"
                    textSize = 13f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(fg)
                    setPadding(36, 12, 36, 12)
                    background = GradientDrawable().apply {
                        cornerRadius = 999f
                        setStroke(3, accent)
                    }
                }
                val sub = TextView(context).apply {
                    text = t.name
                    textSize = 15f
                    setTextColor(fg)
                    setPadding(0, 14, 0, 0)
                }
                addView(pill)
                addView(sub)
                setOnClickListener {
                    pill.alpha = 0f
                    pill.translationY = 28f
                    pill.animate().alpha(1f).translationY(0f).setDuration(420L).start()
                }
            }

            val card = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 20, 24, 20)
                setBackgroundResource(R.drawable.bg_card)
                addView(previewStage)
                addView(TextView(context).apply {
                    text = "${t.category} · Easing: ${t.easing} · Tap card to animate"
                    setTextColor(accent)
                    textSize = 11f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(0, 12, 0, 4)
                })
                addView(TextView(context).apply {
                    text = "${t.description}\nSource: ${t.source}"
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_secondary))
                    textSize = 12f
                })
            }
            binding.llTemplates.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 12 })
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

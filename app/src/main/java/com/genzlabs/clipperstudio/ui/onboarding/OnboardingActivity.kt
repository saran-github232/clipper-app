package com.genzlabs.clipperstudio.ui.onboarding

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.data.prefs.UserPreferences
import com.genzlabs.clipperstudio.databinding.ActivityOnboardingBinding
import com.genzlabs.clipperstudio.ui.common.EdgeToEdgeHelper
import com.genzlabs.clipperstudio.ui.main.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class OnboardingActivity : AppCompatActivity() {

    @Inject lateinit var userPreferences: UserPreferences
    private lateinit var binding: ActivityOnboardingBinding

    private val slides = listOf(
        Triple("01 · PRIVATE BY DEFAULT", "Local-First Creative Studio", "Cut up to 3-hour videos privately on your phone. Your original footage stays safe in local storage — zero forced uploads."),
        Triple("02 · CREATOR WORKFLOWS", "Auto Split, Voice & Storyboards", "Split with continuous Part 1, Part 2 above the frame, batch-transform 1–50 voices, and plan AI storyboards offline or with Gemini."),
        Triple("03 · CONTROL & TRUST", "Review-First & Smart Privacy", "Nothing downloads or posts automatically. Manage optional cloud API keys, 24h preview cleanup, and ad privacy anytime in Settings."),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        EdgeToEdgeHelper.enableDarkEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdgeHelper.applySystemBarInsets(binding.root)

        binding.pager.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val layout = LinearLayout(parent.context).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(24, 24, 24, 24)
                    setBackgroundResource(R.drawable.bg_hero_card)
                    addView(TextView(context).apply {
                        id = android.R.id.icon1
                        textSize = 11f
                        letterSpacing = 0.14f
                        setTextColor(ContextCompat.getColor(context, R.color.cs_accent))
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                    addView(TextView(context).apply {
                        id = android.R.id.text1
                        textSize = 27f
                        setPadding(0, 16, 0, 0)
                        setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                    addView(TextView(context).apply {
                        id = android.R.id.text2
                        textSize = 15f
                        setPadding(0, 20, 0, 0)
                        setTextColor(ContextCompat.getColor(context, R.color.cs_text_secondary))
                        setLineSpacing(8f, 1.2f)
                    })
                }
                return object : RecyclerView.ViewHolder(layout) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                holder.itemView.findViewById<TextView>(android.R.id.icon1).text = slides[position].first
                holder.itemView.findViewById<TextView>(android.R.id.text1).text = slides[position].second
                holder.itemView.findViewById<TextView>(android.R.id.text2).text = slides[position].third
            }

            override fun getItemCount(): Int = slides.size
        }

        renderDots(0)
        binding.pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                renderDots(position)
                binding.tvStepCount.text = "${position + 1} / ${slides.size}"
                binding.btnNext.text = if (position == slides.lastIndex) "Get started" else "Next"
            }
        })

        binding.btnNext.setOnClickListener {
            if (binding.pager.currentItem < slides.lastIndex) {
                binding.pager.currentItem += 1
            } else complete()
        }
        binding.btnSkip.setOnClickListener { complete() }
    }

    private fun renderDots(activeIndex: Int) {
        binding.llDots.removeAllViews()
        slides.indices.forEach { i ->
            val dot = View(this).apply {
                setBackgroundResource(if (i == activeIndex) R.drawable.dot_active else R.drawable.dot_inactive)
                layoutParams = LinearLayout.LayoutParams(if (i == activeIndex) 28 else 18, 18).apply {
                    marginStart = 8
                    marginEnd = 8
                }
            }
            binding.llDots.addView(dot)
        }
    }

    private fun complete() {
        lifecycleScope.launch {
            userPreferences.setOnboardingDone(true)
            startActivity(Intent(this@OnboardingActivity, MainActivity::class.java))
            finish()
        }
    }
}

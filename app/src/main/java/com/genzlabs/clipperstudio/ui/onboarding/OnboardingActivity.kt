package com.genzlabs.clipperstudio.ui.onboarding

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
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
        "Local-First Creative Studio" to "Cut up to 3-hour videos privately on your device. Original footage stays safe in local storage.",
        "Auto Split, Voice & Storyboards" to "Split with Part 1, Part 2 above the frame, transform voices across 1–50 videos, and build AI storyboards.",
        "Review-First & Transparent Privacy" to "Nothing downloads or publishes automatically. Manage optional cloud keys and ad privacy anytime in Settings.",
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
                    setPadding(16, 16, 16, 16)
                    addView(TextView(context).apply {
                        id = android.R.id.text1
                        textSize = 28f
                        setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                    addView(TextView(context).apply {
                        id = android.R.id.text2
                        textSize = 15f
                        setPadding(0, 24, 0, 0)
                        setTextColor(ContextCompat.getColor(context, R.color.cs_text_secondary))
                        setLineSpacing(6f, 1.15f)
                    })
                }
                return object : RecyclerView.ViewHolder(layout) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                holder.itemView.findViewById<TextView>(android.R.id.text1).text = slides[position].first
                holder.itemView.findViewById<TextView>(android.R.id.text2).text = slides[position].second
            }

            override fun getItemCount(): Int = slides.size
        }

        binding.btnNext.setOnClickListener {
            if (binding.pager.currentItem < slides.lastIndex) {
                binding.pager.currentItem += 1
                if (binding.pager.currentItem == slides.lastIndex) binding.btnNext.text = "Get started"
            } else complete()
        }
        binding.btnSkip.setOnClickListener { complete() }
    }

    private fun complete() {
        lifecycleScope.launch {
            userPreferences.setOnboardingDone(true)
            startActivity(Intent(this@OnboardingActivity, MainActivity::class.java))
            finish()
        }
    }
}

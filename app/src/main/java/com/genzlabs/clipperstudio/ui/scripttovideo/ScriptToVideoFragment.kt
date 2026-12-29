package com.genzlabs.clipperstudio.ui.scripttovideo

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.data.db.dao.ScriptProjectDao
import com.genzlabs.clipperstudio.data.db.entity.ScriptProjectEntity
import com.genzlabs.clipperstudio.data.prefs.UserPreferences
import com.genzlabs.clipperstudio.data.remote.GeminiClient
import com.genzlabs.clipperstudio.databinding.FragmentScriptToVideoBinding
import com.genzlabs.clipperstudio.domain.model.StoryScene
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.security.AuditLogger
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class ScriptToVideoFragment : Fragment() {
    private var _binding: FragmentScriptToVideoBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var geminiClient: GeminiClient
    @Inject lateinit var scriptProjectDao: ScriptProjectDao
    @Inject lateinit var userPreferences: UserPreferences
    @Inject lateinit var auditLogger: AuditLogger

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentScriptToVideoBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.spTemplate.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            StudioCatalog.MOTION_TEMPLATES.map { "${it.name} (${it.category})" },
        )

        binding.btnPlanScenes.setOnClickListener {
            val script = binding.etScript.text?.toString()?.trim().orEmpty()
            if (script.isEmpty()) {
                Toast.makeText(requireContext(), "Enter a script or topic first.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val title = binding.etTitle.text?.toString()?.trim().orEmpty().ifBlank { "Untitled Story" }
            val tpl = StudioCatalog.MOTION_TEMPLATES[binding.spTemplate.selectedItemPosition]
            binding.btnPlanScenes.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                val model = userPreferences.preferences.first().geminiModel
                val res = geminiClient.planStoryboard(script, title, tpl.id, "Clean cinematic editorial", model)
                binding.tvProviderStatus.text = "Planned ${res.scenes.size} scenes via ${res.provider}"
                renderScenes(res.scenes)

                val arr = JSONArray().apply {
                    res.scenes.forEach { s ->
                        put(JSONObject().put("id", s.id).put("order", s.order).put("title", s.title).put("narration", s.narration).put("visualPrompt", s.visualPrompt).put("durationSec", s.durationSec).put("cameraMotion", s.cameraMotion))
                    }
                }
                scriptProjectDao.upsert(
                    ScriptProjectEntity(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        scriptText = script,
                        templateId = tpl.id,
                        provider = res.provider,
                        scenesJson = arr.toString(),
                        status = "planned",
                    ),
                )
                auditLogger.log("script_to_video", "plan_scenes", "completed", "provider=${res.provider} count=${res.scenes.size}")
                binding.btnPlanScenes.isEnabled = true
            }
        }
    }

    private fun renderScenes(scenes: List<StoryScene>) {
        binding.llScenes.removeAllViews()
        scenes.forEach { s ->
            val card = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 20, 24, 20)
                setBackgroundResource(R.drawable.bg_card)
                addView(TextView(context).apply {
                    text = "Scene ${s.order} · ${s.title} (${s.durationSec}s · ${s.cameraMotion})"
                    setTextColor(ContextCompat.getColor(context, R.color.cs_accent))
                    textSize = 13f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                addView(TextView(context).apply {
                    text = s.narration
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_primary))
                    textSize = 13f
                    setPadding(0, 6, 0, 4)
                })
                addView(TextView(context).apply {
                    text = "Visual: ${s.visualPrompt}"
                    setTextColor(ContextCompat.getColor(context, R.color.cs_text_secondary))
                    textSize = 11f
                })
            }
            binding.llScenes.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 })
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

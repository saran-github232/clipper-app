package com.genzlabs.clipperstudio.ui.scripttovideo

import android.net.Uri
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
import com.genzlabs.clipperstudio.domain.logic.QaGatekeeper
import com.genzlabs.clipperstudio.domain.logic.SrtParser
import com.genzlabs.clipperstudio.domain.model.StoryScene
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.media.Media3Engine
import com.genzlabs.clipperstudio.media.MediaProbe
import com.genzlabs.clipperstudio.media.MediaStoreExporter
import com.genzlabs.clipperstudio.media.OverlayRenderer
import com.genzlabs.clipperstudio.security.AuditLogger
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class ScriptToVideoFragment : Fragment() {
    private var _binding: FragmentScriptToVideoBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var geminiClient: GeminiClient
    @Inject lateinit var scriptProjectDao: ScriptProjectDao
    @Inject lateinit var userPreferences: UserPreferences
    @Inject lateinit var media3Engine: Media3Engine
    @Inject lateinit var mediaProbe: MediaProbe
    @Inject lateinit var overlayRenderer: OverlayRenderer
    @Inject lateinit var auditLogger: AuditLogger

    private var currentScenes: List<StoryScene> = emptyList()
    private var currentProject: ScriptProjectEntity? = null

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
            val b = _binding ?: return@setOnClickListener
            val script = b.etScript.text?.toString()?.trim().orEmpty()
            if (script.isEmpty()) {
                context?.let { Toast.makeText(it, "Enter a script or topic first.", Toast.LENGTH_SHORT).show() }
                return@setOnClickListener
            }
            val title = b.etTitle.text?.toString()?.trim().orEmpty().ifBlank { "Untitled Story" }
            val tplIdx = b.spTemplate.selectedItemPosition.coerceIn(0, StudioCatalog.MOTION_TEMPLATES.lastIndex)
            val tpl = StudioCatalog.MOTION_TEMPLATES[tplIdx]
            b.btnPlanScenes.isEnabled = false
            b.tvProviderStatus.text = "Planning scenes…"
            viewLifecycleOwner.lifecycleScope.launch {
                runCatching {
                    val model = runCatching { userPreferences.preferences.first().geminiModel }.getOrDefault("gemini-2.5-flash")
                    val res = geminiClient.planStoryboard(script, title, tpl.id, "Clean cinematic editorial", model)
                    currentScenes = res.scenes
                    _binding?.tvProviderStatus?.text = "Planned ${res.scenes.size} scenes via ${res.provider}"
                    _binding?.btnAssembleVideo?.visibility = if (res.scenes.isNotEmpty()) View.VISIBLE else View.GONE
                    renderScenes(res.scenes)

                    val arr = JSONArray().apply {
                        res.scenes.forEach { s ->
                            put(JSONObject().put("id", s.id).put("order", s.order).put("title", s.title).put("narration", s.narration).put("visualPrompt", s.visualPrompt).put("durationSec", s.durationSec).put("cameraMotion", s.cameraMotion))
                        }
                    }
                    val entity = ScriptProjectEntity(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        scriptText = script,
                        templateId = tpl.id,
                        provider = res.provider,
                        scenesJson = arr.toString(),
                        status = "planned",
                    )
                    currentProject = entity
                    scriptProjectDao.upsert(entity)
                    runCatching { auditLogger.log("script_to_video", "plan_scenes", "completed", "provider=${res.provider} count=${res.scenes.size}") }
                }.onFailure {
                    _binding?.tvProviderStatus?.text = it.message ?: "Scene planning failed."
                }
                _binding?.btnPlanScenes?.isEnabled = true
            }
        }

        binding.btnAssembleVideo.setOnClickListener {
            val scenes = currentScenes
            val proj = currentProject ?: return@setOnClickListener
            if (scenes.isEmpty()) return@setOnClickListener
            val appCtx = requireContext().applicationContext
            binding.btnAssembleVideo.isEnabled = false
            binding.btnPlanScenes.isEnabled = false
            binding.tvProviderStatus.text = "Assembling ${scenes.size} scenes into MP4 + SRT…"
            viewLifecycleOwner.lifecycleScope.launch {
                runCatching {
                    val outDir = overlayRenderer.getPreviewDir("s2v/${proj.id}")
                    val mp4 = File(outDir, "Final.mp4")
                    media3Engine.assembleStoryboardVideo(scenes, mp4, 1080, 1920)
                    var offset = 0.0
                    val srtBuilder = StringBuilder()
                    scenes.forEachIndexed { idx, sc ->
                        srtBuilder.append("${idx + 1}\n${SrtParser.stamp(offset)} --> ${SrtParser.stamp(offset + sc.durationSec)}\n${sc.narration}\n\n")
                        offset += sc.durationSec
                    }
                    val srtFile = File(outDir, "Final.srt").apply { writeText(srtBuilder.toString()) }
                    val meta = mediaProbe.probe(Uri.fromFile(mp4), mp4.length())
                    val qa = QaGatekeeper.evaluate(meta, expectedDurationSec = offset, srt = srtFile.readText(), aboveFrame = true)
                    MediaStoreExporter.saveVideoToGallery(appCtx, mp4, "${proj.title.replace(Regex("[^a-zA-Z0-9._-]+"), "_")}.mp4")
                    scriptProjectDao.upsert(proj.copy(finalVideoPath = mp4.absolutePath, finalSrtPath = srtFile.absolutePath, qaScore = qa.score, status = "completed", updatedAt = System.currentTimeMillis()))
                    _binding?.tvProviderStatus?.text = "Saved Final.mp4 + Final.srt · QA ${qa.score}"
                    runCatching { auditLogger.log("script_to_video", "assemble", "completed", "qa=${qa.score}") }
                }.onFailure {
                    _binding?.tvProviderStatus?.text = it.message ?: "Assembly failed."
                }
                _binding?.btnAssembleVideo?.isEnabled = true
                _binding?.btnPlanScenes?.isEnabled = true
            }
        }
    }

    private fun renderScenes(scenes: List<StoryScene>) {
        val b = _binding ?: return
        val ctx = context ?: return
        b.llScenes.removeAllViews()
        scenes.forEach { s ->
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 20, 24, 20)
                setBackgroundResource(R.drawable.bg_card)
                addView(
                    TextView(ctx).apply {
                        text = "Scene ${s.order} · ${s.title} (${s.durationSec}s · ${s.cameraMotion})"
                        setTextColor(ContextCompat.getColor(ctx, R.color.cs_accent))
                        textSize = 13f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    },
                )
                addView(
                    TextView(ctx).apply {
                        text = s.narration
                        setTextColor(ContextCompat.getColor(ctx, R.color.cs_text_primary))
                        textSize = 13f
                        setPadding(0, 6, 0, 4)
                    },
                )
                addView(
                    TextView(ctx).apply {
                        text = "Visual: ${s.visualPrompt}"
                        setTextColor(ContextCompat.getColor(ctx, R.color.cs_text_secondary))
                        textSize = 11f
                    },
                )
            }
            b.llScenes.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 })
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

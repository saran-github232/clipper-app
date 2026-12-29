package com.genzlabs.clipperstudio.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.genzlabs.clipperstudio.ClipperApp
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.ads.AdConsentManager
import com.genzlabs.clipperstudio.billing.BillingManager
import com.genzlabs.clipperstudio.data.prefs.StudioPreferences
import com.genzlabs.clipperstudio.data.prefs.UserPreferences
import com.genzlabs.clipperstudio.databinding.FragmentSettingsBinding
import com.genzlabs.clipperstudio.domain.model.StudioCatalog
import com.genzlabs.clipperstudio.media.OverlayRenderer
import com.genzlabs.clipperstudio.security.KeyVault
import com.genzlabs.clipperstudio.ui.common.TimecodeFormatter
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class SettingsFragment : Fragment() {
    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var keyVault: KeyVault
    @Inject lateinit var userPreferences: UserPreferences
    @Inject lateinit var overlayRenderer: OverlayRenderer
    @Inject lateinit var adConsentManager: AdConsentManager
    @Inject lateinit var billingManager: BillingManager

    private val frames = listOf("auto") + StudioCatalog.FRAME_PRESETS.map { it.id }
    private val fpsList = listOf(24, 25, 30, 50, 60)
    private val intervals = listOf(60, 90, 120, 150, 180)
    private val resolutions = listOf("original", "720", "1080", "2160")
    private val languages = listOf("en", "hi")

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.spDefFrame.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, frames.map { if (it == "auto") "Match first clip" else it })
        binding.spDefFps.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, fpsList.map { "$it fps" })
        binding.spDefInterval.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, intervals.map { "$it seconds (${it / 60.0} min)" })
        binding.spDefResolution.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, listOf("Original", "720p", "1080p", "4K"))
        binding.spDefLanguage.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, listOf("English (US)", "Hindi"))

        loadPrefs()
        updateKeyStatusAsync()
        updateStorageStatsAsync()

        binding.btnSavePrefs.setOnClickListener {
            val b = _binding ?: return@setOnClickListener
            val frame = frames[b.spDefFrame.selectedItemPosition.coerceIn(0, frames.lastIndex)]
            val fps = fpsList[b.spDefFps.selectedItemPosition.coerceIn(0, fpsList.lastIndex)]
            val interval = intervals[b.spDefInterval.selectedItemPosition.coerceIn(0, intervals.lastIndex)]
            val res = resolutions[b.spDefResolution.selectedItemPosition.coerceIn(0, resolutions.lastIndex)]
            val lang = languages[b.spDefLanguage.selectedItemPosition.coerceIn(0, languages.lastIndex)]
            val autoplay = b.swAutoplay.isChecked
            viewLifecycleOwner.lifecycleScope.launch {
                val current = userPreferences.preferences.first()
                userPreferences.save(
                    current.copy(
                        frame = frame,
                        fps = fps,
                        intervalSec = interval,
                        resolution = res,
                        offlineLanguage = lang,
                        autoplayPreviews = autoplay,
                    ),
                )
                if (isAdded) toast("Defaults saved.")
            }
        }

        binding.btnResetPrefs.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                userPreferences.resetDefaults()
                loadPrefs()
                if (isAdded) toast("Defaults reset.")
            }
        }

        binding.btnSaveKeys.setOnClickListener {
            val gKey = binding.etGeminiKey.text?.toString()?.trim().orEmpty()
            val nKey = binding.etNvidiaKey.text?.toString()?.trim().orEmpty()
            binding.btnSaveKeys.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    if (gKey.isNotEmpty()) keyVault.putSecret(KeyVault.KEY_GEMINI_API, gKey)
                    if (nKey.isNotEmpty()) keyVault.putSecret(KeyVault.KEY_NVIDIA_API, nKey)
                }
                _binding?.etGeminiKey?.setText("")
                _binding?.etNvidiaKey?.setText("")
                _binding?.btnSaveKeys?.isEnabled = true
                updateKeyStatusAsync()
                if (isAdded) toast("Keys saved securely in Android Keystore.")
            }
        }

        binding.btnClearKeys.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    keyVault.removeSecret(KeyVault.KEY_GEMINI_API)
                    keyVault.removeSecret(KeyVault.KEY_NVIDIA_API)
                }
                updateKeyStatusAsync()
                if (isAdded) toast("Stored cloud keys cleared.")
            }
        }

        binding.btnRemoveAds.setOnClickListener {
            activity?.let { act ->
                billingManager.launchRemoveAdsPurchase(act) {
                    if (isAdded) toast("Play Billing product not configured yet — test ads are active.")
                }
            }
        }

        binding.btnAdPrivacy.setOnClickListener {
            activity?.let { act ->
                adConsentManager.showPrivacyOptionsForm(act) { msg ->
                    if (isAdded) toast(msg)
                }
            }
        }

        binding.btnCleanCache.setOnClickListener {
            val cacheDir = requireContext().cacheDir
            binding.btnCleanCache.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { File(cacheDir, "clipper-previews").deleteRecursively() }
                    runCatching { File(cacheDir, "clipper-imports").deleteRecursively() }
                }
                updateStorageStatsAsync()
                _binding?.btnCleanCache?.isEnabled = true
                if (isAdded) toast("Temporary previews and cached imports cleared.")
            }
        }

        binding.btnOpenLegal.setOnClickListener {
            runCatching { findNavController().navigate(R.id.action_settings_to_legal) }
        }

        binding.btnViewCrashLog.setOnClickListener { showLastCrashLogDialog() }
    }

    private fun showLastCrashLogDialog() {
        val ctx = context ?: return
        val logFile = File(ctx.filesDir, ClipperApp.LAST_CRASH_FILE)
        val content = runCatching {
            if (logFile.exists()) logFile.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")
        if (content.isBlank()) {
            toast("No crash logs recorded.")
            return
        }
        val tv = TextView(ctx).apply {
            text = content
            textSize = 10f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(ContextCompat.getColor(ctx, R.color.cs_text_primary))
            setPadding(24, 16, 24, 16)
            setTextIsSelectable(true)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Last Crash Log")
            .setView(ScrollView(ctx).apply { addView(tv) })
            .setPositiveButton("Copy") { _, _ ->
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Clipper Studio Crash Log", content))
                toast("Crash log copied to clipboard.")
            }
            .setNeutralButton("Clear") { _, _ ->
                runCatching { logFile.delete() }
                toast("Crash log cleared.")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun loadPrefs() {
        viewLifecycleOwner.lifecycleScope.launch {
            val p: StudioPreferences = runCatching { userPreferences.preferences.first() }.getOrNull() ?: return@launch
            val b = _binding ?: return@launch
            b.spDefFrame.setSelection(frames.indexOf(p.frame).coerceAtLeast(0))
            b.spDefFps.setSelection(fpsList.indexOf(p.fps).coerceAtLeast(2))
            b.spDefInterval.setSelection(intervals.indexOf(p.intervalSec).coerceAtLeast(4))
            b.spDefResolution.setSelection(resolutions.indexOf(p.resolution).coerceAtLeast(0))
            b.spDefLanguage.setSelection(languages.indexOf(p.offlineLanguage).coerceAtLeast(0))
            b.swAutoplay.isChecked = p.autoplayPreviews
        }
    }

    private fun updateStorageStatsAsync() {
        val cacheDir = context?.cacheDir ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val (cacheSize, free) = withContext(Dispatchers.IO) {
                val previews = dirSize(File(cacheDir, "clipper-previews"))
                val imports = dirSize(File(cacheDir, "clipper-imports"))
                (previews + imports) to overlayRenderer.freeBytes(cacheDir)
            }
            _binding?.tvStorageStats?.text =
                "Temp previews & cache: ${TimecodeFormatter.formatBytes(cacheSize)} · Free space: ${TimecodeFormatter.formatBytes(free)}\nPreviews auto-expire after 24 hours."
        }
    }

    private fun dirSize(dir: File): Long = runCatching {
        if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)

    private fun updateKeyStatusAsync() {
        viewLifecycleOwner.lifecycleScope.launch {
            val (g, n) = withContext(Dispatchers.IO) {
                val hasG = runCatching { keyVault.hasSecret(KeyVault.KEY_GEMINI_API) }.getOrDefault(false)
                val hasN = runCatching { keyVault.hasSecret(KeyVault.KEY_NVIDIA_API) }.getOrDefault(false)
                (if (hasG) "Configured" else "Not set") to (if (hasN) "Configured" else "Not set")
            }
            _binding?.tvKeysStatus?.text = "Gemini: $g · NVIDIA: $n"
        }
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

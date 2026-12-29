package com.genzlabs.clipperstudio.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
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
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
        updateKeyStatus()
        updateStorageStats()

        binding.btnSavePrefs.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val current = userPreferences.preferences.first()
                userPreferences.save(
                    current.copy(
                        frame = frames[binding.spDefFrame.selectedItemPosition],
                        fps = fpsList[binding.spDefFps.selectedItemPosition],
                        intervalSec = intervals[binding.spDefInterval.selectedItemPosition],
                        resolution = resolutions[binding.spDefResolution.selectedItemPosition],
                        offlineLanguage = languages[binding.spDefLanguage.selectedItemPosition],
                        autoplayPreviews = binding.swAutoplay.isChecked,
                    ),
                )
                toast("Defaults saved.")
            }
        }

        binding.btnResetPrefs.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                userPreferences.resetDefaults()
                loadPrefs()
                toast("Defaults reset.")
            }
        }

        binding.btnSaveKeys.setOnClickListener {
            binding.etGeminiKey.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                keyVault.putSecret(KeyVault.KEY_GEMINI_API, it)
            }
            binding.etNvidiaKey.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                keyVault.putSecret(KeyVault.KEY_NVIDIA_API, it)
            }
            binding.etGeminiKey.setText("")
            binding.etNvidiaKey.setText("")
            updateKeyStatus()
            toast("Keys saved securely in Android Keystore.")
        }

        binding.btnClearKeys.setOnClickListener {
            keyVault.removeSecret(KeyVault.KEY_GEMINI_API)
            keyVault.removeSecret(KeyVault.KEY_NVIDIA_API)
            updateKeyStatus()
            toast("Stored cloud keys cleared.")
        }

        binding.btnRemoveAds.setOnClickListener {
            billingManager.launchRemoveAdsPurchase(requireActivity()) {
                toast("Play Billing product not configured yet — test ads are active.")
            }
        }

        binding.btnAdPrivacy.setOnClickListener {
            adConsentManager.showPrivacyOptionsForm(requireActivity()) {
                toast("Ad privacy preferences updated.")
            }
        }

        binding.btnCleanCache.setOnClickListener {
            File(requireContext().cacheDir, "clipper-previews").deleteRecursively()
            updateStorageStats()
            toast("Temporary preview cache cleared.")
        }

        binding.btnOpenLegal.setOnClickListener {
            findNavController().navigate(R.id.action_settings_to_legal)
        }
    }

    private fun loadPrefs() {
        viewLifecycleOwner.lifecycleScope.launch {
            val p: StudioPreferences = userPreferences.preferences.first()
            binding.spDefFrame.setSelection(frames.indexOf(p.frame).coerceAtLeast(0))
            binding.spDefFps.setSelection(fpsList.indexOf(p.fps).coerceAtLeast(2))
            binding.spDefInterval.setSelection(intervals.indexOf(p.intervalSec).coerceAtLeast(4))
            binding.spDefResolution.setSelection(resolutions.indexOf(p.resolution).coerceAtLeast(0))
            binding.spDefLanguage.setSelection(languages.indexOf(p.offlineLanguage).coerceAtLeast(0))
            binding.swAutoplay.isChecked = p.autoplayPreviews
        }
    }

    private fun updateStorageStats() {
        val cacheSize = dirSize(File(requireContext().cacheDir, "clipper-previews"))
        val free = overlayRenderer.freeBytes()
        binding.tvStorageStats.text = "Temp previews: ${TimecodeFormatter.formatBytes(cacheSize)} · Free space: ${TimecodeFormatter.formatBytes(free)}\nPreviews auto-expire after 24 hours."
    }

    private fun dirSize(dir: File): Long =
        if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun updateKeyStatus() {
        val g = if (keyVault.hasSecret(KeyVault.KEY_GEMINI_API)) "Configured" else "Not set"
        val n = if (keyVault.hasSecret(KeyVault.KEY_NVIDIA_API)) "Configured" else "Not set"
        binding.tvKeysStatus.text = "Gemini: $g · NVIDIA: $n"
    }

    private fun toast(msg: String) = Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

package com.genzlabs.clipperstudio.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.ads.AdConsentManager
import com.genzlabs.clipperstudio.billing.BillingManager
import com.genzlabs.clipperstudio.databinding.FragmentSettingsBinding
import com.genzlabs.clipperstudio.security.KeyVault
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class SettingsFragment : Fragment() {
    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var keyVault: KeyVault
    @Inject lateinit var adConsentManager: AdConsentManager
    @Inject lateinit var billingManager: BillingManager

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        updateKeyStatus()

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
            toast("Temporary preview cache cleared.")
        }

        binding.btnOpenLegal.setOnClickListener {
            findNavController().navigate(R.id.action_settings_to_legal)
        }
    }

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

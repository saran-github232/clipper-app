package com.genzlabs.clipperstudio.ui.main

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.setupWithNavController
import com.genzlabs.clipperstudio.R
import com.genzlabs.clipperstudio.ads.AdConsentManager
import com.genzlabs.clipperstudio.ads.AdManager
import com.genzlabs.clipperstudio.billing.BillingManager
import com.genzlabs.clipperstudio.data.prefs.UserPreferences
import com.genzlabs.clipperstudio.databinding.ActivityMainBinding
import com.genzlabs.clipperstudio.ui.common.EdgeToEdgeHelper
import com.genzlabs.clipperstudio.ui.onboarding.OnboardingActivity
import com.genzlabs.clipperstudio.ui.queue.JobQueueBottomSheetFragment
import com.genzlabs.clipperstudio.ui.search.QuickJumpDialogFragment
import com.google.android.gms.ads.AdView
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var bannerAdView: AdView? = null
    private var canShowAdsNow = false

    @Inject lateinit var userPreferences: UserPreferences
    @Inject lateinit var adConsentManager: AdConsentManager
    @Inject lateinit var adManager: AdManager
    @Inject lateinit var billingManager: BillingManager

    private val adAllowedDestinations = setOf(
        R.id.homeFragment,
        R.id.studiosHubFragment,
        R.id.scriptToVideoFragment,
        R.id.voiceStudioFragment,
        R.id.photoStudioFragment,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        EdgeToEdgeHelper.enableDarkEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdgeHelper.applySystemBarInsets(binding.topBarContainer, applyTop = true, applyBottom = false, applySides = true)
        EdgeToEdgeHelper.applySystemBarInsets(binding.bottomBarContainer, applyTop = false, applyBottom = true, applySides = true)
        // Prevent Material BottomNavigationView from double-applying bottom navigation bar insets.
        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNav) { _, _ -> WindowInsetsCompat.CONSUMED }

        val navHost = supportFragmentManager.findFragmentById(R.id.navHost) as NavHostFragment
        val navController = navHost.navController
        binding.bottomNav.setupWithNavController(navController)

        binding.btnQuickJump.setOnClickListener {
            if (!supportFragmentManager.isStateSaved) {
                QuickJumpDialogFragment().show(supportFragmentManager, "quick_jump")
            }
        }
        binding.btnJobQueue.setOnClickListener {
            if (!supportFragmentManager.isStateSaved) {
                JobQueueBottomSheetFragment().show(supportFragmentManager, "job_queue")
            }
        }

        navController.addOnDestinationChangedListener { _, dest, _ ->
            updateBannerVisibility(dest.id)
        }

        lifecycleScope.launch {
            val prefs = runCatching { userPreferences.preferences.first() }.getOrNull()
            if (prefs == null || !prefs.onboardingDone) {
                if (!isFinishing && !isDestroyed) {
                    startActivity(Intent(this@MainActivity, OnboardingActivity::class.java))
                    finish()
                }
                return@launch
            }
            adManager.isAdFree = prefs.isProUnlocked
            billingManager.connectAndRestore()
            if (isFinishing || isDestroyed) return@launch

            adConsentManager.gatherConsent(this@MainActivity) { canRequest ->
                if (isFinishing || isDestroyed) return@gatherConsent
                canShowAdsNow = canRequest
                adManager.initialize(canRequest)
                updateBannerVisibility(navController.currentDestination?.id)
            }
        }
    }

    private fun updateBannerVisibility(destId: Int?) {
        val showBanner = canShowAdsNow && destId != null && destId in adAllowedDestinations && !adManager.isAdFree
        if (showBanner) {
            binding.adBannerContainer.visibility = View.VISIBLE
            if (bannerAdView == null) {
                bannerAdView = adManager.attachAdaptiveBanner(this, binding.adBannerContainer)
            } else {
                runCatching { bannerAdView?.resume() }
            }
        } else {
            runCatching { bannerAdView?.pause() }
            binding.adBannerContainer.visibility = View.GONE
        }
    }

    override fun onPause() {
        runCatching { bannerAdView?.pause() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            if (adManager.refreshAdFreeStatus()) {
                destroyBanner()
                binding.adBannerContainer.visibility = View.GONE
            } else if (binding.adBannerContainer.visibility == View.VISIBLE) {
                runCatching { bannerAdView?.resume() }
            }
        }
    }

    private fun destroyBanner() {
        runCatching { bannerAdView?.destroy() }
        bannerAdView = null
        binding.adBannerContainer.removeAllViews()
    }

    override fun onDestroy() {
        destroyBanner()
        super.onDestroy()
    }
}

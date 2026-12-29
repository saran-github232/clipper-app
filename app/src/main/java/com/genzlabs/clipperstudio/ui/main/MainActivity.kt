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
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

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
            QuickJumpDialogFragment().show(supportFragmentManager, "quick_jump")
        }
        binding.btnJobQueue.setOnClickListener {
            JobQueueBottomSheetFragment().show(supportFragmentManager, "job_queue")
        }

        navController.addOnDestinationChangedListener { _, dest, _ ->
            val showBanner = dest.id in adAllowedDestinations && !adManager.isAdFree
            binding.adBannerContainer.visibility = if (showBanner) View.VISIBLE else View.GONE
            if (showBanner && binding.adBannerContainer.childCount == 0) {
                runCatching { adManager.attachAdaptiveBanner(this, binding.adBannerContainer) }
            }
        }

        lifecycleScope.launch {
            val prefs = userPreferences.preferences.first()
            adManager.isAdFree = prefs.isProUnlocked
            billingManager.connectAndRestore()
            if (!prefs.onboardingDone) {
                startActivity(Intent(this@MainActivity, OnboardingActivity::class.java))
                finish()
                return@launch
            }
            adConsentManager.gatherConsent(this@MainActivity) { canRequest ->
                adManager.initialize(canRequest)
                if (canRequest && !adManager.isAdFree && navController.currentDestination?.id in adAllowedDestinations) {
                    binding.adBannerContainer.visibility = View.VISIBLE
                    runCatching { adManager.attachAdaptiveBanner(this@MainActivity, binding.adBannerContainer) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            if (adManager.refreshAdFreeStatus()) {
                binding.adBannerContainer.removeAllViews()
                binding.adBannerContainer.visibility = View.GONE
            }
        }
    }
}

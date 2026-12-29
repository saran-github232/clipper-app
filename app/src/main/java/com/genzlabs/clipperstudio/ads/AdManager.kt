package com.genzlabs.clipperstudio.ads

import android.app.Activity
import android.content.Context
import android.view.ViewGroup
import com.genzlabs.clipperstudio.BuildConfig
import com.genzlabs.clipperstudio.data.prefs.UserPreferences
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Policy-safe AdMob manager following app.md placement & frequency-cap rules:
 *  - ZERO ads in Timeline Editor, Clip Editor, PrecisionScrubber zone, Settings, Legal, or Onboarding.
 *  - Interstitial capped to at most 1 per 5 minutes.
 *  - Skips all ads when Pro / Remove Ads is unlocked.
 *  - Guards all SDK calls against offline/finishing/destroyed states.
 */
@Singleton
class AdManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val userPreferences: UserPreferences,
) {
    private val initialized = AtomicBoolean(false)
    private var interstitialAd: InterstitialAd? = null
    private var rewardedAd: RewardedAd? = null
    private var lastInterstitialShownAt = 0L

    @Volatile var isAdFree: Boolean = false

    fun initialize(canRequestAds: Boolean) {
        if (!canRequestAds || isAdFree) return
        if (initialized.compareAndSet(false, true)) {
            runCatching {
                MobileAds.initialize(context) {
                    preloadInterstitial()
                    preloadRewarded()
                }
            }.onFailure {
                initialized.set(false)
            }
        }
    }

    suspend fun refreshAdFreeStatus(): Boolean {
        isAdFree = runCatching { userPreferences.preferences.first().isProUnlocked }.getOrDefault(false)
        return isAdFree
    }

    fun attachAdaptiveBanner(activity: Activity, container: ViewGroup): AdView? {
        if (isAdFree || !initialized.get() || activity.isFinishing || activity.isDestroyed) {
            container.removeAllViews()
            return null
        }
        return runCatching {
            val adView = AdView(activity).apply {
                adUnitId = BuildConfig.ADMOB_BANNER_ID
                val widthDp = (activity.resources.displayMetrics.widthPixels / activity.resources.displayMetrics.density).toInt()
                setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp.coerceAtLeast(320)))
            }
            container.removeAllViews()
            container.addView(adView)
            adView.loadAd(AdRequest.Builder().build())
            adView
        }.getOrNull()
    }

    fun preloadInterstitial() {
        if (isAdFree || !initialized.get()) return
        runCatching {
            InterstitialAd.load(
                context,
                BuildConfig.ADMOB_INTERSTITIAL_ID,
                AdRequest.Builder().build(),
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        interstitialAd = ad
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        interstitialAd = null
                    }
                },
            )
        }
    }

    fun showInterstitialIfAllowed(activity: Activity, onDone: () -> Unit = {}) {
        val now = System.currentTimeMillis()
        val ad = interstitialAd
        if (isAdFree || ad == null || activity.isFinishing || activity.isDestroyed || now - lastInterstitialShownAt < INTERSTITIAL_COOLDOWN_MS) {
            onDone()
            return
        }
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                interstitialAd = null
                lastInterstitialShownAt = System.currentTimeMillis()
                preloadInterstitial()
                onDone()
            }

            override fun onAdFailedToShowFullScreenContent(p0: com.google.android.gms.ads.AdError) {
                interstitialAd = null
                preloadInterstitial()
                onDone()
            }
        }
        runCatching { ad.show(activity) }.onFailure { onDone() }
    }

    fun preloadRewarded() {
        if (isAdFree || !initialized.get()) return
        runCatching {
            RewardedAd.load(
                context,
                BuildConfig.ADMOB_REWARDED_ID,
                AdRequest.Builder().build(),
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        rewardedAd = ad
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        rewardedAd = null
                    }
                },
            )
        }
    }

    fun showRewarded(activity: Activity, onRewarded: () -> Unit, onUnavailable: () -> Unit = {}) {
        if (isAdFree) {
            onRewarded()
            return
        }
        if (activity.isFinishing || activity.isDestroyed) {
            onUnavailable()
            return
        }
        val ad = rewardedAd ?: run {
            preloadRewarded()
            onUnavailable()
            return
        }
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                rewardedAd = null
                preloadRewarded()
            }
        }
        runCatching { ad.show(activity) { onRewarded() } }.onFailure { onUnavailable() }
    }

    companion object {
        private const val INTERSTITIAL_COOLDOWN_MS = 5 * 60 * 1000L // 5 minutes
    }
}

package com.genzlabs.clipperstudio.ads

import android.app.Activity
import android.content.Context
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages Google User Messaging Platform (UMP) consent for EEA/UK/CH/US states.
 * Always runs before MobileAds.initialize() and guards against destroyed/finishing Activities.
 */
@Singleton
class AdConsentManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val consentInfo: ConsentInformation by lazy {
        UserMessagingPlatform.getConsentInformation(context)
    }

    private val _canRequestAds = MutableStateFlow(false)
    val canRequestAds: StateFlow<Boolean> = _canRequestAds

    val isPrivacyOptionsRequired: Boolean
        get() = runCatching {
            consentInfo.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        }.getOrDefault(false)

    fun gatherConsent(activity: Activity, onComplete: (canRequestAds: Boolean) -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) {
            onComplete(false)
            return
        }
        runCatching {
            val params = ConsentRequestParameters.Builder().setTagForUnderAgeOfConsent(false).build()
            consentInfo.requestConsentInfoUpdate(
                activity,
                params,
                {
                    if (activity.isFinishing || activity.isDestroyed) {
                        onComplete(false)
                        return@requestConsentInfoUpdate
                    }
                    runCatching {
                        UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                            val allowed = runCatching { consentInfo.canRequestAds() }.getOrDefault(false)
                            _canRequestAds.value = allowed
                            onComplete(allowed)
                        }
                    }.onFailure {
                        val allowed = runCatching { consentInfo.canRequestAds() }.getOrDefault(false)
                        _canRequestAds.value = allowed
                        onComplete(allowed)
                    }
                },
                {
                    val allowed = runCatching { consentInfo.canRequestAds() }.getOrDefault(false)
                    _canRequestAds.value = allowed
                    onComplete(allowed)
                },
            )
        }.onFailure {
            _canRequestAds.value = false
            onComplete(false)
        }
    }

    fun showPrivacyOptionsForm(activity: Activity, onDismissed: (message: String) -> Unit = {}) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!isPrivacyOptionsRequired) {
            onDismissed("Ad privacy options are not required in your region.")
            return
        }
        runCatching {
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { error ->
                _canRequestAds.value = runCatching { consentInfo.canRequestAds() }.getOrDefault(false)
                onDismissed(error?.message ?: "Ad privacy preferences updated.")
            }
        }.onFailure {
            onDismissed("Unable to open ad privacy options right now.")
        }
    }
}

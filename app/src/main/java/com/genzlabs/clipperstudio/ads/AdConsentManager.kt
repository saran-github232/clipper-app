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
 * Always runs before MobileAds.initialize().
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
        val params = ConsentRequestParameters.Builder().setTagForUnderAgeOfConsent(false).build()
        consentInfo.requestConsentInfoUpdate(
            activity,
            params,
            {
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) {
                    val allowed = consentInfo.canRequestAds()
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
    }

    fun showPrivacyOptionsForm(activity: Activity, onDismissed: (message: String) -> Unit = {}) {
        if (!isPrivacyOptionsRequired) {
            onDismissed("Ad privacy options are not required in your region.")
            return
        }
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { error ->
            _canRequestAds.value = runCatching { consentInfo.canRequestAds() }.getOrDefault(false)
            onDismissed(error?.message ?: "Ad privacy preferences updated.")
        }
    }
}

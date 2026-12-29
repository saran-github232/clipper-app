package com.genzlabs.clipperstudio.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "clipper_preferences_v1")

data class StudioPreferences(
    val onboardingDone: Boolean = false,
    val frame: String = "auto",
    val fps: Int = 30,
    val backgroundHex: String = "#000000",
    val intervalSec: Int = 180,
    val resolution: String = "original",
    val cutMode: String = "exact",
    val offlineLanguage: String = "en",
    val cloudProvider: String = "nvidia",
    val geminiModel: String = "gemini-2.5-flash",
    val autoplayPreviews: Boolean = true,
    val isProUnlocked: Boolean = false,
)

@Singleton
class UserPreferences @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val FRAME = stringPreferencesKey("frame")
        val FPS = intPreferencesKey("fps")
        val BG = stringPreferencesKey("background_hex")
        val INTERVAL = intPreferencesKey("interval_sec")
        val RESOLUTION = stringPreferencesKey("resolution")
        val MODE = stringPreferencesKey("cut_mode")
        val LANG = stringPreferencesKey("offline_language")
        val PROVIDER = stringPreferencesKey("cloud_provider")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val AUTOPLAY = booleanPreferencesKey("autoplay_previews")
        val PRO_UNLOCKED = booleanPreferencesKey("pro_unlocked")
    }

    val preferences: Flow<StudioPreferences> = context.dataStore.data.map { p ->
        StudioPreferences(
            onboardingDone = p[Keys.ONBOARDING_DONE] ?: false,
            frame = p[Keys.FRAME] ?: "auto",
            fps = p[Keys.FPS] ?: 30,
            backgroundHex = p[Keys.BG] ?: "#000000",
            intervalSec = p[Keys.INTERVAL] ?: 180,
            resolution = p[Keys.RESOLUTION] ?: "original",
            cutMode = p[Keys.MODE] ?: "exact",
            offlineLanguage = p[Keys.LANG] ?: "en",
            cloudProvider = p[Keys.PROVIDER] ?: "nvidia",
            geminiModel = p[Keys.GEMINI_MODEL] ?: "gemini-2.5-flash",
            autoplayPreviews = p[Keys.AUTOPLAY] ?: true,
            isProUnlocked = p[Keys.PRO_UNLOCKED] ?: false,
        )
    }

    suspend fun setOnboardingDone(done: Boolean) {
        context.dataStore.edit { it[Keys.ONBOARDING_DONE] = done }
    }

    suspend fun setProUnlocked(unlocked: Boolean) {
        context.dataStore.edit { it[Keys.PRO_UNLOCKED] = unlocked }
    }

    suspend fun save(prefs: StudioPreferences) {
        context.dataStore.edit {
            it[Keys.FRAME] = prefs.frame
            it[Keys.FPS] = prefs.fps
            it[Keys.BG] = prefs.backgroundHex
            it[Keys.INTERVAL] = prefs.intervalSec
            it[Keys.RESOLUTION] = if (prefs.cutMode == "copy") "original" else prefs.resolution
            it[Keys.MODE] = prefs.cutMode
            it[Keys.LANG] = prefs.offlineLanguage
            it[Keys.PROVIDER] = prefs.cloudProvider
            it[Keys.GEMINI_MODEL] = prefs.geminiModel.ifBlank { "gemini-2.5-flash" }
            it[Keys.AUTOPLAY] = prefs.autoplayPreviews
        }
    }

    suspend fun resetDefaults() {
        context.dataStore.edit {
            val onboard = it[Keys.ONBOARDING_DONE] ?: false
            val pro = it[Keys.PRO_UNLOCKED] ?: false
            it.clear()
            it[Keys.ONBOARDING_DONE] = onboard
            it[Keys.PRO_UNLOCKED] = pro
        }
    }
}

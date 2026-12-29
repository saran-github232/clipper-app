package com.genzlabs.clipperstudio.data.remote

import com.genzlabs.clipperstudio.domain.logic.LocalScriptSplitter
import com.genzlabs.clipperstudio.domain.model.StoryScene
import com.genzlabs.clipperstudio.security.KeyVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Optional BYOK Gemini API client with automatic offline fallback.
 * Never embeds API keys in the APK — reads only from Android Keystore KeyVault.
 */
@Singleton
class GeminiClient @Inject constructor(
    private val keyVault: KeyVault,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val allowedModels = setOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash")

    data class StoryboardResult(val provider: String, val scenes: List<StoryScene>)

    suspend fun planStoryboard(
        script: String,
        title: String,
        templateId: String,
        styleLock: String,
        model: String = "gemini-2.5-flash",
    ): StoryboardResult = withContext(Dispatchers.IO) {
        val apiKey = keyVault.getSecret(KeyVault.KEY_GEMINI_API)
        if (apiKey.isNullOrBlank()) {
            return@withContext StoryboardResult("local-heuristic", LocalScriptSplitter.split(script, templateId))
        }
        val safeModel = if (model in allowedModels) model else "gemini-2.5-flash"
        val prompt = buildString {
            appendLine("You are the Script-to-Video Producer Agent.")
            appendLine("Break this script into 3 to 12 tight visual scenes (3-10s each).")
            appendLine("Title: $title. Style: $styleLock.")
            appendLine("Return ONLY a JSON array of objects with: title, narration, visualPrompt, duration (int 3-10), cameraMotion (zoom-in|zoom-out|pan-left|pan-right).")
            appendLine("Script:\n${script.take(8000)}")
        }
        runCatching {
            val payload = JSONObject().put(
                "contents",
                JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))),
            ).put(
                "generationConfig",
                JSONObject().put("responseMimeType", "application/json"),
            )
            val request = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent")
                .addHeader("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("Gemini HTTP ${resp.code}")
                val text = JSONObject(resp.body?.string().orEmpty())
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                val arr = JSONArray(text)
                val scenes = (0 until arr.length()).map { idx ->
                    val o = arr.getJSONObject(idx)
                    StoryScene(
                        id = UUID.randomUUID().toString(),
                        order = idx + 1,
                        title = o.optString("title", "Scene ${idx + 1}").take(60),
                        narration = o.optString("narration", "").take(300),
                        visualPrompt = o.optString("visualPrompt", "").take(300),
                        durationSec = o.optInt("duration", 5).coerceIn(3, 10),
                        cameraMotion = o.optString("cameraMotion", "zoom-in").takeIf {
                            it in setOf("zoom-in", "zoom-out", "pan-left", "pan-right")
                        } ?: "zoom-in",
                        templateId = templateId,
                        status = "ready_ai",
                    )
                }
                if (scenes.isEmpty()) error("Empty storyboard")
                StoryboardResult(safeModel, scenes)
            }
        }.getOrElse {
            StoryboardResult("local-fallback", LocalScriptSplitter.split(script, templateId))
        }
    }
}

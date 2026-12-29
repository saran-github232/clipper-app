package com.genzlabs.clipperstudio.data.remote

import com.genzlabs.clipperstudio.security.KeyVault
import com.genzlabs.clipperstudio.security.UrlGuard
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Optional Google Drive & deferred Meta Instagram Reels integration layer
 * mirroring server/drive.mjs & server/instagram.mjs security contracts.
 */
@Singleton
class CloudIntegrations @Inject constructor(
    private val keyVault: KeyVault,
) {
    fun isDriveConnected(): Boolean = keyVault.hasSecret(KeyVault.KEY_DRIVE_TOKEN)
    fun isInstagramConnected(): Boolean = keyVault.hasSecret(KeyVault.KEY_IG_TOKEN)

    fun buildIdempotencyKey(mediaId: String, startSec: Double, endSec: Double, headerLabel: String, igUserId: String): String {
        val raw = "$mediaId|${"%.3f".format(startSec)}|${"%.3f".format(endSec)}|$headerLabel|$igUserId"
        return MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun validateMetaEndpoint(url: String): String = UrlGuard.assertAllowedMetaUrl(url).toString()
}

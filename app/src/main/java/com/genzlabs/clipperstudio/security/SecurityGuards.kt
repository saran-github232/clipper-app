package com.genzlabs.clipperstudio.security

import java.net.InetAddress
import java.net.URI

/**
 * Masks API keys, bearer tokens, and OAuth secrets before writing logs/audit events.
 */
object SecretRedactor {
    private val patterns = listOf(
        Regex("""(Bearer|OAuth)\s+[A-Za-z0-9\-._~+/]+=*""", RegexOption.IGNORE_CASE) to "$1 [REDACTED]",
        Regex("""(access_token|api_key|key|token)=([^&\s]+)""", RegexOption.IGNORE_CASE) to "$1=[REDACTED]",
        Regex("""\bAIza[0-9A-Za-z\-_]{20,}""") to "[REDACTED]",
        Regex("""\bnvapi-[0-9A-Za-z\-_]{16,}""") to "[REDACTED]",
        Regex("""\bEAA[0-9A-Za-z]{20,}""") to "[REDACTED]",
    )

    fun redact(input: String, extraSecrets: Collection<String> = emptyList()): String {
        var out = input
        for (secret in extraSecrets) {
            if (secret.length >= 6) out = out.replace(secret, "[REDACTED]")
        }
        for ((regex, repl) in patterns) {
            out = regex.replace(out, repl)
        }
        return out
    }
}

/**
 * Strict HTTPS-only SSRF guard ported from server/url-import.mjs & server/instagram.mjs.
 */
object UrlGuard {
    private val allowedMetaHosts = setOf("graph.facebook.com", "rupload.facebook.com", "graph.instagram.com")

    fun assertAllowedMetaUrl(raw: String): URI {
        val uri = URI(raw)
        require(uri.scheme.equals("https", ignoreCase = true)) { "Only HTTPS Meta URLs are allowed." }
        val host = uri.host?.lowercase().orEmpty()
        require(host in allowedMetaHosts) { "Blocked outbound Meta host: $host" }
        return uri
    }

    fun validatePublicHttpsUrl(raw: String): URI {
        val uri = URI(raw.trim())
        require(uri.scheme.equals("https", ignoreCase = true)) { "Only HTTPS URLs are allowed." }
        val host = uri.host?.lowercase() ?: throw IllegalArgumentException("Missing URL host.")
        require(host != "localhost" && !host.endsWith(".local") && !host.endsWith(".internal")) {
            "Local/internal hosts are blocked."
        }
        val literalIp = host.removePrefix("[").removeSuffix("]")
        if (literalIp.matches(Regex("""^\d{1,3}(\.\d{1,3}){3}$""")) || literalIp.contains(":")) {
            val addr = InetAddress.getByName(literalIp)
            require(!addr.isLoopbackAddress && !addr.isSiteLocalAddress && !addr.isLinkLocalAddress && !addr.isAnyLocalAddress) {
                "Private or loopback IP addresses are blocked."
            }
        }
        return uri
    }
}

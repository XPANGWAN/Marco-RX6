package com.marcorx6.library.browser.core

import java.net.InetAddress
import java.net.URI
import java.util.Locale

internal object BrowserRequestPolicy {
    data class Decision(val allowed: Boolean, val normalizedUrl: String? = null, val reason: String? = null)

    /**
     * Accepts ordinary HTTP and HTTPS destinations without silently rewriting the
     * requested origin. Callers may explicitly opt into HTTPS upgrade when they
     * know that a provider supports it.
     */
    fun evaluate(raw: String, allowHttpUpgrade: Boolean = false): Decision {
        val value = raw.trim()
        if (value.isEmpty() || value.length > 16_384) return Decision(false, reason = "Invalid URL")
        val parsed = runCatching { URI(value) }.getOrNull() ?: return Decision(false, reason = "Malformed URL")
        if (parsed.userInfo != null) return Decision(false, reason = "Embedded credentials are not allowed")
        val scheme = parsed.scheme?.lowercase(Locale.ROOT)
        if (scheme !in setOf("https", "http")) return Decision(false, reason = "Unsupported URL scheme")
        val host = parsed.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return Decision(false, reason = "Missing host")
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            return Decision(false, reason = "Local network destinations are blocked")
        }
        val isIpLiteral = host.matches(Regex("""[0-9.]+""")) || host.contains(':')
        val address = if (isIpLiteral) runCatching { InetAddress.getByName(host) }.getOrNull() else null
        if (address != null && (address.isAnyLocalAddress || address.isLoopbackAddress ||
                    address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress)) {
            return Decision(false, reason = "Private network destinations are blocked")
        }
        val normalized = if (scheme == "http" && allowHttpUpgrade) {
            runCatching { URI("https", null, parsed.host, parsed.port, parsed.path, parsed.query, parsed.fragment).toASCIIString() }
                .getOrElse { return Decision(false, reason = "Could not upgrade URL to HTTPS") }
        } else value
        return Decision(true, normalizedUrl = normalized)
    }
}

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
        if (value.isEmpty() || value.length > 16_384) return Decision(false, reason = "الرابط غير صالح")
        val parsed = runCatching { URI(value) }.getOrNull() ?: return Decision(false, reason = "صيغة الرابط غير صحيحة")
        if (parsed.userInfo != null) return Decision(false, reason = "لا يُسمح ببيانات تسجيل الدخول داخل الرابط")
        val scheme = parsed.scheme?.lowercase(Locale.ROOT)
        if (scheme !in setOf("https", "http")) return Decision(false, reason = "نوع الرابط غير مدعوم")
        val host = parsed.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return Decision(false, reason = "الرابط لا يحتوي على اسم موقع صالح")
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            return Decision(false, reason = "تم حظر عناوين الشبكة المحلية")
        }
        val isIpLiteral = host.matches(Regex("""[0-9.]+""")) || host.contains(':')
        val address = if (isIpLiteral) runCatching { InetAddress.getByName(host) }.getOrNull() else null
        if (address != null && (address.isAnyLocalAddress || address.isLoopbackAddress ||
                    address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress)) {
            return Decision(false, reason = "تم حظر عناوين الشبكات الخاصة")
        }
        val normalized = if (scheme == "http" && allowHttpUpgrade) {
            runCatching { URI("https", null, parsed.host, parsed.port, parsed.path, parsed.query, parsed.fragment).toASCIIString() }
                .getOrElse { return Decision(false, reason = "تعذر تحويل الرابط إلى HTTPS") }
        } else value
        return Decision(true, normalizedUrl = normalized)
    }
}

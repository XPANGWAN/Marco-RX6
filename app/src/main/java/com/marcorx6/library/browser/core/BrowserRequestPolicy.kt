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
        val address = if (isIpLiteral) {
            val literal = host.removePrefix("[").removeSuffix("]")
            runCatching { InetAddress.getByName(literal) }.getOrNull()
        } else null
        if (isIpLiteral && address == null) {
            return Decision(false, reason = "عنوان IP غير صالح")
        }
        if (address != null && isNonPublicAddress(address)) {
            return Decision(false, reason = "تم حظر عناوين الشبكات الخاصة")
        }
        val normalized = if (scheme == "http" && allowHttpUpgrade) {
            runCatching { URI("https", null, parsed.host, parsed.port, parsed.path, parsed.query, parsed.fragment).toASCIIString() }
                .getOrElse { return Decision(false, reason = "تعذر تحويل الرابط إلى HTTPS") }
        } else value
        return Decision(true, normalizedUrl = normalized)
    }

    private fun isNonPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress
        ) return true

        val bytes = address.address
        if (bytes.size == 16) {
            // IPv4-mapped IPv6 literals inherit the restrictions of their IPv4 address.
            val mappedV4 = bytes.take(10).all { it == 0.toByte() } &&
                bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()
            if (mappedV4) return isRestrictedIpv4(bytes.takeLast(4).map { it.toInt() and 0xff })
            // Unique-local IPv6 (fc00::/7) is not publicly routable.
            if ((bytes[0].toInt() and 0xfe) == 0xfc) return true
            return false
        }
        if (bytes.size == 4) return isRestrictedIpv4(bytes.map { it.toInt() and 0xff })
        return true
    }

    private fun isRestrictedIpv4(octets: List<Int>): Boolean {
        if (octets.size != 4) return true
        val a = octets[0]
        val b = octets[1]
        return a == 0 || a == 10 || a == 127 || a >= 224 ||
            (a == 100 && b in 64..127) ||
            (a == 169 && b == 254) ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 198 && b in 18..19)
    }
}

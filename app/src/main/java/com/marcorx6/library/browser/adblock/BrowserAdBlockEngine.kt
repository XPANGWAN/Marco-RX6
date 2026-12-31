package com.marcorx6.library.browser.adblock

import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Independent host-rule filter engine.
 *
 * Supports domain rules (||host^), domain exceptions (@@||host^), and hosts-file
 * entries. Full cosmetic and URL-pattern ABP syntax is deliberately not claimed;
 * unsupported rules are ignored rather than interpreted too broadly.
 */
internal class BrowserAdBlockEngine {
    data class Snapshot(val blockedHosts: Set<String>, val allowedHosts: Set<String>, val generation: Long)
    private val snapshot = AtomicReference(Snapshot(emptySet(), emptySet(), 0L))
    @Volatile var enabled: Boolean = true

    fun replaceFilters(contents: Iterable<String>) {
        val blocked = linkedSetOf<String>()
        val allowed = linkedSetOf<String>()
        contents.forEach { raw ->
            val line = raw.substringBefore('!').trim()
            if (line.isEmpty() || line.startsWith("[") || line.startsWith("@@") && !line.startsWith("@@||")) {
                return@forEach
            }
            when {
                line.startsWith("@@||") -> domainRule(line.removePrefix("@@||"))?.let(allowed::add)
                line.startsWith("||") -> domainRule(line.removePrefix("||"))?.let(blocked::add)
                else -> parseHostsEntry(line)?.forEach(blocked::add)
            }
        }
        val previous = snapshot.get()
        snapshot.set(Snapshot(blocked, allowed, previous.generation + 1L))
    }

    fun shouldBlock(
        resourceUrl: String,
        pageUrl: String,
        isMainFrame: Boolean,
        userAllowed: Set<String> = emptySet()
    ): Boolean {
        if (!enabled || isMainFrame) return false
        val target = normalize(runCatching { URI(resourceUrl).host }.getOrNull() ?: return false) ?: return false
        val page = normalize(runCatching { URI(pageUrl).host }.getOrNull().orEmpty())
        val current = snapshot.get()
        if (matches(target, userAllowed) || matches(target, current.allowedHosts)) return false
        // Do not exempt every subdomain: ad networks commonly use a subdomain of the publisher.
        if (page != null && target == page) return false
        return matches(target, current.blockedHosts) || matches(target, builtInHosts)
    }

    fun currentGeneration(): Long = snapshot.get().generation

    private fun domainRule(raw: String): String? {
        val candidate = raw.substringBefore('^').substringBefore('$').trim().trimEnd('.')
        if (candidate.isBlank() || candidate.contains('/') || candidate.contains('*') ||
            candidate.contains('|') || candidate.contains(':')
        ) return null
        return normalize(candidate)
    }

    private fun parseHostsEntry(line: String): Set<String> {
        val fields = line.split(Regex("\\s+")).filter(String::isNotBlank)
        if (fields.size < 2) return emptySet()
        val address = fields.first()
        val isHostsAddress = address == "0.0.0.0" || address == "127.0.0.1" ||
            address == "::" || address == "::1"
        if (!isHostsAddress) return emptySet()
        return fields.drop(1).mapNotNull(::normalize).toSet()
    }

    private fun matches(host: String, rules: Set<String>): Boolean =
        rules.any { host == it || host.endsWith(".$it") }

    private fun normalize(host: String): String? = host.lowercase(Locale.ROOT).trim().trimEnd('.')
        .takeIf { it.isNotBlank() && it.contains('.') && !it.contains('/') && !it.contains(' ') }

    private companion object {
        val builtInHosts = setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
            "taboola.com", "outbrain.com", "popads.net", "popcash.net", "propellerads.com",
            "exoclick.com", "adsterra.com", "adnxs.com", "criteo.com", "casalemedia.com",
            "rubiconproject.com", "pubmatic.com", "openx.net", "adform.net", "trafficjunky.com"
        )
    }
}

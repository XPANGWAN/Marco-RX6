package com.marcorx6.library.browser.adblock

import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/** Independent request-level blocker. Cosmetic filters are intentionally separate. */
internal class BrowserAdBlockEngine {
    data class Snapshot(val blockedHosts: Set<String>, val allowedHosts: Set<String>, val generation: Long)
    private val snapshot = AtomicReference(Snapshot(emptySet(), emptySet(), 0L))
    @Volatile var enabled: Boolean = true

    fun replaceFilters(contents: Iterable<String>) {
        val blocked = linkedSetOf<String>()
        val allowed = linkedSetOf<String>()
        contents.forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return@forEach
            if (line.startsWith("@@||") && line.endsWith("^")) {
                normalize(line.removePrefix("@@||").removeSuffix("^"))?.let(allowed::add)
            } else if (line.startsWith("||") && line.endsWith("^")) {
                normalize(line.removePrefix("||").removeSuffix("^"))?.let(blocked::add)
            } else if (!line.startsWith("@@")) {
                val host = line.split(Regex("\\s+")).lastOrNull().orEmpty()
                if (host.contains('.') && !host.contains('/') && !host.startsWith("0.0.0.0")) normalize(host)?.let(blocked::add)
            }
        }
        snapshot.set(Snapshot(blocked, allowed, snapshot.get().generation + 1L))
    }

    fun shouldBlock(resourceUrl: String, pageUrl: String, isMainFrame: Boolean, userAllowed: Set<String> = emptySet()): Boolean {
        if (!enabled || isMainFrame) return false
        val target = normalize(runCatching { URI(resourceUrl).host }.getOrNull() ?: return false) ?: return false
        val page = normalize(runCatching { URI(pageUrl).host }.getOrNull().orEmpty())
        val current = snapshot.get()
        if (matches(target, userAllowed) || matches(target, current.allowedHosts)) return false
        if (page != null && (target == page || target.endsWith(".$page"))) return false
        return matches(target, current.blockedHosts) || matches(target, builtInHosts)
    }

    fun currentGeneration(): Long = snapshot.get().generation
    private fun matches(host: String, rules: Set<String>): Boolean = rules.any { host == it || host.endsWith(".$it") }
    private fun normalize(host: String): String? = host.lowercase(Locale.ROOT).trim().trimEnd('.')
        .takeIf { it.isNotBlank() && it.contains('.') && !it.contains('/') }

    private companion object {
        val builtInHosts = setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
            "taboola.com", "outbrain.com", "popads.net", "popcash.net", "propellerads.com",
            "exoclick.com", "adsterra.com", "adnxs.com", "criteo.com", "casalemedia.com",
            "rubiconproject.com", "pubmatic.com", "openx.net", "adform.net", "trafficjunky.com"
        )
    }
}

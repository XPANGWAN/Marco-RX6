package com.marcorx6.library.browser.adblock

import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Independent host-rule filter engine.
 *
 * Supports domain anchors, exceptions, hosts-file entries and $domain= scopes.
 * Rules with unsupported modifiers are ignored rather than broadened into
 * unconditional blocks. This is not a complete EasyList/cosmetic-filter parser.
 */
internal class BrowserAdBlockEngine {
    internal data class DomainRule(
        val host: String,
        val includeDomains: Set<String> = emptySet(),
        val excludeDomains: Set<String> = emptySet()
    )

    data class Snapshot(
        val blockedRules: List<DomainRule>,
        val allowedRules: List<DomainRule>,
        val generation: Long
    )

    private val snapshot = AtomicReference(Snapshot(emptyList(), emptyList(), 0L))
    @Volatile var enabled: Boolean = true

    fun replaceFilters(contents: Iterable<String>) {
        val blocked = mutableListOf<DomainRule>()
        val allowed = mutableListOf<DomainRule>()
        contents.forEach { raw ->
            val line = raw.substringBefore('!').trim()
            if (line.isEmpty() || line.startsWith("[")) return@forEach

            val exception = line.startsWith("@@||")
            val anchored = line.startsWith("||") || exception
            if (anchored) {
                val prefix = if (exception) "@@||" else "||"
                parseDomainRule(line.removePrefix(prefix))?.let {
                    if (exception) allowed += it else blocked += it
                }
            } else {
                parseHostsEntry(line).forEach { blocked += DomainRule(it) }
            }
        }
        snapshot.set(Snapshot(blocked.toList(), allowed.toList(), snapshot.get().generation + 1L))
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
        if (matches(target, userAllowed)) return false
        if (page != null && target == page) return false
        if (current.allowedRules.any { matchesRule(target, page, it) }) return false
        return current.blockedRules.any { matchesRule(target, page, it) } ||
            matches(target, builtInHosts)
    }

    fun currentGeneration(): Long = snapshot.get().generation

    private fun parseDomainRule(raw: String): DomainRule? {
        val sections = raw.split('$', limit = 2)
        val hostPart = sections[0].substringBefore('^').trim().trimEnd('.')
        if (hostPart.isBlank() || hostPart.contains('/') || hostPart.contains('*') ||
            hostPart.contains('|') || hostPart.contains(':')
        ) return null
        val host = normalize(hostPart) ?: return null
        val options = sections.getOrNull(1)?.split(',')?.map(String::trim).orEmpty()
        var includes = emptySet<String>()
        var excludes = emptySet<String>()
        for (option in options) {
            if (!option.startsWith("domain=")) return null
            val domains = option.removePrefix("domain=").split('|')
            includes = domains.filterNot { it.startsWith("~") }.mapNotNull(::normalize).toSet()
            excludes = domains.filter { it.startsWith("~") }.mapNotNull { normalize(it.removePrefix("~")) }.toSet()
            if (domains.isEmpty() || includes.isEmpty() && excludes.isEmpty()) return null
        }
        return DomainRule(host, includes, excludes)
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

    private fun matchesRule(target: String, page: String?, rule: DomainRule): Boolean {
        if (!matches(target, setOf(rule.host))) return false
        if (page == null) return rule.includeDomains.isEmpty() && rule.excludeDomains.isEmpty()
        if (matches(page, rule.excludeDomains)) return false
        return rule.includeDomains.isEmpty() || matches(page, rule.includeDomains)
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

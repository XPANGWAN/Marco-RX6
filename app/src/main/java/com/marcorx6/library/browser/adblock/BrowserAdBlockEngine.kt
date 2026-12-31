package com.marcorx6.library.browser.adblock

import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/** Supports a safe subset of ABP network filters; not full EasyList grammar. */
internal class BrowserAdBlockEngine {
    internal data class DomainRule(
        val host: String,
        val includeDomains: Set<String> = emptySet(),
        val excludeDomains: Set<String> = emptySet()
    )
    internal data class UrlPatternRule(
        val regex: Regex,
        val includeDomains: Set<String> = emptySet(),
        val excludeDomains: Set<String> = emptySet()
    )
    data class Snapshot(
        val blockedRules: List<DomainRule>,
        val allowedRules: List<DomainRule>,
        val blockedUrlRules: List<UrlPatternRule>,
        val allowedUrlRules: List<UrlPatternRule>,
        val generation: Long
    )

    private val snapshot = AtomicReference(Snapshot(emptyList(), emptyList(), emptyList(), emptyList(), 0L))
    @Volatile var enabled: Boolean = true
    @Volatile var userAllowedHosts: Set<String> = emptySet()
    @Volatile var userBlockedHosts: Set<String> = emptySet()

    fun replaceFilters(contents: Iterable<String>) {
        val blocked = mutableListOf<DomainRule>()
        val allowed = mutableListOf<DomainRule>()
        val blockedUrls = mutableListOf<UrlPatternRule>()
        val allowedUrls = mutableListOf<UrlPatternRule>()
        contents.forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return@forEach
            val exception = line.startsWith("@@")
            val rule = if (exception) line.removePrefix("@@") else line
            val parsed = parseUrlRule(rule)
            if (parsed != null) {
                if (exception) allowedUrls += parsed else blockedUrls += parsed
                return@forEach
            }
            if (rule.startsWith("||")) {
                parseDomainRule(rule.removePrefix("||"))?.let {
                    if (exception) allowed += it else blocked += it
                }
            } else if (!exception) {
                parseHostsEntry(line).forEach { blocked += DomainRule(it) }
            }
        }
        snapshot.set(Snapshot(blocked.toList(), allowed.toList(), blockedUrls.toList(),
            allowedUrls.toList(), snapshot.get().generation + 1L))
    }

    fun shouldBlock(resourceUrl: String, pageUrl: String, isMainFrame: Boolean,
                    userAllowed: Set<String> = emptySet()): Boolean {
        if (isMainFrame) return false
        return matchesNetworkRule(resourceUrl, pageUrl, userAllowed)
    }

    /**
     * Main-frame navigations are normally not filtered, but redirects and
     * user-gesture popups can land on ad hosts. This separate entry point lets
     * the session reject those destinations without blocking address-bar loads.
     */
    fun shouldBlockNavigation(destinationUrl: String, sourcePageUrl: String): Boolean =
        matchesNetworkRule(destinationUrl, sourcePageUrl, emptySet())

    private fun matchesNetworkRule(
        resourceUrl: String,
        pageUrl: String,
        userAllowed: Set<String>
    ): Boolean {
        if (!enabled) return false
        val targetUri = runCatching { URI(resourceUrl) }.getOrNull() ?: return false
        val target = normalize(targetUri.host ?: return false) ?: return false
        val page = normalize(runCatching { URI(pageUrl).host }.getOrNull().orEmpty())
        val current = snapshot.get()
        if (matches(target, userAllowed) || matches(target, userAllowedHosts)) return false
        if (matches(target, userBlockedHosts)) return true
        if (page != null && target == page) return false
        if (current.allowedRules.any { matchesRule(target, page, it) }) return false
        if (current.allowedUrlRules.any { matchesUrlRule(resourceUrl, page, it) }) return false
        return current.blockedRules.any { matchesRule(target, page, it) } ||
            current.blockedUrlRules.any { matchesUrlRule(resourceUrl, page, it) } ||
            matches(target, builtInHosts)
    }

    fun currentGeneration(): Long = snapshot.get().generation

    private fun parseDomainRule(raw: String): DomainRule? {
        val sections = raw.split('$', limit = 2)
        val hostPart = sections[0].substringBefore('^').trim().trimEnd('.')
        if (hostPart.isBlank() || hostPart.contains('/') || hostPart.contains('*') ||
            hostPart.contains('|') || hostPart.contains(':')) return null
        val host = normalize(hostPart) ?: return null
        val (includes, excludes) = parseDomainOptions(sections.getOrNull(1)) ?: return null
        return DomainRule(host, includes, excludes)
    }

    private fun parseUrlRule(raw: String): UrlPatternRule? {
        val sections = raw.split('$', limit = 2)
        val pattern = sections[0]
        if (!pattern.startsWith("||") || pattern.length < 4) return null
        val body = pattern.removePrefix("||")
        val host = body.substringBefore('/').substringBefore('^').substringBefore('*')
            .substringBefore('|').trimEnd('.')
        if (normalize(host) == null || host.contains(':')) return null
        if (body.any { !(it.isLetterOrDigit() || it in ".-_/^*%?=&+#|") }) return null
        val (includes, excludes) = parseDomainOptions(sections.getOrNull(1)) ?: return null
        val regex = compileAbpPattern(pattern) ?: return null
        return UrlPatternRule(regex, includes, excludes)
    }

    private fun compileAbpPattern(pattern: String): Regex? = runCatching {
        val out = StringBuilder("^https?://(?:[^/]+\\.)?")
        val body = pattern.removePrefix("||")
        body.forEach { ch ->
            when (ch) {
                '*' -> out.append(".*")
                '^' -> out.append("(?:[^A-Za-z0-9_.%-]|$)")
                '|' -> out.append("$")
                else -> {
                    if (ch in "\\.+(){}[]$?") out.append('\\')
                    out.append(ch)
                }
            }
        }
        Regex(out.toString(), RegexOption.IGNORE_CASE)
    }.getOrNull()

    private fun parseDomainOptions(raw: String?): Pair<Set<String>, Set<String>>? {
        if (raw == null) return emptySet<String>() to emptySet()
        if (!raw.startsWith("domain=")) return null
        val domains = raw.removePrefix("domain=").split('|')
        if (domains.isEmpty() || domains.any { it.isBlank() }) return null
        val includes = domains.filterNot { it.startsWith("~") }.mapNotNull(::normalize).toSet()
        val excludes = domains.filter { it.startsWith("~") }
            .mapNotNull { normalize(it.removePrefix("~")) }.toSet()
        if (includes.size + excludes.size != domains.size) return null
        if (includes.isEmpty() && excludes.isEmpty()) return null
        return includes to excludes
    }

    private fun parseHostsEntry(line: String): Set<String> {
        val fields = line.split(Regex("\\s+")).filter(String::isNotBlank)
        if (fields.size < 2 || fields.first() !in setOf("0.0.0.0", "127.0.0.1", "::", "::1")) return emptySet()
        return fields.drop(1).mapNotNull(::normalize).toSet()
    }

    private fun matchesUrlRule(url: String, page: String?, rule: UrlPatternRule): Boolean {
        if (!rule.regex.containsMatchIn(url)) return false
        if (page == null) return rule.includeDomains.isEmpty() && rule.excludeDomains.isEmpty()
        if (matches(page, rule.excludeDomains)) return false
        return rule.includeDomains.isEmpty() || matches(page, rule.includeDomains)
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
        val builtInHosts = setOf("doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "taboola.com", "outbrain.com", "popads.net", "popcash.net",
            "propellerads.com", "exoclick.com", "adsterra.com", "adnxs.com", "criteo.com",
            "casalemedia.com", "rubiconproject.com", "pubmatic.com", "openx.net", "adform.net",
            "trafficjunky.com")
    }
}

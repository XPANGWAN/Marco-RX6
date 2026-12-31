package com.marcorx6.library.network

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Separates provider/landing-page discovery from the byte-transfer engines.
 * Known providers get deterministic URL normalization; unknown HTML pages use
 * conservative link extraction and otherwise remain available in the in-app browser.
 */
internal object DownloadSourceResolver {
    private val fileExtension = Regex(
        """\.(apk|xapk|apks|aab|exe|msi|dmg|deb|rpm|zip|7z|rar|r00|tar|tgz|gz|bz2|xz|zst|iso|img|bin|cue|chd|pkg|pbp|cso|nsp|xci|3ds|cia|wad|wbfs|rvz|gcz|nes|sfc|smc|gba|gbc|gb|nds|n64|z64|v64|torrent|pdf|epub|mobi|doc|docx|xls|xlsx|ppt|pptx|txt|csv|json|xml|mp4|m4v|mkv|webm|mov|avi|flv|3gp|mp3|m4a|aac|wav|flac|ogg|opus)(?:$|[?#])""",
        RegexOption.IGNORE_CASE
    )

    fun normalizeKnownProviderUrl(rawUrl: String): String {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return rawUrl.trim()
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (host != "drive.google.com" && host != "docs.google.com") return rawUrl.trim()
        // Never normalize a URL that embeds credentials, and only accept a
        // syntactically valid Drive file ID from either supported URL shape.
        if (uri.userInfo != null) return rawUrl.trim()

        val pathId = Regex("""/file/d/([A-Za-z0-9_-]{10,})""").find(uri.path.orEmpty())?.groupValues?.get(1)
        val queryId = queryParameter(uri.rawQuery.orEmpty(), "id")
        val id = (pathId ?: queryId)?.takeIf { it.matches(Regex("""[A-Za-z0-9_-]{10,}""")) }
            ?: return rawUrl.trim()
        return "https://drive.google.com/uc?export=download&id=$id"
    }

    /** External HTTPS pages are valid retry sources after WebView captured a file URL. */
    fun isExternalRetryPageUrl(
        rawUrl: String,
        officialHostOverride: String? = com.marcorx6.library.security.NativeSecurityConfig.officialHost()
    ): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return false
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (host.isBlank() || !SecureUrlPolicy.isAllowedDownloadUrl(rawUrl)) return false
        val officialHost = officialHostOverride
            ?.lowercase(Locale.ROOT)
            ?.trim()
            .orEmpty()
        val isGameCatalogHost = host == "marcorx6.blogspot.com" ||
            host.endsWith(".marcorx6.blogspot.com") ||
            (officialHost.isNotBlank() &&
                (host == officialHost || host.endsWith(".$officialHost")))
        return !isGameCatalogHost
    }

    /**
     * These provider URLs are landing pages, not file endpoints. Do not probe them
     * with an HTTP GET before the browser opens them: the probe can consume a
     * short-lived route or trigger a redirect to the provider homepage.
     */
    fun isKnownLandingPageUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val path = uri.path.orEmpty()
        // Generic share-page routes are opened in WebView without a preliminary GET.
        // Keep this limited to an ID-style /f/{id} page, not arbitrary download paths.
        val isShareLandingPage = Regex("""^/f/[^/]+/?$""", RegexOption.IGNORE_CASE)
            .matches(path)
        val knownVikingHost = host in setOf(
            "vik1ngfile.site", "vikingfile.site",
            "vik1ngf1le.online", "vikingfile.com", "www.vikingfile.com"
        )
        // MediaFire share URLs are HTML landing pages, even when the path
        // contains the game's filename and extension (for example /file/ID/game.zip/file).
        // Only its separate download*.mediafire.com hosts are file endpoints.
        // Rootz share links use /d/{id}. Treat them as browser landing pages:
        // a preliminary HTTP GET can consume a short-lived redirect/session before
        // WebView executes the site's normal JavaScript download flow.
        val isRootzSharePage = host in setOf("rootz.so", "www.rootz.so") &&
            Regex("""^/d/[^/]+/?$""", RegexOption.IGNORE_CASE).matches(path)
        val isLinkVaultLandingPage =
            (host == "link-vault.org" || host.endsWith(".link-vault.org")) &&
                Regex("""^/c/[^/]+/?$""", RegexOption.IGNORE_CASE).matches(path)
        val isMediaFireLandingPage = host == "mediafire.com" ||
            host == "www.mediafire.com"
        return (isShareLandingPage && knownVikingHost) || isRootzSharePage ||
            isMediaFireLandingPage || isLinkVaultLandingPage
    }

    /**
     * Generic fallback for unknown hosts: opaque HTTPS URLs are presumed to be
     * browser pages unless their path, query, or response hints identify a file.
     * This avoids a speculative GET that can consume one-time redirect tokens.
     */
    fun shouldOpenInBrowserBeforeProbe(
        rawUrl: String,
        hintedMimeType: String = "",
        hintedDisposition: String = ""
    ): Boolean {
        if (isKnownLandingPageUrl(rawUrl)) return true
        if (isDirectDownloadEndpointUrl(rawUrl)) return false
        if (hintedDisposition.contains("attachment", ignoreCase = true)) return false
        val mime = hintedMimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (mime.isNotBlank() && mime !in setOf(
                "text/html", "application/xhtml+xml", "application/json",
                "application/xml", "text/plain"
            ) && !mime.startsWith("text/")
        ) return false

        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return true
        val path = uri.path.orEmpty()
        val query = uri.rawQuery.orEmpty()
        val explicitDownloadRoute = Regex(
            """(?:^|/)(?:download|downloads|attachment|export|download-file|downloadfile|dl|raw)(?:/|$)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(path)
        val explicitDownloadQuery = Regex(
            """(?:^|&)(?:download|attachment|export|dl)=(?:1|true|yes|download)(?:&|$)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(query)
        if (explicitDownloadRoute || explicitDownloadQuery) return false
        // No file extension or explicit transfer marker: let WebView follow the
        // site's own JavaScript, cookies, confirmation steps and redirects.
        return true
    }

    /**
     * Recognizes endpoints that already identify a file. These must keep their exact
     * URL and query parameters; probing them can consume tokens or follow a one-time redirect.
     */
    fun isDirectDownloadEndpointUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme !in setOf("http", "https") || uri.host.isNullOrBlank() || uri.userInfo != null) {
            return false
        }
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val path = uri.path.orEmpty()
        // Signed object-storage URLs often use opaque paths and carry the real
        // filename only in response-content-disposition. Support filename and
        // RFC 5987 filename* values for every extension recognized above.
        // Preserve the original URL: its query may contain a provider signature.
        val disposition = queryParameter(uri.rawQuery.orEmpty(), "response-content-disposition").orEmpty()
        val signedFileName = Regex(
            """filename\*?\s*=\s*(?:UTF-8''|["'])([^"';]+)|filename\*?\s*=\s*([^;\s]+)""",
            RegexOption.IGNORE_CASE
        ).find(disposition)?.let { match ->
            match.groupValues.getOrNull(1).orEmpty().ifBlank {
                match.groupValues.getOrNull(2).orEmpty()
            }.trim().trim('"', '\'')
        }.orEmpty()
        val signedAttachment = disposition.contains("attachment", true) &&
            fileExtension.containsMatchIn(signedFileName)
        if (signedAttachment) return true

        // MediaFire's main/www hosts serve share pages, not file bytes.
        // CDN hosts such as download123.mediafire.com remain eligible below.
        if (host == "mediafire.com" || host == "www.mediafire.com") return false
        if (fileExtension.containsMatchIn(path)) return true

        // NoPayStation serves package files from /get/.../pkg without a filename extension.
        return host == "nopaystation.com" &&
            path.startsWith("/get/", ignoreCase = true) &&
            path.endsWith("/pkg", ignoreCase = true)
    }

    /** Returns a direct candidate only when page markup provides download evidence. */
    fun extractDownloadUrl(pageUrl: String, rawHtml: String): String? {
        if (rawHtml.isBlank()) return null
        val html = decodeEscapes(rawHtml.take(MAX_HTML_CHARS))
        val candidates = mutableListOf<Pair<Int, String>>()

        val anchor = Regex(
            """<a\b([^>]*?)href\s*=\s*["']([^"'<>]+)["']([^>]*)>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        anchor.findAll(html).forEach { match ->
            val before = match.groupValues[1]
            val href = match.groupValues[2]
            val after = match.groupValues[3]
            val label = stripTags(match.groupValues[4])
            val attrs = before + " " + after
            val score = scoreCandidate(href, label, attrs)
            if (score > 0) candidates += score to href
        }

        // MediaFire and similar hosts often expose a stable download-button href.
        val buttonPatterns = listOf(
            Regex("""id\s*=\s*["']downloadButton["'][^>]*href\s*=\s*["']([^"'<>]+)["']""", RegexOption.IGNORE_CASE),
            Regex("""href\s*=\s*["']([^"'<>]+)["'][^>]*id\s*=\s*["']downloadButton["']""", RegexOption.IGNORE_CASE),
            Regex("""(?:downloadUrl|download_url|downloadLink)\s*[:=]\s*["']([^"'<>]+)["']""", RegexOption.IGNORE_CASE)
        )
        buttonPatterns.forEach { pattern ->
            pattern.findAll(html).forEach { candidates += 100 to it.groupValues[1] }
        }

        // Google Drive confirmation pages use a hidden confirm token or a generated download href.
        val driveConfirm = Regex("""(?:href|action)\s*=\s*["']([^"'<>]*(?:export=download|confirm=)[^"'<>]*)["']""", RegexOption.IGNORE_CASE)
        driveConfirm.findAll(html).forEach { candidates += 95 to it.groupValues[1] }

        // Many file hosts keep the real URL in data-* attributes instead of a normal href.
        // Read only attributes whose names explicitly indicate a download target.
        val dataUrlPatterns = listOf(
            Regex("""(?:data-download-url|data-url|data-href|data-download|download_url|downloadUrl)\s*=\s*["']([^"'<>]+)["']""", RegexOption.IGNORE_CASE),
            Regex("""["'](?:downloadUrl|download_url|directUrl|fileUrl|download_link)["']\s*:\s*["']([^"'<>]+)["']""", RegexOption.IGNORE_CASE)
        )
        dataUrlPatterns.forEach { pattern ->
            pattern.findAll(html).forEach { candidates += 105 to it.groupValues[1] }
        }

        // Some hosts create the final endpoint through a location assignment or window.open.
        val scriptRedirect = Regex(
            """(?:window\s*\.\s*location(?:\s*\.\s*href)?|location(?:\s*\.\s*href)?|window\s*\.\s*open)\s*(?:=|\()\s*["']([^"'<>]+)["']""",
            RegexOption.IGNORE_CASE
        )
        scriptRedirect.findAll(html).forEach { candidates += 90 to it.groupValues[1] }

        // Handle standard meta-refresh download redirects without executing page scripts.
        val metaRefresh = Regex(
            """<meta\b[^>]*http-equiv\s*=\s*["']?refresh["']?[^>]*content\s*=\s*["'][^"']*url\s*=\s*([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        metaRefresh.findAll(html).forEach { candidates += 85 to it.groupValues[1].trim().trim('"', '\'') }

        // Large Google Drive files may require a confirmation form with hidden id/token fields.
        val forms = Regex("""<form\b([^>]*)>(.*?)</form>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        forms.findAll(html).forEach { form ->
            val action = attribute(form.groupValues[1], "action") ?: return@forEach
            if (!action.contains("download", ignoreCase = true)) return@forEach
            val body = form.groupValues[2]
            val id = inputValue(body, "id")?.takeIf { it.matches(Regex("""[A-Za-z0-9_-]{5,}""")) }
                ?: return@forEach
            val confirm = inputValue(body, "confirm")?.takeIf { it.matches(Regex("""[A-Za-z0-9_-]{1,}""")) }
            val actionUrl = runCatching { URI(pageUrl).resolve(action).toString() }.getOrNull()
                ?: return@forEach
            val separator = if (actionUrl.contains('?')) "&" else "?"
            val query = buildList {
                add("export=download")
                add("id=$id")
                if (confirm != null) add("confirm=$confirm")
            }.joinToString("&")
            candidates += 110 to "$actionUrl$separator$query"
        }

        return candidates
            .sortedByDescending { it.first }
            .asSequence()
            .mapNotNull { (_, value) -> resolveCandidate(pageUrl, value) }
            .firstOrNull()
    }

    private fun attribute(tag: String, name: String): String? =
        Regex("""\b${Regex.escape(name)}\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(tag)?.groupValues?.get(1)

    private fun inputValue(formBody: String, name: String): String? =
        Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)
            .findAll(formBody)
            .firstNotNullOfOrNull { tag ->
                if (attribute(tag.value, "name").equals(name, ignoreCase = true)) {
                    attribute(tag.value, "value")
                } else null
            }

    private fun scoreCandidate(href: String, label: String, attrs: String): Int {
        val value = href.trim()
        if (value.isBlank() || value.startsWith("#") || value.startsWith("javascript:", true)) return 0
        val combined = "$label $attrs $value"
        var score = 0
        if (fileExtension.containsMatchIn(value)) score += 80
        if (Regex("""downloadButton|download-link|download_url|data-download|\bdownload\b""", RegexOption.IGNORE_CASE).containsMatchIn(attrs)) score += 90
        if (Regex("""download|تحميل|تنزيل|direct|file""", RegexOption.IGNORE_CASE).containsMatchIn(label)) score += 45
        if (Regex("""(?:^|/)(?:download|attachment|export)(?:/|$)|[?&](?:download|export)=(""|1|true|yes)""", RegexOption.IGNORE_CASE).containsMatchIn(value)) score += 35
        if (Regex("""logout|sign.?in|login|register|privacy|terms|javascript:""", RegexOption.IGNORE_CASE).containsMatchIn(combined)) score = 0
        return score
    }

    private fun resolveCandidate(base: String, candidate: String): String? {
        val cleaned = candidate.trim()
            .replace("&amp;", "&")
            .replace("&#38;", "&")
            .replace("&quot;", "\"")
            .replace("\\/", "/")
        .replace("\\x2f", "/", true)
        .replace("\\x3a", ":", true)
        .replace("&#x2f;", "/", true)
        .replace("&#47;", "/")
        .replace("&sol;", "/", true)
        val resolved = runCatching { URI(base).resolve(cleaned).toString() }.getOrNull() ?: return null
        val uri = runCatching { URI(resolved) }.getOrNull() ?: return null
        if (uri.host.isNullOrBlank() || uri.userInfo != null || !SecureUrlPolicy.isAllowedDownloadUrl(resolved)) return null
        return resolved
    }

    private fun decodeEscapes(value: String): String = value
        .replace("\\u0026", "&", true)
        .replace("\\u003d", "=", true)
        .replace("\\/", "/")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")

    private fun stripTags(value: String): String =
        value.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()

    private fun queryParameter(query: String, name: String): String? =
        query.split('&').firstNotNullOfOrNull { part ->
            val key = part.substringBefore('=')
            if (!key.equals(name, true)) null else runCatching {
                URLDecoder.decode(part.substringAfter('=', ""), StandardCharsets.UTF_8.name())
            }.getOrNull()
        }

    private const val MAX_HTML_CHARS = 1_500_000
}

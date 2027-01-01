package app.kestrel.browser.core.url

import app.kestrel.browser.core.model.MalformedUrlReason
import app.kestrel.browser.core.model.OmniboxInputResult
import app.kestrel.browser.core.model.ParsedUrlInfo
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pengklasifikasi input omnibox & pengekstrak metadata URL murni JVM.
 */
object UrlClassifier {

    const val DEFAULT_SEARCH_TEMPLATE = "https://duckduckgo.com/?q=%s"

    private val EXPLICIT_SCHEME_WITH_SLASHES_REGEX = Regex("""^([A-Za-z][A-Za-z0-9+.-]{0,31})://(.*)$""")
    private val BACKSLASH_AFTER_SCHEME_REGEX = Regex("""^([A-Za-z][A-Za-z0-9+.-]{0,31}):\\.*$""")
    private val SCHEME_NO_SLASH_REGEX = Regex("""^([A-Za-z][A-Za-z0-9+.-]{0,31}):(.*)$""")
    private val KNOWN_EXTERNAL_SCHEMES = setOf("mailto", "tel", "geo", "market", "intent", "sms")
    private val ASCII_TLD_REGEX = Regex("""^(?:[A-Za-z]{2,24}|xn--[A-Za-z0-9-]{2,59})$""")
    private val SINGLE_LABEL_HOST_REGEX = Regex("""^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$""")

    fun classifyOmniboxInput(
        raw: String,
        searchTemplate: String = DEFAULT_SEARCH_TEMPLATE,
    ): OmniboxInputResult {
        if (UrlSanitizer.containsUnsafeControlOrBiDiChars(raw)) {
            return OmniboxInputResult.Invalid(MalformedUrlReason.UNSAFE_CHARACTERS)
        }

        val trimmed = raw.trim { it == ' ' }
        if (trimmed.isEmpty()) {
            return OmniboxInputResult.Empty
        }

        if (trimmed.equals("about:blank", ignoreCase = true)) {
            return OmniboxInputResult.Blank
        }

        // Cek trik backslash segera setelah nama skema (mis. https:\\evil.com)
        BACKSLASH_AFTER_SCHEME_REGEX.matchEntire(trimmed)?.let { match ->
            val scheme = match.groupValues[1].lowercase()
            return if (UrlSanitizer.isBlockedWebScheme(scheme)) {
                OmniboxInputResult.BlockedScheme(scheme)
            } else {
                OmniboxInputResult.Invalid(MalformedUrlReason.BACKSLASH_IN_AUTHORITY)
            }
        }

        // Cek skema eksplisit dengan "://"
        EXPLICIT_SCHEME_WITH_SLASHES_REGEX.matchEntire(trimmed)?.let { match ->
            val scheme = match.groupValues[1].lowercase()
            return when {
                scheme == "http" || scheme == "https" -> {
                    when (val outcome = UrlSanitizer.parseHttpOrHttpsUrl(trimmed)) {
                        is UrlSanitizer.ParseOutcome.Valid -> OmniboxInputResult.Navigate(
                            url = outcome.info.normalizedUrl,
                            explicitScheme = true,
                            explicitHttp = scheme == "http",
                        )
                        is UrlSanitizer.ParseOutcome.Invalid -> OmniboxInputResult.Invalid(outcome.reason)
                    }
                }
                UrlSanitizer.isBlockedWebScheme(scheme) -> OmniboxInputResult.BlockedScheme(scheme)
                scheme == "about" -> OmniboxInputResult.BlockedScheme("about")
                scheme in KNOWN_EXTERNAL_SCHEMES -> OmniboxInputResult.ExternalAppUri(trimmed, scheme)
                else -> OmniboxInputResult.Invalid(MalformedUrlReason.UNSUPPORTED_WEB_SCHEME)
            }
        }

        // Prioritaskan deteksi skema berbahaya / internal / eksternal dikenal SEBELUM deteksi host:port
        // agar tel:12345, sms:55512, javascript:12345, atau data:999 tidak pernah dikira host:port.
        SCHEME_NO_SLASH_REGEX.matchEntire(trimmed)?.let { match ->
            val scheme = match.groupValues[1].lowercase()
            val rest = match.groupValues[2]
            when {
                UrlSanitizer.isBlockedWebScheme(scheme) -> {
                    return OmniboxInputResult.BlockedScheme(scheme)
                }
                scheme == "about" -> {
                    return OmniboxInputResult.BlockedScheme("about")
                }
                scheme == "http" || scheme == "https" -> {
                    return OmniboxInputResult.Invalid(MalformedUrlReason.INVALID_SCHEME)
                }
                scheme in KNOWN_EXTERNAL_SCHEMES && rest.isNotEmpty() && !rest.startsWith(" ") -> {
                    return OmniboxInputResult.ExternalAppUri(trimmed, scheme)
                }
            }
        }

        // Jika tidak ada spasi dan authority tampak seperti host/IP/localhost, coba parse sebagai http://
        if (!trimmed.any { it == ' ' } && looksLikeDomainOrHost(trimmed)) {
            val candidate = "http://$trimmed"
            return when (val outcome = UrlSanitizer.parseHttpOrHttpsUrl(candidate)) {
                is UrlSanitizer.ParseOutcome.Valid -> OmniboxInputResult.Navigate(
                    url = outcome.info.normalizedUrl,
                    explicitScheme = false,
                    explicitHttp = false,
                )
                is UrlSanitizer.ParseOutcome.Invalid -> OmniboxInputResult.Invalid(outcome.reason)
            }
        }

        return OmniboxInputResult.Search(
            searchUrl = buildSearchUrl(trimmed, searchTemplate),
            query = trimmed,
        )
    }

    fun parseUrlInfo(url: String?): ParsedUrlInfo? {
        return (UrlSanitizer.parseHttpOrHttpsUrl(url) as? UrlSanitizer.ParseOutcome.Valid)?.info
    }

    fun buildSearchUrl(
        query: String,
        searchTemplate: String = DEFAULT_SEARCH_TEMPLATE,
    ): String {
        val safeTemplate = selectValidSearchTemplate(searchTemplate)
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name()).replace("+", "%20")
        return safeTemplate.replace("%s", encoded)
    }

    private fun selectValidSearchTemplate(template: String): String {
        if (!template.contains("%s")) return DEFAULT_SEARCH_TEMPLATE
        val probeUrl = template.replace("%s", "kestrel")
        val outcome = UrlSanitizer.parseHttpOrHttpsUrl(probeUrl)
        return if (outcome is UrlSanitizer.ParseOutcome.Valid && outcome.info.scheme == "https") {
            template
        } else {
            DEFAULT_SEARCH_TEMPLATE
        }
    }

    private fun looksLikeDomainOrHost(input: String): Boolean {
        val authorityEnd = input.indexOfAny(charArrayOf('/', '?', '#')).let {
            if (it >= 0) it else input.length
        }
        val authority = input.substring(0, authorityEnd)
        if (authority.isEmpty()) return false
        if (authority.contains('\\')) return true // arahkan ke parseHttpOrHttpsUrl agar ditolak eksplisit

        val hostPort = authority.substringAfterLast('@')
        if (hostPort.isEmpty()) return false

        if (hostPort.startsWith("[")) {
            val endBracket = hostPort.indexOf(']')
            if (endBracket <= 1) return false
            val ipv6Literal = hostPort.substring(0, endBracket + 1)
            val portRemainder = hostPort.substring(endBracket + 1)
            if (portRemainder.isNotEmpty()) {
                if (!portRemainder.startsWith(":")) return false
                val port = portRemainder.substring(1).toIntOrNull()
                if (port == null || port !in 1..65535) return false
            }
            return UrlSanitizer.isLikelyValidIpLiteral(ipv6Literal)
        }

        val colonIndex = hostPort.indexOf(':')
        val hostPart = (if (colonIndex >= 0) hostPort.substring(0, colonIndex) else hostPort).lowercase()
        val portPart = if (colonIndex >= 0) hostPort.substring(colonIndex + 1) else null

        if (portPart != null) {
            if (hostPort.indexOf(':', colonIndex + 1) >= 0) return false
            val port = portPart.toIntOrNull()
            if (port == null || port !in 1..65535) return false
        }

        val hostNoTrailingDot = if (hostPart.length > 1 && hostPart.endsWith('.')) {
            hostPart.dropLast(1)
        } else {
            hostPart
        }
        if (hostNoTrailingDot.isEmpty()) return false

        if (UrlSanitizer.isLocalDomainName(hostNoTrailingDot)) {
            return true
        }
        if (UrlSanitizer.parseIpv4Bytes(hostNoTrailingDot) != null) {
            return true
        }

        if (!hostNoTrailingDot.contains('.')) {
            // Host tunggal dengan port eksplisit (mis. "intranet:8080") tetap diperlakukan sebagai host,
            // namun tolak angka murni seperti "12:30" agar tetap menjadi query pencarian.
            val hasAsciiLetter = hostNoTrailingDot.any { it in 'a'..'z' }
            return portPart != null && hasAsciiLetter && SINGLE_LABEL_HOST_REGEX.matches(hostNoTrailingDot)
        }

        val labels = hostNoTrailingDot.split('.')
        if (labels.any { it.isEmpty() }) return false
        val tld = labels.last()
        return ASCII_TLD_REGEX.matches(tld)
    }
}
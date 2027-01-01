package app.kestrel.browser.security

import app.kestrel.browser.core.model.BlockedSchemeReason
import app.kestrel.browser.core.model.InsecureHttpReason
import app.kestrel.browser.core.model.MalformedUrlReason
import app.kestrel.browser.core.model.NavigationPolicyDecision
import app.kestrel.browser.core.model.ParsedUrlInfo
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.url.UrlSanitizer
import java.util.EnumMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single source of truth untuk kebijakan navigasi top-level, HTTPS-First, isolasi sesi HTTP/SSL,
 * serta gerbang skema berbahaya dan skema aplikasi eksternal.
 * Mendukung pembaruan runtime preferensi HTTPS-First tanpa perlu restart aplikasi.
 */
class PolicyEngine(
    val sslTrustPolicy: SslTrustPolicy = SslTrustPolicy(),
    httpsFirstEnabled: Boolean = true,
    strictLocalHttpConfirm: Boolean = true,
) {

    private val httpsFirstEnabledRef = AtomicBoolean(httpsFirstEnabled)
    private val strictLocalHttpConfirmRef = AtomicBoolean(strictLocalHttpConfirm)

    private val httpExceptionsBySession: Map<SessionType, MutableSet<String>> =
        EnumMap<SessionType, MutableSet<String>>(SessionType::class.java).apply {
            put(SessionType.NORMAL, ConcurrentHashMap.newKeySet())
            put(SessionType.PRIVATE, ConcurrentHashMap.newKeySet())
        }

    fun updateSettings(
        httpsFirstEnabled: Boolean,
        strictLocalHttpConfirm: Boolean,
    ) {
        httpsFirstEnabledRef.set(httpsFirstEnabled)
        strictLocalHttpConfirmRef.set(strictLocalHttpConfirm)
    }

    fun evaluateTopLevelNavigation(
        sessionType: SessionType,
        rawUrl: String?,
    ): NavigationPolicyDecision {
        if (rawUrl.isNullOrBlank()) {
            return NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.EMPTY_OR_BLANK)
        }
        if (rawUrl.length > UrlSanitizer.MAX_URL_LENGTH) {
            return NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.EXCEEDS_MAX_LENGTH)
        }
        if (UrlSanitizer.containsUnsafeControlOrBiDiChars(rawUrl)) {
            return NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.UNSAFE_CHARACTERS)
        }

        val trimmed = rawUrl.trim { it == ' ' }
        if (trimmed.isEmpty()) {
            return NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.EMPTY_OR_BLANK)
        }
        if (trimmed.equals(INTERNAL_START_PAGE_URI, ignoreCase = true)) {
            return NavigationPolicyDecision.OpenInternalStartPage
        }
        if (trimmed.equals("about:blank", ignoreCase = true)) {
            return NavigationPolicyDecision.AllowWebNavigation(
                url = "about:blank",
                upgradedFromHttp = false,
            )
        }

        val colonIndex = trimmed.indexOf(':')
        if (colonIndex <= 0) {
            return NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.INVALID_SCHEME)
        }

        val rawScheme = trimmed.substring(0, colonIndex)
        if (!SCHEME_REGEX.matches(rawScheme)) {
            return NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.INVALID_SCHEME)
        }
        val scheme = rawScheme.lowercase()
        val afterColon = trimmed.substring(colonIndex + 1)

        if (UrlSanitizer.isBlockedWebScheme(scheme)) {
            return NavigationPolicyDecision.BlockDangerousScheme(
                scheme = scheme,
                reason = BlockedSchemeReason.DANGEROUS_WEB_SCHEME,
            )
        }
        if (scheme == "about") {
            return NavigationPolicyDecision.BlockDangerousScheme(
                scheme = "about",
                reason = BlockedSchemeReason.INTERNAL_BROWSER_SCHEME,
            )
        }

        if (scheme == "http" || scheme == "https") {
            return when (val outcome = UrlSanitizer.parseHttpOrHttpsUrl(trimmed)) {
                is UrlSanitizer.ParseOutcome.Invalid -> NavigationPolicyDecision.RejectMalformed(outcome.reason)
                is UrlSanitizer.ParseOutcome.Valid -> {
                    val info = outcome.info
                    if (info.scheme == "https") {
                        NavigationPolicyDecision.AllowWebNavigation(
                            url = info.normalizedUrl,
                            upgradedFromHttp = false,
                        )
                    } else {
                        evaluateHttpNavigation(
                            sessionType = sessionType,
                            info = info,
                        )
                    }
                }
            }
        }

        if (afterColon.isEmpty()) {
            return NavigationPolicyDecision.RejectMalformed(MalformedUrlReason.INVALID_SCHEME)
        }

        return NavigationPolicyDecision.PromptExternalApp(
            rawUri = trimmed,
            scheme = scheme,
            displayTarget = extractExternalDisplayTarget(scheme, afterColon),
        )
    }

    fun onHttpsUpgradeFailed(
        sessionType: SessionType,
        originalHttpUrl: String,
    ): NavigationPolicyDecision {
        val outcome = UrlSanitizer.parseHttpOrHttpsUrl(originalHttpUrl)
        if (outcome !is UrlSanitizer.ParseOutcome.Valid || outcome.info.scheme != "http") {
            val reason = (outcome as? UrlSanitizer.ParseOutcome.Invalid)?.reason
                ?: MalformedUrlReason.UNSUPPORTED_WEB_SCHEME
            return NavigationPolicyDecision.RejectMalformed(reason)
        }

        val info = outcome.info
        val hostPortKey = UrlSanitizer.toHostPortKey(info)
        if (isHttpAllowedForSession(sessionType, hostPortKey)) {
            return NavigationPolicyDecision.AllowWebNavigation(
                url = info.normalizedUrl,
                upgradedFromHttp = false,
            )
        }

        return NavigationPolicyDecision.ConfirmInsecureHttp(
            httpUrl = info.normalizedUrl,
            host = info.displayHost,
            reason = InsecureHttpReason.HTTPS_UPGRADE_FAILED,
        )
    }

    fun allowHttpForSession(sessionType: SessionType, hostPortKey: String): Boolean {
        val normalizedKey = UrlSanitizer.normalizeHostPortKey(hostPortKey) ?: return false
        httpExceptionsBySession.getValue(sessionType).add(normalizedKey)
        return true
    }

    fun isHttpAllowedForSession(sessionType: SessionType, hostPortKey: String): Boolean {
        val normalizedKey = UrlSanitizer.normalizeHostPortKey(hostPortKey) ?: return false
        return httpExceptionsBySession.getValue(sessionType).contains(normalizedKey)
    }

    fun evaluateSubresourceScheme(url: String?): Boolean {
        if (url.isNullOrBlank() || url.length > UrlSanitizer.MAX_URL_LENGTH) return false
        if (UrlSanitizer.containsUnsafeControlOrBiDiChars(url)) return false

        val trimmed = url.trim { it == ' ' }
        val colonIndex = trimmed.indexOf(':')
        if (colonIndex <= 0) return false
        val scheme = trimmed.substring(0, colonIndex).lowercase()

        return when (scheme) {
            "https", "http" -> UrlSanitizer.parseHttpOrHttpsUrl(trimmed) is UrlSanitizer.ParseOutcome.Valid
            "data", "blob" -> trimmed.length > scheme.length + 1
            else -> false
        }
    }

    fun clearSession(sessionType: SessionType) {
        httpExceptionsBySession.getValue(sessionType).clear()
        sslTrustPolicy.clearSession(sessionType)
    }

    fun clearAllSessions() {
        httpExceptionsBySession.values.forEach { it.clear() }
        sslTrustPolicy.clearAll()
    }

    private fun evaluateHttpNavigation(
        sessionType: SessionType,
        info: ParsedUrlInfo,
    ): NavigationPolicyDecision {
        val hostPortKey = UrlSanitizer.toHostPortKey(info)
        if (isHttpAllowedForSession(sessionType, hostPortKey)) {
            return NavigationPolicyDecision.AllowWebNavigation(
                url = info.normalizedUrl,
                upgradedFromHttp = false,
            )
        }

        if (info.warnings.isLocalNetworkOrLoopback) {
            return if (strictLocalHttpConfirmRef.get()) {
                NavigationPolicyDecision.ConfirmInsecureHttp(
                    httpUrl = info.normalizedUrl,
                    host = info.displayHost,
                    reason = InsecureHttpReason.LOCAL_NETWORK_HTTP,
                )
            } else {
                NavigationPolicyDecision.AllowWebNavigation(
                    url = info.normalizedUrl,
                    upgradedFromHttp = false,
                )
            }
        }

        return if (httpsFirstEnabledRef.get()) {
            NavigationPolicyDecision.AllowWebNavigation(
                url = UrlSanitizer.buildHttpsUpgradeUrl(info),
                upgradedFromHttp = true,
                originalHttpUrl = info.normalizedUrl,
            )
        } else {
            NavigationPolicyDecision.AllowWebNavigation(
                url = info.normalizedUrl,
                upgradedFromHttp = false,
            )
        }
    }

    private fun extractExternalDisplayTarget(
        scheme: String,
        afterColon: String,
    ): String {
        val cleaned = afterColon.removePrefix("//")
        val target = cleaned.substringBefore('?').substringBefore('#').take(80)
        return if (target.isBlank()) "$scheme:" else "$scheme: $target"
    }

    companion object {
        const val INTERNAL_START_PAGE_URI = "kestrel://start"
        private val SCHEME_REGEX = Regex("""^[A-Za-z][A-Za-z0-9+.-]{0,31}$""")
    }
}
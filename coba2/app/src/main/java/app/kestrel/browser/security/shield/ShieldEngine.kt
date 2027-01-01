package app.kestrel.browser.security.shield

import app.kestrel.browser.core.model.SessionType
import java.util.EnumMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Inti pemblokir tracker/iklan Kestrel Shield (pure Kotlin JVM):
 * - Lock-free & bebas regex pada hot path `evaluateRequest` (dipanggil dari thread IO WebView).
 * - Allowlist per-situs terisolasi ketat antara SessionType.NORMAL dan SessionType.PRIVATE.
 * - Tidak melakukan logging URL/host dan tidak melakukan I/O disk.
 */
class ShieldEngine(
    initialMatcher: DomainMatcher = BuiltInShieldRules.buildDefaultMatcher(),
    initiallyEnabled: Boolean = true,
) {

    private val matcherRef = AtomicReference(initialMatcher)
    private val globalEnabled = AtomicBoolean(initiallyEnabled)

    private val allowlistBySession: Map<SessionType, MutableSet<String>> =
        EnumMap<SessionType, MutableSet<String>>(SessionType::class.java).apply {
            put(SessionType.NORMAL, ConcurrentHashMap.newKeySet())
            put(SessionType.PRIVATE, ConcurrentHashMap.newKeySet())
        }

    val isEnabledGlobally: Boolean
        get() = globalEnabled.get()

    fun setGlobalEnabled(enabled: Boolean) {
        globalEnabled.set(enabled)
    }

    fun updateMatcher(newMatcher: DomainMatcher) {
        matcherRef.set(newMatcher)
    }

    fun isSiteAllowlisted(sessionType: SessionType, host: String): Boolean {
        val normalized = DomainMatcher.normalizeHost(host) ?: return false
        return allowlistBySession.getValue(sessionType).contains(normalized)
    }

    fun setSiteAllowlisted(sessionType: SessionType, host: String, allowed: Boolean): Boolean {
        val normalized = DomainMatcher.normalizeHost(host) ?: return false
        val set = allowlistBySession.getValue(sessionType)
        if (allowed) {
            set.add(normalized)
        } else {
            set.remove(normalized)
        }
        return true
    }

    fun clearSession(sessionType: SessionType) {
        allowlistBySession.getValue(sessionType).clear()
    }

    fun clearAllSessions() {
        allowlistBySession.values.forEach { it.clear() }
    }

    /**
     * Hot path yang dipanggil di background thread WebView (`shouldInterceptRequest`).
     * Wajib bebas alokasi regex, bebas lock berat, bebas I/O, dan bebas logging.
     */
    fun evaluateRequest(
        sessionType: SessionType,
        pageUrl: String?,
        requestUrl: String?,
        isMainFrame: Boolean,
    ): ShieldDecision {
        if (isMainFrame) return ShieldDecision.Allow
        if (!globalEnabled.get()) return ShieldDecision.Allow
        if (requestUrl.isNullOrBlank()) return ShieldDecision.Allow

        val requestHost = extractHttpHostFast(requestUrl) ?: return ShieldDecision.Allow

        if (!pageUrl.isNullOrBlank()) {
            val pageHost = extractHttpHostFast(pageUrl)
            if (pageHost != null) {
                if (pageHost in allowlistBySession.getValue(sessionType)) {
                    return ShieldDecision.Allow
                }
                if (DomainMatcher.areSameSite(pageHost, requestHost)) {
                    return ShieldDecision.Allow
                }
            }
        }

        val match = matcherRef.get().findBlockMatchNormalized(requestHost) ?: return ShieldDecision.Allow
        return ShieldDecision.Block(
            matchedDomain = match.domain,
            category = match.category,
        )
    }

    internal fun extractHttpHostFast(url: String): String? {
        val len = url.length
        var start = 0
        while (start < len && url[start] <= ' ') start++
        val remaining = len - start

        val authorityStart = when {
            remaining > 8 && url.regionMatches(start, "https://", 0, 8, ignoreCase = true) -> start + 8
            remaining > 7 && url.regionMatches(start, "http://", 0, 7, ignoreCase = true) -> start + 7
            else -> return null
        }

        var authorityEnd = authorityStart
        while (authorityEnd < len) {
            val ch = url[authorityEnd]
            if (ch == '/' || ch == '?' || ch == '#') break
            authorityEnd++
        }
        if (authorityEnd <= authorityStart) return null

        var hostStart = authorityStart
        for (i in authorityStart until authorityEnd) {
            if (url[i] == '@') {
                hostStart = i + 1
            }
        }
        if (hostStart >= authorityEnd) return null

        val hostEnd = if (url[hostStart] == '[') {
            val closeBracket = url.indexOf(']', hostStart + 1)
            if (closeBracket < 0 || closeBracket >= authorityEnd) return null
            closeBracket + 1
        } else {
            var colonPos = -1
            for (i in hostStart until authorityEnd) {
                if (url[i] == ':') {
                    colonPos = i
                    break
                }
            }
            if (colonPos >= 0) colonPos else authorityEnd
        }

        if (hostEnd <= hostStart) return null
        return DomainMatcher.normalizeHost(url.substring(hostStart, hostEnd))
    }
}
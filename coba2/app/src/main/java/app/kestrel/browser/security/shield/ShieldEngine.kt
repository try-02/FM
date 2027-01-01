package app.kestrel.browser.security.shield

import app.kestrel.browser.core.model.SessionType
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Inti pemblokir tracker/iklan Kestrel Shield (pure Kotlin JVM):
 * - Lock-free & bebas regex pada hot path `evaluateRequest` (dipanggil dari thread IO WebView).
 * - Allowlist NORMAL memakai snapshot set immutable via AtomicReference sehingga `replaceAllowlist`
 *   berlangsung atomik tanpa celah kosong.
 * - Allowlist PRIVATE terpisah ketat di RAM saja; `replaceAllowlist` menolak SessionType.PRIVATE.
 */
class ShieldEngine(
    initialMatcher: DomainMatcher = BuiltInShieldRules.buildDefaultMatcher(),
    initiallyEnabled: Boolean = true,
) {

    private val matcherRef = AtomicReference(initialMatcher)
    private val globalEnabled = AtomicBoolean(initiallyEnabled)

    private val normalAllowlistRef = AtomicReference<Set<String>>(emptySet())
    private val privateAllowlist: MutableSet<String> = ConcurrentHashMap.newKeySet()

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
        return when (sessionType) {
            SessionType.NORMAL -> normalized in normalAllowlistRef.get()
            SessionType.PRIVATE -> normalized in privateAllowlist
        }
    }

    fun setSiteAllowlisted(sessionType: SessionType, host: String, allowed: Boolean): Boolean {
        val normalized = DomainMatcher.normalizeHost(host) ?: return false
        when (sessionType) {
            SessionType.NORMAL -> {
                normalAllowlistRef.updateAndGet { current ->
                    if (allowed) {
                        if (normalized in current) current else current + normalized
                    } else {
                        if (normalized !in current) current else current - normalized
                    }
                }
            }
            SessionType.PRIVATE -> {
                if (allowed) {
                    privateAllowlist.add(normalized)
                } else {
                    privateAllowlist.remove(normalized)
                }
            }
        }
        return true
    }

    /**
     * Sinkronisasi daftar host pengecualian persisten dari database ke memori.
     * Invariant keras: menolak SessionType.PRIVATE agar data persisten tidak pernah bocor ke sesi privat.
     */
    fun replaceAllowlist(sessionType: SessionType, hosts: Iterable<String>) {
        if (sessionType != SessionType.NORMAL) {
            return
        }
        val nextSet = LinkedHashSet<String>()
        for (rawHost in hosts) {
            DomainMatcher.normalizeHost(rawHost)?.let { nextSet.add(it) }
        }
        normalAllowlistRef.set(nextSet)
    }

    fun clearSession(sessionType: SessionType) {
        when (sessionType) {
            SessionType.NORMAL -> normalAllowlistRef.set(emptySet())
            SessionType.PRIVATE -> privateAllowlist.clear()
        }
    }

    fun clearAllSessions() {
        normalAllowlistRef.set(emptySet())
        privateAllowlist.clear()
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
                val isAllowlisted = when (sessionType) {
                    SessionType.NORMAL -> pageHost in normalAllowlistRef.get()
                    SessionType.PRIVATE -> pageHost in privateAllowlist
                }
                if (isAllowlisted) {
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
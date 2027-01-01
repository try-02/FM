package app.kestrel.browser.security

import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.url.UrlSanitizer
import java.util.EnumMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Menyimpan persetujuan bypass error SSL sementara hanya di memori (session-scoped).
 * Terisolasi penuh antara SessionType.NORMAL dan SessionType.PRIVATE dan tidak pernah
 * menuliskan host atau URL ke penyimpanan persisten atau log.
 */
class SslTrustPolicy {

    private val bypassesBySession: Map<SessionType, MutableSet<String>> =
        EnumMap<SessionType, MutableSet<String>>(SessionType::class.java).apply {
            put(SessionType.NORMAL, ConcurrentHashMap.newKeySet())
            put(SessionType.PRIVATE, ConcurrentHashMap.newKeySet())
        }

    fun shouldBypass(sessionType: SessionType, hostPortKey: String): Boolean {
        val normalizedKey = UrlSanitizer.normalizeHostPortKey(hostPortKey) ?: return false
        return bypassesBySession.getValue(sessionType).contains(normalizedKey)
    }

    fun grantSessionBypass(sessionType: SessionType, hostPortKey: String): Boolean {
        val normalizedKey = UrlSanitizer.normalizeHostPortKey(hostPortKey) ?: return false
        bypassesBySession.getValue(sessionType).add(normalizedKey)
        return true
    }

    fun clearSession(sessionType: SessionType) {
        bypassesBySession.getValue(sessionType).clear()
    }

    fun clearAll() {
        bypassesBySession.values.forEach { it.clear() }
    }
}
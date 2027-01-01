package app.kestrel.browser.security.shield

enum class ShieldRuleCategory {
    ADVERTISING,
    ANALYTICS,
    SOCIAL_TRACKER,
    FINGERPRINTING_REPLAY,
}

data class ShieldRuleEntry(
    val domain: String,
    val category: ShieldRuleCategory,
)

sealed interface ShieldDecision {
    data object Allow : ShieldDecision

    data class Block(
        val matchedDomain: String,
        val category: ShieldRuleCategory,
    ) : ShieldDecision
}

/**
 * Statistik pemblokiran per-tab di RAM saja (tidak pernah ditulis ke disk).
 */
data class ShieldHostStats(
    val blockedCount: Int = 0,
    val blockedHosts: List<String> = emptyList(),
) {
    companion object {
        const val MAX_DISPLAY_HOSTS = 12
    }
}
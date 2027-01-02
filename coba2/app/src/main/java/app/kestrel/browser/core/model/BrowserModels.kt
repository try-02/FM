package app.kestrel.browser.core.model

import java.util.UUID

@JvmInline
value class TabId(val value: String) {
    init {
        require(value.isNotBlank()) { "TabId must not be blank" }
    }

    companion object {
        fun create(): TabId = TabId(UUID.randomUUID().toString())
    }
}

enum class SessionType {
    NORMAL,
    PRIVATE,
}

enum class ConnectionSecurityState {
    NEUTRAL_START_PAGE,
    SECURE_HTTPS,
    INSECURE_HTTP,
    SSL_ERROR_BLOCKED,
    SSL_BYPASS_ACTIVE,
    SAFE_BROWSING_BLOCKED,
}

enum class SslErrorReason {
    EXPIRED,
    NOT_YET_VALID,
    ID_MISMATCH,
    UNTRUSTED_CA,
    DATE_INVALID,
    INVALID,
    UNKNOWN,
}

enum class EngineLoadError {
    OFFLINE,
    DNS_FAILED,
    TIMEOUT,
    CONNECTION_REFUSED,
    TLS_FAILED,
    RENDERER_CRASHED,
    BLOCKED_POLICY,
    UNKNOWN,
}

enum class WebPermissionKind {
    CAMERA,
    MICROPHONE,
    GEOLOCATION,
    PROTECTED_MEDIA,
    MIDI,
    LOCAL_NETWORK,
}

/**
 * Status Find in Page per-tab. RAM saja, pure Kotlin (aman untuk unit test JVM).
 * [activeMatchNumber] bersifat 1-based untuk tampilan; 0 berarti belum ada match aktif.
 */
data class FindInPageState(
    val query: String = "",
    val activeMatchNumber: Int = 0,
    val numberOfMatches: Int = 0,
    val isDoneCounting: Boolean = false,
) {
    companion object {
        const val MAX_QUERY_LENGTH = 200
    }
}

enum class ReaderBlockType {
    HEADING_2,
    HEADING_3,
    PARAGRAPH,
    LIST_ITEM,
    QUOTE,
}

data class ReaderBlock(
    val type: ReaderBlockType,
    val text: String,
)

/**
 * Artikel Reader Mode: 100% RAM per-tab, tidak pernah ditulis ke Room/DataStore.
 * Seluruh teks sudah disanitasi (kontrol/BiDi dibuang, panjang dibatasi) oleh ReaderModeParser.
 */
data class ReaderArticle(
    val sourceUrl: String,
    val host: String,
    val title: String,
    val byline: String?,
    val siteName: String?,
    val blocks: List<ReaderBlock>,
    val wordCount: Int,
    val estimatedReadMinutes: Int,
)

data class UrlWarnings(
    val hasUserInfo: Boolean = false,
    val isPunycodeOrNonAsciiHost: Boolean = false,
    val isIpLiteral: Boolean = false,
    val isLocalNetworkOrLoopback: Boolean = false,
    val hasMixedOrSuspiciousChars: Boolean = false,
) {
    val hasAnyWarning: Boolean
        get() = hasUserInfo ||
            isPunycodeOrNonAsciiHost ||
            isIpLiteral ||
            isLocalNetworkOrLoopback ||
            hasMixedOrSuspiciousChars
}

data class ParsedUrlInfo(
    val normalizedUrl: String,
    val scheme: String,
    val host: String,
    val port: Int?,
    val displayHost: String,
    val warnings: UrlWarnings,
)

enum class InsecureHttpReason {
    HTTPS_UPGRADE_FAILED,
    LOCAL_NETWORK_HTTP,
    EXPLICIT_HTTP_CONFIRMATION,
}

enum class BlockedSchemeReason {
    DANGEROUS_WEB_SCHEME,
    INTERNAL_BROWSER_SCHEME,
}

enum class MalformedUrlReason {
    EMPTY_OR_BLANK,
    EXCEEDS_MAX_LENGTH,
    UNSAFE_CHARACTERS,
    BACKSLASH_IN_AUTHORITY,
    INVALID_SCHEME,
    MISSING_OR_INVALID_HOST,
    INVALID_PORT,
    UNSUPPORTED_WEB_SCHEME,
}

sealed interface NavigationPolicyDecision {
    data class AllowWebNavigation(
        val url: String,
        val upgradedFromHttp: Boolean = false,
        val originalHttpUrl: String? = null,
    ) : NavigationPolicyDecision

    data class ConfirmInsecureHttp(
        val httpUrl: String,
        val host: String,
        val reason: InsecureHttpReason,
    ) : NavigationPolicyDecision

    data class BlockDangerousScheme(
        val scheme: String,
        val reason: BlockedSchemeReason,
    ) : NavigationPolicyDecision

    data class PromptExternalApp(
        val rawUri: String,
        val scheme: String,
        val displayTarget: String,
    ) : NavigationPolicyDecision

    data object OpenInternalStartPage : NavigationPolicyDecision

    data class RejectMalformed(
        val reason: MalformedUrlReason,
    ) : NavigationPolicyDecision
}

sealed interface OmniboxInputResult {
    data object Empty : OmniboxInputResult

    data object Blank : OmniboxInputResult

    data class Navigate(
        val url: String,
        val explicitScheme: Boolean,
        val explicitHttp: Boolean,
    ) : OmniboxInputResult

    data class Search(
        val searchUrl: String,
        val query: String,
    ) : OmniboxInputResult

    data class BlockedScheme(
        val scheme: String,
    ) : OmniboxInputResult

    data class ExternalAppUri(
        val rawUri: String,
        val scheme: String,
    ) : OmniboxInputResult

    data class Invalid(
        val reason: MalformedUrlReason,
    ) : OmniboxInputResult
}

data class WebCapabilitySnapshot(
    val providerPackage: String? = null,
    val versionName: String? = null,
    val multiProfile: Boolean = false,
    val safeBrowsingEnable: Boolean = false,
    val startSafeBrowsing: Boolean = false,
    val webViewNavigate: Boolean = false,
    val documentStartScript: Boolean = false,
    val httpCacheQuota: Boolean = false,
    val userAgentMetadata: Boolean = false,
    val downloadFaviconsToggle: Boolean = false,
    val startupWebView: Boolean = false,
)
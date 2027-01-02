package app.kestrel.browser.engine.contract

import android.view.ViewGroup
import app.kestrel.browser.core.model.BlockedSchemeReason
import app.kestrel.browser.core.model.ConnectionSecurityState
import app.kestrel.browser.core.model.EngineLoadError
import app.kestrel.browser.core.model.FindInPageState
import app.kestrel.browser.core.model.InsecureHttpReason
import app.kestrel.browser.core.model.MalformedUrlReason
import app.kestrel.browser.core.model.ReaderArticle
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.SslErrorReason
import app.kestrel.browser.core.model.TabId
import app.kestrel.browser.core.model.UrlWarnings
import app.kestrel.browser.core.model.UserPreferences
import app.kestrel.browser.core.model.WebCapabilitySnapshot
import app.kestrel.browser.core.model.WebPermissionKind
import app.kestrel.browser.security.shield.ShieldHostStats
import kotlinx.coroutines.flow.StateFlow

enum class TabLifecycleState {
    ACTIVE,
    WARM,
    DISCARDED,
}

/** Kegagalan ringan Reader Mode yang wajib dilaporkan jujur ke pengguna lewat Snackbar. */
enum class ReaderModeError {
    UNSUPPORTED_PAGE,
    JS_DISABLED,
}

/** Kegagalan ringan permintaan unduhan yang wajib dilaporkan jujur lewat Snackbar. */
enum class DownloadNotice {
    UNSUPPORTED_LINK,
}

/**
 * Permintaan unduhan yang sudah disanitasi. Pure Kotlin (aman untuk unit test JVM):
 * tidak memuat WebView, CookieManager, Uri, maupun nilai cookie.
 * [isInsecureHttp] = true berarti HTTP belum diizinkan sesi ini dan butuh konfirmasi eksplisit.
 */
data class DownloadRequest(
    val url: String,
    val fileName: String,
    val mimeType: String,
    val contentLength: Long,
    val userAgent: String?,
    val sessionType: SessionType,
    val isPrivateProfileIsolated: Boolean,
    val sourceHost: String,
    val isPotentiallyDangerous: Boolean,
    val isInsecureHttp: Boolean,
)

data class ClearBrowsingDataOptions(
    val clearHistory: Boolean = false,
    val clearNormalCookiesAndSiteData: Boolean = false,
    val clearBookmarks: Boolean = false,
    val clearNormalSiteSettings: Boolean = false,
    val clearPrivateTabs: Boolean = false,
)

data class SslErrorChallenge(
    val hostPortKey: String,
    val host: String,
    val reason: SslErrorReason,
)

data class HttpWarningChallenge(
    val httpUrl: String,
    val host: String,
    val reason: InsecureHttpReason,
)

data class ExternalAppPrompt(
    val rawUri: String,
    val scheme: String,
    val displayTarget: String,
)

data class PermissionPrompt(
    val id: String,
    val originKey: String,
    val host: String,
    val kinds: List<WebPermissionKind>,
)

data class EngineErrorState(
    val error: EngineLoadError,
    val failingUrl: String?,
    val displayHost: String,
    val canRetry: Boolean,
)

sealed interface BlockedNotice {
    data class SchemeBlocked(
        val scheme: String,
        val reason: BlockedSchemeReason,
    ) : BlockedNotice

    data class MalformedRejected(
        val reason: MalformedUrlReason,
    ) : BlockedNotice
}

data class TabNavigationSnapshot(
    val tabId: TabId,
    val sessionType: SessionType,
    val lifecycleState: TabLifecycleState = TabLifecycleState.ACTIVE,
    val isPrivateProfileIsolated: Boolean = true,
    val isOnStartPage: Boolean = true,
    val currentUrl: String = "",
    val displayHost: String = "",
    val title: String = "",
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val securityState: ConnectionSecurityState = ConnectionSecurityState.NEUTRAL_START_PAGE,
    val urlWarnings: UrlWarnings = UrlWarnings(),
    val isShieldActiveForSite: Boolean = true,
    val shieldStats: ShieldHostStats = ShieldHostStats(),
    val pendingSslError: SslErrorChallenge? = null,
    val pendingHttpWarning: HttpWarningChallenge? = null,
    val pendingExternalApp: ExternalAppPrompt? = null,
    val pendingPermission: PermissionPrompt? = null,
    val blockedNotice: BlockedNotice? = null,
    val loadError: EngineErrorState? = null,
    val isRendererDead: Boolean = false,
    val isDesktopMode: Boolean = false,
    val isFullscreen: Boolean = false,
    val findInPageState: FindInPageState? = null,
    val readerArticle: ReaderArticle? = null,
    val isReaderModeLoading: Boolean = false,
    val readerModeError: ReaderModeError? = null,
    val pendingDownload: DownloadRequest? = null,
    val downloadNotice: DownloadNotice? = null,
)

interface WebTabSession {
    val tabId: TabId
    val sessionType: SessionType
    val lifecycleState: TabLifecycleState
    val state: StateFlow<TabNavigationSnapshot>

    fun loadInput(rawInput: String)
    fun loadUrlDirect(url: String)
    fun reload()
    fun stopLoading()
    fun goBack(): Boolean
    fun goForward(): Boolean
    fun goToStartPage()
    fun setShieldEnabledForCurrentSite(enabled: Boolean)
    fun applyPreferences(
        javaScriptEnabled: Boolean,
        thirdPartyCookiesBlocked: Boolean,
        safeBrowsingEnabled: Boolean,
    )
    fun clearInMemoryWebStateForNormal()

    fun proceedPastSslError()
    fun cancelSslError()
    fun proceedInsecureHttp()
    fun cancelInsecureHttp()

    fun resolvePermission(promptId: String, granted: Boolean)
    fun dismissExternalAppPrompt()
    fun dismissBlockedNotice()
    fun recoverFromRendererCrash()

    fun setDesktopMode(enabled: Boolean)

    fun startFindInPage()

    fun updateFindQuery(rawQuery: String)

    fun findNext(forward: Boolean)

    fun closeFindInPage()

    fun isContentAtTop(): Boolean

    fun exitFullscreen()

    fun attachFullscreenHost(container: ViewGroup)

    fun detachFullscreenHost()

    fun openReaderMode()

    fun closeReaderMode()

    fun consumeReaderModeError()

    fun consumePendingDownload()

    fun consumeDownloadNotice()

    fun attachToHost(container: ViewGroup)
    fun detachFromHost()
    fun onPause()
    fun onResume()
    fun suspendToDiscarded()
    fun restoreIfDiscarded()
    fun destroy()
}

interface BrowserEngine {
    val capabilities: WebCapabilitySnapshot
    val isPrivateProfileIsolated: Boolean

    fun warmupAsync()
    fun updatePreferences(prefs: UserPreferences)
    fun createSession(
        tabId: TabId,
        sessionType: SessionType,
        onOpenNewTabRequested: ((url: String, sessionType: SessionType) -> Unit)? = null,
    ): WebTabSession
    fun clearSessionData(sessionType: SessionType)
    fun clearNormalCookiesAndSiteData()

    /**
     * Mengambil header Cookie untuk unduhan dari profil sesi yang benar.
     * Mengembalikan String (bukan CookieManager) agar kontrak tetap bebas tipe WebView.
     */
    fun resolveCookieHeader(
        sessionType: SessionType,
        isProfileIsolated: Boolean,
        url: String,
    ): String?
}
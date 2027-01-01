package app.kestrel.browser.engine.webview

import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.WebPermissionKind
import app.kestrel.browser.core.url.UrlClassifier
import app.kestrel.browser.core.url.UrlSanitizer
import app.kestrel.browser.engine.contract.PermissionPrompt
import java.util.UUID

/**
 * WebChromeClient hardened dengan broker izin berantrean (satu aktif per tab):
 * - Default DENY apabila tab tidak aktif, origin bukan HTTP/HTTPS valid, atau resource tidak dikenal.
 * - Seluruh PermissionRequest & GeolocationPermissions.Callback yang menggantung otomatis ditolak
 *   saat navigasi baru, detach, hide/cancel, atau destroy.
 * - Popup window (onCreateWindow) & JS modal dialog (alert/confirm/prompt) diblokir aman di Fase 1.
 */
class KestrelWebChromeClient(
    private val callbacks: Callbacks,
    private val isSessionAttachedAndActive: () -> Boolean,
) : WebChromeClient() {

    interface Callbacks {
        fun onProgressChanged(progress: Int)
        fun onTitleReceived(title: String)
        fun onPermissionPromptChanged(prompt: PermissionPrompt?)
    }

    private sealed interface PendingPermissionEntry {
        val prompt: PermissionPrompt

        data class WebResourcePermission(
            val request: PermissionRequest,
            val resourcesToGrant: Array<String>,
            override val prompt: PermissionPrompt,
        ) : PendingPermissionEntry

        data class GeolocationPermission(
            val rawOrigin: String,
            val callback: GeolocationPermissions.Callback,
            override val prompt: PermissionPrompt,
        ) : PendingPermissionEntry
    }

    private val pendingQueue = ArrayDeque<PendingPermissionEntry>()

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        callbacks.onProgressChanged(newProgress.coerceIn(0, 100))
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        val cleaned = title?.trim().orEmpty()
        if (cleaned.isNotEmpty() && !cleaned.equals("about:blank", ignoreCase = true)) {
            callbacks.onTitleReceived(cleaned)
        }
    }

    override fun onPermissionRequest(request: PermissionRequest?) {
        if (request == null) return
        if (!isSessionAttachedAndActive()) {
            KestrelLog.d(TAG) { "Denied WebView permission request while tab inactive" }
            denySafely(request)
            return
        }

        val originKey = UrlSanitizer.extractOriginKey(request.origin?.toString())
        if (originKey == null) {
            KestrelLog.w(TAG) { "Denied WebView permission request with invalid/non-HTTP(S) origin" }
            denySafely(request)
            return
        }

        val mappedKinds = mutableListOf<WebPermissionKind>()
        val resourcesToGrant = mutableListOf<String>()
        for (res in request.resources.orEmpty()) {
            val kind = when (res) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> WebPermissionKind.CAMERA
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> WebPermissionKind.MICROPHONE
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> WebPermissionKind.PROTECTED_MEDIA
                PermissionRequest.RESOURCE_MIDI_SYSEX -> WebPermissionKind.MIDI
                else -> null
            }
            if (kind != null) {
                if (kind !in mappedKinds) {
                    mappedKinds.add(kind)
                }
                resourcesToGrant.add(res)
            }
        }

        if (mappedKinds.isEmpty()) {
            KestrelLog.d(TAG) { "Denied unknown WebView permission resources" }
            denySafely(request)
            return
        }

        val displayHost = UrlClassifier.parseUrlInfo(originKey)?.displayHost ?: originKey
        val prompt = PermissionPrompt(
            id = UUID.randomUUID().toString(),
            originKey = originKey,
            host = displayHost,
            kinds = mappedKinds,
        )

        pendingQueue.addLast(
            PendingPermissionEntry.WebResourcePermission(
                request = request,
                resourcesToGrant = resourcesToGrant.toTypedArray(),
                prompt = prompt,
            ),
        )
        notifyHeadPrompt()
    }

    override fun onPermissionRequestCanceled(request: PermissionRequest?) {
        if (request == null) return
        val removed = pendingQueue.removeAll { entry ->
            entry is PendingPermissionEntry.WebResourcePermission && entry.request === request
        }
        if (removed) {
            notifyHeadPrompt()
        }
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback?,
    ) {
        if (callback == null) return
        if (!isSessionAttachedAndActive()) {
            KestrelLog.d(TAG) { "Denied geolocation request while tab inactive" }
            invokeGeoSafely(callback, origin, allowed = false)
            return
        }

        val originKey = UrlSanitizer.extractOriginKey(origin)
        if (originKey == null || origin == null) {
            KestrelLog.w(TAG) { "Denied geolocation request with invalid/non-HTTP(S) origin" }
            invokeGeoSafely(callback, origin, allowed = false)
            return
        }

        val displayHost = UrlClassifier.parseUrlInfo(originKey)?.displayHost ?: originKey
        val prompt = PermissionPrompt(
            id = UUID.randomUUID().toString(),
            originKey = originKey,
            host = displayHost,
            kinds = listOf(WebPermissionKind.GEOLOCATION),
        )

        pendingQueue.addLast(
            PendingPermissionEntry.GeolocationPermission(
                rawOrigin = origin,
                callback = callback,
                prompt = prompt,
            ),
        )
        notifyHeadPrompt()
    }

    override fun onGeolocationPermissionsHidePrompt() {
        val removed = pendingQueue.removeAll { entry ->
            entry is PendingPermissionEntry.GeolocationPermission
        }
        if (removed) {
            notifyHeadPrompt()
        }
    }

    fun resolvePermission(promptId: String, granted: Boolean) {
        val index = pendingQueue.indexOfFirst { it.prompt.id == promptId }
        if (index < 0) return

        val entry = pendingQueue.removeAt(index)
        val allowNow = granted && isSessionAttachedAndActive()

        when (entry) {
            is PendingPermissionEntry.WebResourcePermission -> {
                if (allowNow) {
                    try {
                        entry.request.grant(entry.resourcesToGrant)
                    } catch (t: Throwable) {
                        KestrelLog.w(TAG, t) { "Failed to grant WebView PermissionRequest" }
                    }
                } else {
                    denySafely(entry.request)
                }
            }
            is PendingPermissionEntry.GeolocationPermission -> {
                // Phase 1: selalu retain=false (Izinkan Sekali, tidak disimpan lintas sesi)
                invokeGeoSafely(entry.callback, entry.rawOrigin, allowed = allowNow)
            }
        }
        notifyHeadPrompt()
    }

    fun denyAndClearAllPendingPermissions() {
        if (pendingQueue.isEmpty()) return
        val snapshot = pendingQueue.toList()
        pendingQueue.clear()

        for (entry in snapshot) {
            when (entry) {
                is PendingPermissionEntry.WebResourcePermission -> denySafely(entry.request)
                is PendingPermissionEntry.GeolocationPermission -> {
                    invokeGeoSafely(entry.callback, entry.rawOrigin, allowed = false)
                }
            }
        }
        notifyHeadPrompt()
    }

    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: android.os.Message?,
    ): Boolean {
        // Fase 1 single-tab: tolak seluruh popup agar tidak membajak tab aktif atau membocorkan WebView.
        // Multi-tab popup routing akan disambungkan ke TabManager di Fase 2.
        return false
    }

    override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
        result?.cancel()
        return true
    }

    override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
        result?.cancel()
        return true
    }

    override fun onJsPrompt(
        view: WebView?,
        url: String?,
        message: String?,
        defaultValue: String?,
        result: JsPromptResult?,
    ): Boolean {
        result?.cancel()
        return true
    }

    private fun notifyHeadPrompt() {
        callbacks.onPermissionPromptChanged(pendingQueue.firstOrNull()?.prompt)
    }

    private fun denySafely(request: PermissionRequest) {
        try {
            request.deny()
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to deny WebView PermissionRequest" }
        }
    }

    private fun invokeGeoSafely(
        callback: GeolocationPermissions.Callback,
        origin: String?,
        allowed: Boolean,
    ) {
        try {
            callback.invoke(origin, allowed, false)
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to invoke GeolocationPermissions.Callback" }
        }
    }

    private companion object {
        const val TAG = "KestrelWebChromeClient"
    }
}
package app.kestrel.browser.engine.webview

import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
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
import java.lang.ref.WeakReference
import java.util.UUID

/**
 * WebChromeClient hardened dengan broker izin berantrean dan routing tautan target="_blank" aman:
 * - Default DENY apabila tab tidak aktif, origin bukan HTTP/HTTPS valid, atau resource tidak dikenal.
 * - `onCreateWindow`: memblokir popup tanpa user gesture (`!isUserGesture`) serta tidak pernah membuat
 *   WebView yatim (`return false`); tautan anchor dengan href valid diteruskan ke tab baru.
 *   (Popup JS murni tanpa anchor href belum didukung hingga dukungan multi-window Fase 5.)
 */
class KestrelWebChromeClient(
    private val callbacks: Callbacks,
    private val isSessionAttachedAndActive: () -> Boolean,
    private val onOpenNewTabRequested: ((url: String) -> Unit)? = null,
) : WebChromeClient() {

    interface Callbacks {
        fun onProgressChanged(progress: Int)
        fun onTitleReceived(title: String)
        fun onPermissionPromptChanged(prompt: PermissionPrompt?)

        fun onShowFullscreenView(view: View, callback: WebChromeClient.CustomViewCallback)

        fun onHideFullscreenView()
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

    private class FocusNodeHrefHandler : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (msg.what != MSG_FOCUS_NODE_HREF) return
            val clientRef = msg.obj as? WeakReference<*> ?: return
            val client = clientRef.get() as? KestrelWebChromeClient ?: return
            client.handleFocusNodeHref(msg)
        }
    }

    private val pendingQueue = ArrayDeque<PendingPermissionEntry>()
    private val hrefHandler = FocusNodeHrefHandler()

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
                invokeGeoSafely(entry.callback, entry.rawOrigin, allowed = allowNow)
            }
        }
        notifyHeadPrompt()
    }

    fun denyAndClearAllPendingPermissions() {
        hrefHandler.removeMessages(MSG_FOCUS_NODE_HREF)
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
        resultMsg: Message?,
    ): Boolean {
        if (!isUserGesture || view == null || resultMsg == null || !isSessionAttachedAndActive()) {
            KestrelLog.d(TAG) { "Blocked popup window without user gesture or active tab" }
            return false
        }

        val openTabCallback = onOpenNewTabRequested ?: return false

        val hitTest = try {
            view.hitTestResult
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed reading HitTestResult in onCreateWindow" }
            null
        }

        if (hitTest != null && hitTest.type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
            val safeHref = UrlSanitizer.sanitizeIncomingExternalUrl(hitTest.extra)
            if (safeHref != null) {
                openTabCallback(safeHref)
                return false
            }
        }

        // Untuk SRC_IMAGE_ANCHOR_TYPE atau anchor terfokus, kirim WeakReference(this) agar tidak
        // terkena premature GC sementara mencegah leak referensi WebChromeClient.
        val hrefMessage = hrefHandler.obtainMessage(MSG_FOCUS_NODE_HREF, WeakReference(this))
        try {
            view.requestFocusNodeHref(hrefMessage)
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "requestFocusNodeHref threw exception" }
        }

        // Selalu kembalikan false agar tidak pernah membuat child WebView yatim.
        return false
    }

    override fun onShowCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
        if (view == null || callback == null) {
            KestrelLog.d(TAG) { "Ignored fullscreen request without view or callback" }
            if (callback != null) {
                try {
                    callback.onCustomViewHidden()
                } catch (t: Throwable) {
                    KestrelLog.w(TAG, t) { "Failed dismissing invalid fullscreen request" }
                }
            }
            return
        }
        if (!isSessionAttachedAndActive()) {
            KestrelLog.d(TAG) { "Denied fullscreen video while tab inactive" }
            try {
                callback.onCustomViewHidden()
            } catch (t: Throwable) {
                KestrelLog.w(TAG, t) { "Failed dismissing inactive fullscreen request" }
            }
            return
        }
        callbacks.onShowFullscreenView(view, callback)
    }

    override fun onHideCustomView() {
        callbacks.onHideFullscreenView()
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

    private fun handleFocusNodeHref(msg: Message) {
        if (!isSessionAttachedAndActive()) return
        val openTabCallback = onOpenNewTabRequested ?: return
        val rawHref = msg.data?.getString("url")
        val safeHref = UrlSanitizer.sanitizeIncomingExternalUrl(rawHref) ?: return
        openTabCallback(safeHref)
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
        const val MSG_FOCUS_NODE_HREF = 1001
    }
}
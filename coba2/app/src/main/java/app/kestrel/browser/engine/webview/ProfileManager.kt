package app.kestrel.browser.engine.webview

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.SessionType
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pengelola isolasi profil WebView berbasis androidx.webkit ProfileStore.
 *
 * - Untuk SessionType.PRIVATE: apabila WebViewFeature.MULTI_PROFILE didukung, WebView dikaitkan ke
 *   profil terpisah `kestrel_private` sebelum menyentuh WebSettings/navigasi.
 * - Menggunakan penghitung internal `activePrivateWebViewCount` agar sweep tertunda atau
 *   `wipeAndDeletePrivateProfile()` TIDAK PERNAH menghapus cookie/storage tab privat lain yang sedang aktif.
 * - Apabila MULTI_PROFILE tidak didukung: jujur mengembalikan false dan tidak menghapus data global NORMAL.
 */
class ProfileManager {

    private val activePrivateWebViewCount = AtomicInteger(0)
    private val pendingPrivateProfileSweep = AtomicBoolean(false)

    fun isMultiProfileSupported(): Boolean {
        return try {
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed checking MULTI_PROFILE support" }
            false
        }
    }

    /**
     * Wajib dipanggil tepat setelah konstruksi WebView dan SEBELUM membaca/mengubah settings atau loadUrl.
     * Jika mengembalikan true untuk SessionType.PRIVATE, caller wajib memanggil `onPrivateWebViewDestroyed()`
     * tepat satu kali saat WebView tersebut selesai di-destroy().
     */
    fun assignProfileIfSupported(webView: WebView, sessionType: SessionType): Boolean {
        if (sessionType == SessionType.NORMAL) {
            return true
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            KestrelLog.w(TAG) { "MULTI_PROFILE unsupported: private session runs without engine profile isolation" }
            return false
        }

        // Hanya bersihkan profil tertunda apabila benar-benar tidak ada WebView privat aktif.
        if (pendingPrivateProfileSweep.get() && activePrivateWebViewCount.get() == 0) {
            wipeAndDeletePrivateProfile()
        }

        return try {
            ProfileStore.getInstance().getOrCreateProfile(PRIVATE_PROFILE_NAME)
            WebViewCompat.setProfile(webView, PRIVATE_PROFILE_NAME)
            activePrivateWebViewCount.incrementAndGet()
            true
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to assign private WebView profile" }
            false
        }
    }

    /**
     * Wajib dipanggil tepat setelah WebView bersesi PRIVATE yang memakai ProfileStore selesai di-destroy().
     */
    fun onPrivateWebViewDestroyed() {
        activePrivateWebViewCount.updateAndGet { current ->
            (current - 1).coerceAtLeast(0)
        }
    }

    fun getCookieManagerForSession(
        sessionType: SessionType,
        isProfileIsolated: Boolean,
    ): CookieManager? {
        if (sessionType == SessionType.PRIVATE &&
            isProfileIsolated &&
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        ) {
            return try {
                ProfileStore.getInstance().getProfile(PRIVATE_PROFILE_NAME)?.cookieManager
            } catch (t: Throwable) {
                KestrelLog.w(TAG, t) { "Failed to access private profile CookieManager" }
                null
            }
        }
        return try {
            CookieManager.getInstance()
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to access default CookieManager" }
            null
        }
    }

    /**
     * Menghapus seluruh data & folder profil privat.
     * Menolak eksekusi destruktif jika masih ada WebView privat yang aktif (`activePrivateWebViewCount > 0`).
     */
    fun wipeAndDeletePrivateProfile(): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            KestrelLog.d(TAG) { "Skipping global data wipe because MULTI_PROFILE is unavailable" }
            return false
        }

        if (activePrivateWebViewCount.get() > 0) {
            pendingPrivateProfileSweep.set(true)
            KestrelLog.w(TAG) { "Deferred private profile wipe while private WebViews remain active" }
            return false
        }

        return try {
            val profileStore = ProfileStore.getInstance()
            val privateProfile = profileStore.getProfile(PRIVATE_PROFILE_NAME)
            if (privateProfile != null) {
                try {
                    privateProfile.cookieManager.removeAllCookies(null)
                    privateProfile.cookieManager.flush()
                } catch (t: Throwable) {
                    KestrelLog.w(TAG, t) { "Failed clearing private profile cookies" }
                }
                try {
                    privateProfile.webStorage.deleteAllData()
                } catch (t: Throwable) {
                    KestrelLog.w(TAG, t) { "Failed clearing private profile web storage" }
                }
                try {
                    privateProfile.geolocationPermissions.clearAll()
                } catch (t: Throwable) {
                    KestrelLog.w(TAG, t) { "Failed clearing private profile geolocation permissions" }
                }
            }

            val profileExists = PRIVATE_PROFILE_NAME in profileStore.getAllProfileNames()
            if (!profileExists) {
                pendingPrivateProfileSweep.set(false)
                return true
            }

            val deleted = profileStore.deleteProfile(PRIVATE_PROFILE_NAME)
            pendingPrivateProfileSweep.set(!deleted)
            KestrelLog.d(TAG) { "Private profile delete completed: deleted=$deleted" }
            deleted
        } catch (ise: IllegalStateException) {
            pendingPrivateProfileSweep.set(true)
            KestrelLog.w(TAG, ise) { "Deferred private profile deletion until WebView references release" }
            false
        } catch (t: Throwable) {
            pendingPrivateProfileSweep.set(true)
            KestrelLog.w(TAG, t) { "Failed wiping private profile" }
            false
        }
    }

    fun sweepStalePrivateProfileAtStartup() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        if (activePrivateWebViewCount.get() > 0) return
        try {
            val profileStore = ProfileStore.getInstance()
            if (PRIVATE_PROFILE_NAME in profileStore.getAllProfileNames()) {
                KestrelLog.i(TAG) { "Found stale private profile at startup; sweeping now" }
                wipeAndDeletePrivateProfile()
            }
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed startup sweep of stale private profile" }
        }
    }

    companion object {
        const val PRIVATE_PROFILE_NAME = "kestrel_private"
        private const val TAG = "ProfileManager"
    }
}
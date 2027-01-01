package app.kestrel.browser.security.shield

/**
 * Konstanta sinyal privasi Global Privacy Control (Sec-GPC) murni Kotlin (nol android.* imports).
 * Tidak memakai @JavascriptInterface, tidak mengakses DOM/storage, dan tidak melakukan network call.
 */
object PrivacyScripts {

    const val SEC_GPC_HEADER_NAME = "Sec-GPC"
    const val SEC_GPC_HEADER_VALUE = "1"

    /**
     * Aturan origin resmi AndroidX WebKit OriginMatcher untuk seluruh origin.
     * Catatan: pola seperti "https://*" TIDAK valid dan melempar IllegalArgumentException di AndroidX WebKit;
     * pembatasan ke skema http/https ditangani aman di dalam IIFE skrip melalui `location.protocol`.
     */
    val ALLOWED_ORIGIN_RULES_ALL: Set<String> = setOf("*")

    const val GPC_DOCUMENT_START_SCRIPT = """
        (function() {
          try {
            if (typeof location === 'object' && location &&
                location.protocol !== 'https:' && location.protocol !== 'http:') {
              return;
            }
            if (typeof navigator !== 'object' || !navigator) return;
            if (navigator.globalPrivacyControl !== undefined) return;
            var target = (typeof Navigator !== 'undefined' && Navigator.prototype)
              ? Navigator.prototype
              : navigator;
            Object.defineProperty(target, 'globalPrivacyControl', {
              get: function() { return true; },
              configurable: true,
              enumerable: true
            });
          } catch (e) {}
        })();
    """
}
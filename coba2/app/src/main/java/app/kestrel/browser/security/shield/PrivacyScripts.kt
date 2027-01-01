package app.kestrel.browser.security.shield

object PrivacyScripts {

    const val SEC_GPC_HEADER_NAME = "Sec-GPC"
    const val SEC_GPC_HEADER_VALUE = "1"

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
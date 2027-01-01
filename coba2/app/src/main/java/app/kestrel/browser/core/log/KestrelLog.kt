package app.kestrel.browser.core.log

import android.util.Log
import app.kestrel.browser.BuildConfig

/**
 * Wrapper logging aman untuk Kestrel Browser:
 * - Hanya aktif saat BuildConfig.DEBUG == true; di release build, guard inline
 *   memastikan nol eksekusi maupun alokasi string logging dan membantu R8 memangkas call site.
 * - Seluruh pesan melewati redaksi murni Kotlin/Java sebelum dicetak agar tidak membocorkan
 *   query string, fragment, userinfo (user:pass@), cookie, header otorisasi, atau token.
 */
object KestrelLog {

    internal const val MAX_LOG_LENGTH = 512
    private const val MAX_SCAN_LENGTH = 4096
    private const val TRUNCATED_SUFFIX = "...[TRUNCATED]"
    private const val REDACTED = "[REDACTED]"

    private val DATA_URI_REGEX = Regex("""(?i)\bdata:[^\s,"'<>]*,[^\s"'<>]*""")
    private val BLOB_URI_REGEX = Regex("""(?i)\bblob:[^\s"'<>]+""")
    private val URL_REGEX = Regex("""(?i)\b([a-z][a-z0-9+.-]{1,15})://([^\s"'<>]+)""")
    private val HEADER_SECRET_REGEX = Regex(
        """(?i)\b(cookie|set-cookie|authorization|proxy-authorization|x-api-key|api-key)\s*:\s*.*$""",
    )
    private val BEARER_OR_BASIC_REGEX = Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9\-._~+/]+=*""")
    private val KEY_VALUE_SECRET_REGEX = Regex(
        """(?i)\b(password|passwd|secret|token|access_token|refresh_token|id_token|session|sessionid|sid|cookie|set-cookie|auth|authorization|apikey|api_key)\s*([=:])\s*(?!\[REDACTED\])(?:"[^"]*"|'[^']*'|[^\s;,&]+)""",
    )

    val isEnabled: Boolean
        get() = BuildConfig.DEBUG

    inline fun d(tag: String, message: () -> String) {
        if (!BuildConfig.DEBUG) return
        Log.d(tag, redactForLog(message()))
    }

    inline fun i(tag: String, message: () -> String) {
        if (!BuildConfig.DEBUG) return
        Log.i(tag, redactForLog(message()))
    }

    inline fun w(tag: String, throwable: Throwable? = null, message: () -> String) {
        if (!BuildConfig.DEBUG) return
        Log.w(tag, formatRedactedMessage(message(), throwable))
    }

    inline fun e(tag: String, throwable: Throwable? = null, message: () -> String) {
        if (!BuildConfig.DEBUG) return
        Log.e(tag, formatRedactedMessage(message(), throwable))
    }

    @PublishedApi
    internal fun formatRedactedMessage(rawMessage: String, throwable: Throwable?): String {
        val base = redactForLog(rawMessage)
        if (throwable == null) return base
        val throwableName = throwable::class.java.simpleName.ifBlank { "Throwable" }
        val redactedDetail = redactForLog(throwable.message)
        val combined = if (redactedDetail.isEmpty()) {
            "$base ($throwableName)"
        } else {
            "$base ($throwableName: $redactedDetail)"
        }
        return truncateSafely(combined)
    }

    /**
     * Fungsi redaksi murni Kotlin/Java (tanpa kelas Android SDK) sehingga dapat diuji
     * langsung pada JVM unit test.
     */
    fun redactForLog(input: String?): String {
        if (input.isNullOrBlank()) return ""

        val boundedInput = if (input.length > MAX_SCAN_LENGTH) {
            input.substring(0, MAX_SCAN_LENGTH)
        } else {
            input
        }

        // Netralisasi newline/control char untuk mencegah log forging di logcat.
        val singleLine = buildString(boundedInput.length) {
            for (ch in boundedInput) {
                when {
                    ch == '\n' || ch == '\r' || ch == '\t' -> append(' ')
                    ch.code < 0x20 || ch.code == 0x7F -> Unit
                    else -> append(ch)
                }
            }
        }.trim()

        if (singleLine.isEmpty()) return ""

        var sanitized = DATA_URI_REGEX.replace(singleLine, "data:$REDACTED")
        sanitized = BLOB_URI_REGEX.replace(sanitized, "blob:$REDACTED")

        sanitized = URL_REGEX.replace(sanitized) { match ->
            val scheme = match.groupValues[1]
            val rest = match.groupValues[2]
            val queryIndex = rest.indexOf('?')
            val hashIndex = rest.indexOf('#')
            val cutIndex = when {
                queryIndex >= 0 && hashIndex >= 0 -> minOf(queryIndex, hashIndex)
                queryIndex >= 0 -> queryIndex
                hashIndex >= 0 -> hashIndex
                else -> rest.length
            }
            val withoutQueryOrFragment = rest.substring(0, cutIndex)
            val slashIndex = withoutQueryOrFragment.indexOf('/')
            val authority = if (slashIndex >= 0) {
                withoutQueryOrFragment.substring(0, slashIndex)
            } else {
                withoutQueryOrFragment
            }
            val path = if (slashIndex >= 0) {
                withoutQueryOrFragment.substring(slashIndex)
            } else {
                ""
            }
            val atIndex = authority.lastIndexOf('@')
            val cleanAuthority = if (atIndex >= 0) {
                "$REDACTED@" + authority.substring(atIndex + 1)
            } else {
                authority
            }
            "$scheme://$cleanAuthority$path"
        }

        sanitized = HEADER_SECRET_REGEX.replace(sanitized) { match ->
            "${match.groupValues[1]}: $REDACTED"
        }
        sanitized = BEARER_OR_BASIC_REGEX.replace(sanitized) { match ->
            "${match.groupValues[1]} $REDACTED"
        }
        sanitized = KEY_VALUE_SECRET_REGEX.replace(sanitized) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED"
        }

        return truncateSafely(sanitized)
    }

    private fun truncateSafely(text: String): String {
        if (text.length <= MAX_LOG_LENGTH) return text
        val keepLength = (MAX_LOG_LENGTH - TRUNCATED_SUFFIX.length).coerceAtLeast(0)
        return text.substring(0, keepLength) + TRUNCATED_SUFFIX
    }
}
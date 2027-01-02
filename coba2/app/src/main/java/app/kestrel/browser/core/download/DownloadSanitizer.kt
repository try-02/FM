package app.kestrel.browser.core.download

import app.kestrel.browser.core.url.UrlClassifier
import app.kestrel.browser.core.url.UrlSanitizer
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * Sanitasi nama file, MIME, URL unduhan, dan kebijakan redirect.
 *
 * Invarian:
 * - Murni Kotlin/JVM: nol import Android, nol dependency baru (lulus unit test JVM).
 * - Parsing `Content-Disposition` tanpa regex (tahan ReDoS), mendukung RFC 5987 `filename*`.
 * - Nama file dibersihkan dari path traversal, null byte, karakter kontrol, BiDi spoofing (RLO),
 *   karakter terlarang filesystem, serta dibatasi 120 karakter dengan ekstensi tetap terjaga.
 * - Redirect dievaluasi ketat: tolak downgrade HTTPS -> HTTP dan lompatan host publik -> lokal.
 */
object DownloadSanitizer {
    const val MAX_FILE_NAME_LENGTH = 120
    const val MAX_REDIRECTS = 5
    const val FALLBACK_FILE_NAME = "download"
    const val FALLBACK_MIME_TYPE = "application/octet-stream"

    private const val MAX_MIME_LENGTH = 100
    private const val MAX_HEADER_SCAN_LENGTH = 4096
    private const val MAX_EXTENSION_LENGTH = 11

    private val FORBIDDEN_NAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

    private val DANGEROUS_EXTENSIONS = setOf(
        "apk", "apks", "apkm", "xapk", "aab", "dex", "so", "jar",
        "exe", "msi", "sh", "bat", "ps1", "js", "scr", "dmg", "pkg",
    )

    private val DANGEROUS_MIME_TYPES = setOf(
        "application/vnd.android.package-archive",
        "application/x-msdownload",
        "application/x-msdos-program",
        "application/x-sh",
        "application/x-executable",
        "application/java-archive",
    )

    /** Hanya `http://` / `https://` yang lolos sanitasi penuh; data:, blob:, file:, content: ditolak. */
    fun sanitizeDownloadUrl(raw: String?): String? {
        return UrlSanitizer.sanitizeIncomingExternalUrl(raw)
    }

    fun isEligibleDownloadUrl(raw: String?): Boolean = sanitizeDownloadUrl(raw) != null

    /**
     * Nama file aman: RFC 5987 `filename*` -> `filename="..."` -> segmen akhir path URL -> "download".
     */
    fun sanitizeFileName(contentDisposition: String?, url: String?): String {
        val fromHeader = extractFileNameFromContentDisposition(contentDisposition)
        if (!fromHeader.isNullOrBlank()) {
            val sanitized = sanitizeCandidateName(fromHeader)
            if (sanitized != FALLBACK_FILE_NAME) return sanitized
        }
        val fromUrl = extractFileNameFromUrl(url)
        if (!fromUrl.isNullOrBlank()) {
            val sanitized = sanitizeCandidateName(fromUrl)
            if (sanitized != FALLBACK_FILE_NAME) return sanitized
        }
        return FALLBACK_FILE_NAME
    }

    /** Hanya `type/subtype` ASCII sederhana; parameter dibuang; fallback application/octet-stream. */
    fun sanitizeMimeType(raw: String?): String {
        if (raw.isNullOrBlank()) return FALLBACK_MIME_TYPE
        val base = raw.substringBefore(';').trim().lowercase()
        if (base.isEmpty() || base.length > MAX_MIME_LENGTH) return FALLBACK_MIME_TYPE
        val slash = base.indexOf('/')
        if (slash <= 0 || slash == base.length - 1) return FALLBACK_MIME_TYPE
        if (base.indexOf('/', slash + 1) >= 0) return FALLBACK_MIME_TYPE
        for (ch in base) {
            val allowed = ch in 'a'..'z' || ch in '0'..'9' ||
                ch == '-' || ch == '+' || ch == '.' || ch == '/'
            if (!allowed) return FALLBACK_MIME_TYPE
        }
        return base
    }

    fun isPotentiallyDangerousExtension(filename: String, mimeType: String?): Boolean {
        val lower = filename.lowercase()
        val dot = lower.lastIndexOf('.')
        if (dot >= 0 && dot < lower.length - 1) {
            if (lower.substring(dot + 1) in DANGEROUS_EXTENSIONS) return true
        }
        return sanitizeMimeType(mimeType) in DANGEROUS_MIME_TYPES
    }

    /**
     * Kebijakan redirect unduhan. `rawLocation` boleh absolut, protocol-relative, atau relatif.
     */
    fun evaluateRedirect(fromUrl: String?, rawLocation: String?): DownloadRedirectDecision {
        if (rawLocation.isNullOrBlank()) return DownloadRedirectDecision.RejectInvalid
        val from = UrlClassifier.parseUrlInfo(fromUrl) ?: return DownloadRedirectDecision.RejectInvalid
        val location = rawLocation.trim()
        if (location.length > UrlSanitizer.MAX_URL_LENGTH) return DownloadRedirectDecision.RejectInvalid
        if (UrlSanitizer.containsUnsafeControlOrBiDiChars(location)) {
            return DownloadRedirectDecision.RejectInvalid
        }
        val absolute = if (hasExplicitScheme(location)) {
            location
        } else {
            resolveRelativeLocation(from.normalizedUrl, location)
                ?: return DownloadRedirectDecision.RejectInvalid
        }
        val target = UrlClassifier.parseUrlInfo(absolute) ?: return DownloadRedirectDecision.RejectInvalid
        if (from.scheme == "https" && target.scheme == "http") {
            return DownloadRedirectDecision.RejectDowngrade
        }
        if (!from.warnings.isLocalNetworkOrLoopback && target.warnings.isLocalNetworkOrLoopback) {
            return DownloadRedirectDecision.RejectLocalTarget
        }
        return DownloadRedirectDecision.Allow(target.normalizedUrl)
    }

    /** true bila scheme/host/port berubah -> header Cookie & Authorization wajib dilepas. */
    fun shouldDropCredentialsOnRedirect(fromUrl: String?, toUrl: String?): Boolean {
        val fromOrigin = UrlSanitizer.extractOriginKey(fromUrl) ?: return true
        val toOrigin = UrlSanitizer.extractOriginKey(toUrl) ?: return true
        return fromOrigin != toOrigin
    }

    private fun hasExplicitScheme(value: String): Boolean {
        val colon = value.indexOf(':')
        if (colon <= 0) return false
        for (index in 0 until colon) {
            val ch = value[index]
            if (ch == '/' || ch == '?' || ch == '#') return false
        }
        return true
    }

    private fun resolveRelativeLocation(baseUrl: String, location: String): String? {
        return try {
            val base = java.net.URI(baseUrl)
            val resolved = base.resolve(location)
            resolved.toString()
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractFileNameFromContentDisposition(rawHeader: String?): String? {
        if (rawHeader.isNullOrBlank()) return null
        val header = if (rawHeader.length > MAX_HEADER_SCAN_LENGTH) {
            rawHeader.substring(0, MAX_HEADER_SCAN_LENGTH)
        } else {
            rawHeader
        }
        var plainFileName: String? = null
        var extendedFileName: String? = null
        for (parameter in splitParameters(header)) {
            val separator = parameter.indexOf('=')
            if (separator <= 0) continue
            val key = parameter.substring(0, separator).trim().lowercase()
            val rawValue = parameter.substring(separator + 1).trim()
            if (rawValue.isEmpty()) continue
            when (key) {
                "filename*" -> {
                    if (extendedFileName == null) {
                        extendedFileName = decodeRfc5987Value(unquote(rawValue))
                    }
                }
                "filename" -> {
                    if (plainFileName == null) plainFileName = unquote(rawValue)
                }
            }
        }
        return extendedFileName ?: plainFileName
    }

    private fun splitParameters(header: String): List<String> {
        val parts = mutableListOf<String>()
        val builder = StringBuilder(header.length)
        var inQuotes = false
        var index = 0
        while (index < header.length) {
            val ch = header[index]
            when {
                inQuotes && ch == '\\' && index + 1 < header.length && header[index + 1] == '"' -> {
                    builder.append('"')
                    index += 2
                }
                ch == '"' -> {
                    inQuotes = !inQuotes
                    builder.append(ch)
                    index += 1
                }
                ch == ';' && !inQuotes -> {
                    parts.add(builder.toString())
                    builder.setLength(0)
                    index += 1
                }
                else -> {
                    builder.append(ch)
                    index += 1
                }
            }
        }
        parts.add(builder.toString())
        return parts
    }

    private fun unquote(value: String): String {
        if (value.length >= 2 && value.first() == '"' && value.last() == '"') {
            return value.substring(1, value.length - 1)
        }
        return value
    }

    private fun decodeRfc5987Value(value: String): String? {
        val firstMark = value.indexOf('\'')
        if (firstMark <= 0) return null
        val secondMark = value.indexOf('\'', firstMark + 1)
        if (secondMark < 0) return null
        val charset = value.substring(0, firstMark).trim()
        if (!charset.equals("utf-8", ignoreCase = true)) return null
        val encoded = value.substring(secondMark + 1)
        if (encoded.isEmpty()) return null
        return percentDecodeUtf8(encoded)
    }

    private fun extractFileNameFromUrl(url: String?): String? {
        val clean = sanitizeDownloadUrl(url) ?: return null
        val withoutFragment = clean.substringBefore('#')
        val withoutQuery = withoutFragment.substringBefore('?')
        val schemeEnd = withoutQuery.indexOf("://")
        if (schemeEnd < 0) return null
        val afterScheme = withoutQuery.substring(schemeEnd + 3)
        val pathStart = afterScheme.indexOf('/')
        if (pathStart < 0) return null
        val segment = afterScheme.substring(pathStart).substringAfterLast('/')
        if (segment.isEmpty()) return null
        return percentDecodeUtf8(segment)
    }

    /** Decode %XX ke byte lalu UTF-8 ketat; menolak null byte dan UTF-8 malformed. */
    private fun percentDecodeUtf8(raw: String): String? {
        if (raw.isEmpty()) return null
        val out = ByteArrayOutputStream(raw.length)
        var index = 0
        while (index < raw.length) {
            val ch = raw[index]
            when {
                ch == '%' -> {
                    if (index + 2 >= raw.length) return null
                    val high = hexDigit(raw[index + 1])
                    val low = hexDigit(raw[index + 2])
                    if (high < 0 || low < 0) return null
                    val value = (high shl 4) or low
                    if (value == 0) return null
                    out.write(value)
                    index += 3
                }
                ch.code > 0x7F -> {
                    val start = index
                    while (index < raw.length && raw[index].code > 0x7F) index++
                    out.write(raw.substring(start, index).toByteArray(Charsets.UTF_8))
                }
                else -> {
                    out.write(ch.code)
                    index += 1
                }
            }
        }
        return decodeUtf8Strict(out.toByteArray())
    }

    private fun hexDigit(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> -1
    }

    private fun decodeUtf8Strict(bytes: ByteArray): String? {
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Throwable) {
            null
        }
    }

    private fun sanitizeCandidateName(raw: String): String {
        val scanLimit = MAX_FILE_NAME_LENGTH * 2
        val builder = StringBuilder(raw.length.coerceAtMost(scanLimit))
        for (ch in raw) {
            if (builder.length >= scanLimit) break
            if (UrlSanitizer.isControlOrBiDiSpoofingChar(ch)) continue
            builder.append(ch)
        }
        var name = removeEncodedSeparators(builder.toString())
        val lastSeparator = name.lastIndexOfAny(charArrayOf('/', '\\'))
        if (lastSeparator >= 0) {
            name = name.substring(lastSeparator + 1)
        }
        val cleaned = StringBuilder(name.length)
        for (ch in name) {
            if (ch in FORBIDDEN_NAME_CHARS) continue
            cleaned.append(ch)
        }
        name = cleaned.toString()
        while (name.contains("..")) {
            name = name.replace("..", "")
        }
        name = name.trim(' ', '.')
        if (name.isEmpty()) return FALLBACK_FILE_NAME
        return limitLengthPreservingExtension(name)
    }

    private fun removeEncodedSeparators(value: String): String {
        if (!value.contains('%')) return value
        val builder = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            if (value[index] == '%' && index + 2 < value.length) {
                val a = value[index + 1]
                val b = value[index + 2]
                val isSlash = a == '2' && (b == 'f' || b == 'F')
                val isBackslash = a == '5' && (b == 'c' || b == 'C')
                if (isSlash || isBackslash) {
                    builder.append('/')
                    index += 3
                    continue
                }
            }
            builder.append(value[index])
            index += 1
        }
        return builder.toString()
    }

    private fun limitLengthPreservingExtension(name: String): String {
        if (name.length <= MAX_FILE_NAME_LENGTH) return name
        val dot = name.lastIndexOf('.')
        val extension = if (dot > 0 &&
            name.length - dot in 2..MAX_EXTENSION_LENGTH &&
            name.substring(dot + 1).all { it.isLetterOrDigit() }
        ) {
            name.substring(dot)
        } else {
            ""
        }
        val keep = MAX_FILE_NAME_LENGTH - extension.length
        if (keep <= 0) {
            return name.substring(0, MAX_FILE_NAME_LENGTH).trimEnd(' ', '.').ifEmpty { FALLBACK_FILE_NAME }
        }
        val base = name.substring(0, name.length - extension.length)
            .take(keep)
            .trimEnd(' ', '.')
        return if (base.isEmpty()) FALLBACK_FILE_NAME else base + extension
    }
}

sealed interface DownloadRedirectDecision {
    data class Allow(val url: String) : DownloadRedirectDecision
    data object RejectInvalid : DownloadRedirectDecision
    data object RejectDowngrade : DownloadRedirectDecision
    data object RejectLocalTarget : DownloadRedirectDecision
}
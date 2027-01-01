package app.kestrel.browser.core.url

import app.kestrel.browser.core.model.MalformedUrlReason
import app.kestrel.browser.core.model.ParsedUrlInfo
import app.kestrel.browser.core.model.UrlWarnings
import java.net.IDN

/**
 * Utilitas sanitasi dan parsing URL murni Kotlin/JVM (tanpa dependensi Android SDK atau DNS I/O).
 * Menjadi pertahanan garis depan terhadap bypass parser, BiDi spoofing, skema berbahaya,
 * dan ekstraksi kunci origin/host-port yang konsisten untuk SslTrustPolicy & PolicyEngine.
 *
 * Catatan keamanan: `parseHttpOrHttpsUrl` sengaja membuang komponen `userInfo` (`user:pass@`)
 * dari `normalizedUrl` sekaligus menyalakan flag `UrlWarnings.hasUserInfo = true` untuk mencegah
 * phishing kredensial pada bilah alamat maupun downstream navigator.
 */
object UrlSanitizer {

    const val MAX_URL_LENGTH = 8192
    private const val MAX_DNS_HOST_LENGTH = 253
    private const val MAX_DNS_LABEL_LENGTH = 63

    private val SCHEME_REGEX = Regex("""^[A-Za-z][A-Za-z0-9+.-]{0,31}$""")
    private val ASCII_DNS_LABEL_REGEX = Regex("""^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$""")
    private val OBFUSCATED_IPV4_LABEL_REGEX = Regex("""^(?:0[0-7]+|0x[0-9a-fA-F]+|\d+)$""")

    private val BLOCKED_WEB_SCHEMES = setOf(
        "javascript",
        "vbscript",
        "file",
        "content",
        "data",
        "blob",
        "filesystem",
        "chrome",
        "chrome-extension",
    )

    private val TRACKING_PARAMS_EXACT = setOf(
        "fbclid",
        "gclid",
        "dclid",
        "gbraid",
        "wbraid",
        "mc_cid",
        "mc_eid",
        "igshid",
        "msclkid",
        "yclid",
    )

    sealed interface ParseOutcome {
        data class Valid(val info: ParsedUrlInfo) : ParseOutcome
        data class Invalid(val reason: MalformedUrlReason) : ParseOutcome
    }

    fun isBlockedWebScheme(scheme: String): Boolean {
        return scheme.trim().lowercase() in BLOCKED_WEB_SCHEMES
    }

    fun containsUnsafeControlOrBiDiChars(input: String): Boolean {
        for (ch in input) {
            if (isControlOrBiDiSpoofingChar(ch)) {
                return true
            }
        }
        return false
    }

    fun isControlOrBiDiSpoofingChar(ch: Char): Boolean {
        val code = ch.code
        return when {
            code in 0x00..0x1F -> true
            code == 0x7F -> true
            code in 0x202A..0x202E -> true // LRE, RLE, PDF, LRO, RLO
            code in 0x2066..0x2069 -> true // LRI, RLI, FSI, PDI
            code == 0x200E || code == 0x200F -> true // LRM, RLM
            code == 0x061C -> true // Arabic Letter Mark
            code in 0x200B..0x200D -> true // Zero-width space/joiners
            code == 0xFEFF -> true // BOM / ZWNBSP
            else -> false
        }
    }

    /**
     * Validasi URL eksternal masuk (mis. dari ACTION_VIEW Intent).
     * Hanya menerima http:// atau https:// dengan host valid dan lolos seluruh sanitasi.
     */
    fun sanitizeIncomingExternalUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        if (raw.length > MAX_URL_LENGTH) return null
        if (containsUnsafeControlOrBiDiChars(raw)) return null

        val trimmed = raw.trim { it == ' ' }
        if (trimmed.isEmpty() || trimmed.length > MAX_URL_LENGTH) return null

        return when (val outcome = parseHttpOrHttpsUrl(trimmed)) {
            is ParseOutcome.Valid -> outcome.info.normalizedUrl
            is ParseOutcome.Invalid -> null
        }
    }

    fun parseHttpOrHttpsUrl(raw: String?): ParseOutcome {
        if (raw.isNullOrBlank()) {
            return ParseOutcome.Invalid(MalformedUrlReason.EMPTY_OR_BLANK)
        }
        if (raw.length > MAX_URL_LENGTH) {
            return ParseOutcome.Invalid(MalformedUrlReason.EXCEEDS_MAX_LENGTH)
        }
        if (containsUnsafeControlOrBiDiChars(raw)) {
            return ParseOutcome.Invalid(MalformedUrlReason.UNSAFE_CHARACTERS)
        }

        val trimmed = raw.trim { it == ' ' }
        if (trimmed.isEmpty()) {
            return ParseOutcome.Invalid(MalformedUrlReason.EMPTY_OR_BLANK)
        }

        val colonIndex = trimmed.indexOf(':')
        if (colonIndex <= 0) {
            return ParseOutcome.Invalid(MalformedUrlReason.INVALID_SCHEME)
        }

        val rawScheme = trimmed.substring(0, colonIndex)
        if (!SCHEME_REGEX.matches(rawScheme)) {
            return ParseOutcome.Invalid(MalformedUrlReason.INVALID_SCHEME)
        }

        val scheme = rawScheme.lowercase()
        if (scheme != "http" && scheme != "https") {
            return ParseOutcome.Invalid(MalformedUrlReason.UNSUPPORTED_WEB_SCHEME)
        }

        val afterColon = trimmed.substring(colonIndex + 1)
        if (afterColon.startsWith("\\") || !afterColon.startsWith("//")) {
            val reason = if (afterColon.contains('\\')) {
                MalformedUrlReason.BACKSLASH_IN_AUTHORITY
            } else {
                MalformedUrlReason.INVALID_SCHEME
            }
            return ParseOutcome.Invalid(reason)
        }

        val remainder = afterColon.substring(2)
        val authorityEnd = findAuthorityEnd(remainder)
        val authority = remainder.substring(0, authorityEnd)
        val tail = remainder.substring(authorityEnd)

        if (authority.isEmpty()) {
            return ParseOutcome.Invalid(MalformedUrlReason.MISSING_OR_INVALID_HOST)
        }

        // Tolak backslash (atau %5c) dan spasi ilegal di authority untuk mencegah parser mismatch.
        if (authority.contains('\\') ||
            authority.contains("%5c", ignoreCase = true) ||
            authority.any { it == ' ' }
        ) {
            return ParseOutcome.Invalid(MalformedUrlReason.BACKSLASH_IN_AUTHORITY)
        }

        val atIndex = authority.lastIndexOf('@')
        val hasUserInfo = atIndex >= 0
        val userInfo = if (hasUserInfo) authority.substring(0, atIndex) else ""
        val hostPort = if (hasUserInfo) authority.substring(atIndex + 1) else authority

        if (hostPort.isEmpty()) {
            return ParseOutcome.Invalid(MalformedUrlReason.MISSING_OR_INVALID_HOST)
        }

        val parsedHostPort = parseHostAndPort(
            hostPort = hostPort,
            defaultPort = defaultPortForScheme(scheme),
        ) ?: return ParseOutcome.Invalid(
            if (hasPortSyntaxError(hostPort)) {
                MalformedUrlReason.INVALID_PORT
            } else {
                MalformedUrlReason.MISSING_OR_INVALID_HOST
            },
        )

        val suspiciousUserInfo = hasUserInfo && (
            userInfo.contains('@') ||
                userInfo.contains('.') ||
                userInfo.isEmpty()
            )

        val warnings = parsedHostPort.warnings.copy(
            hasUserInfo = hasUserInfo,
            hasMixedOrSuspiciousChars = parsedHostPort.warnings.hasMixedOrSuspiciousChars || suspiciousUserInfo,
        )

        val normalizedTail = normalizePathQueryFragment(tail)
        if (normalizedTail.any { it == ' ' }) {
            return ParseOutcome.Invalid(MalformedUrlReason.UNSAFE_CHARACTERS)
        }

        val portSuffix = parsedHostPort.port?.let { ":$it" } ?: ""
        val normalizedUrl = "$scheme://${parsedHostPort.asciiHost}$portSuffix$normalizedTail"
        if (normalizedUrl.length > MAX_URL_LENGTH) {
            return ParseOutcome.Invalid(MalformedUrlReason.EXCEEDS_MAX_LENGTH)
        }

        return ParseOutcome.Valid(
            ParsedUrlInfo(
                normalizedUrl = normalizedUrl,
                scheme = scheme,
                host = parsedHostPort.asciiHost,
                port = parsedHostPort.port,
                displayHost = parsedHostPort.displayHost,
                warnings = warnings,
            ),
        )
    }

    /**
     * Menghasilkan `scheme://host[:port]` lowercase dengan port default (80/443) dihilangkan.
     */
    fun extractOriginKey(rawUrl: String?): String? {
        val info = (parseHttpOrHttpsUrl(rawUrl) as? ParseOutcome.Valid)?.info ?: return null
        return toOriginKey(info)
    }

    fun toOriginKey(info: ParsedUrlInfo): String {
        val portSuffix = info.port?.let { ":$it" } ?: ""
        return "${info.scheme}://${info.host}$portSuffix"
    }

    /**
     * Menghasilkan `host:port` lowercase dengan port eksplisit atau port default (80/443).
     */
    fun extractHostPortKey(rawUrl: String?): String? {
        val info = (parseHttpOrHttpsUrl(rawUrl) as? ParseOutcome.Valid)?.info ?: return null
        return toHostPortKey(info)
    }

    fun toHostPortKey(info: ParsedUrlInfo): String {
        val effectivePort = info.port ?: defaultPortForScheme(info.scheme)
        return "${info.host}:$effectivePort"
    }

    fun normalizeHostPortKey(rawKey: String?): String? {
        if (rawKey.isNullOrBlank()) return null
        if (containsUnsafeControlOrBiDiChars(rawKey)) return null
        val trimmed = rawKey.trim().lowercase()
        if (trimmed.contains('/') || trimmed.contains('?') || trimmed.contains('#') ||
            trimmed.contains('\\') || trimmed.contains('@') || trimmed.any { it.isWhitespace() }
        ) {
            return null
        }

        val colonIndex = if (trimmed.startsWith("[")) {
            val closeBracket = trimmed.indexOf(']')
            if (closeBracket < 0 || closeBracket >= trimmed.length - 1 || trimmed[closeBracket + 1] != ':') {
                return null
            }
            closeBracket + 1
        } else {
            trimmed.lastIndexOf(':')
        }

        if (colonIndex <= 0 || colonIndex >= trimmed.length - 1) return null
        val port = trimmed.substring(colonIndex + 1).toIntOrNull() ?: return null
        if (port !in 1..65535) return null

        val parsed = parseHostAndPort(trimmed, defaultPort = -1) ?: return null
        return "${parsed.asciiHost}:$port"
    }

    fun buildHttpsUpgradeUrl(info: ParsedUrlInfo): String {
        val portSuffix = when (info.port) {
            null, 80, 443 -> ""
            else -> ":${info.port}"
        }
        val marker = "://"
        val schemeEnd = info.normalizedUrl.indexOf(marker)
        val afterScheme = info.normalizedUrl.substring(schemeEnd + marker.length)
        val pathStart = findAuthorityEnd(afterScheme)
        val tail = afterScheme.substring(pathStart)
        return "https://${info.host}$portSuffix$tail"
    }

    fun stripCommonTrackingParams(url: String): String {
        val hashIndex = url.indexOf('#')
        val withoutFragment = if (hashIndex >= 0) url.substring(0, hashIndex) else url
        val fragment = if (hashIndex >= 0) url.substring(hashIndex + 1) else null

        val queryIndex = withoutFragment.indexOf('?')
        if (queryIndex < 0) return url

        val base = withoutFragment.substring(0, queryIndex)
        val query = withoutFragment.substring(queryIndex + 1)
        if (query.isEmpty()) {
            return if (fragment != null) "$base#$fragment" else base
        }

        val keptSegments = query.split('&').filter { segment ->
            if (segment.isEmpty()) return@filter false
            val rawKey = segment.substringBefore('=').trim().lowercase()
            !isTrackingParamKey(rawKey)
        }

        val rebuiltQuery = if (keptSegments.isNotEmpty()) {
            "?" + keptSegments.joinToString("&")
        } else {
            ""
        }
        val rebuiltFragment = if (fragment != null) "#$fragment" else ""
        return "$base$rebuiltQuery$rebuiltFragment"
    }

    private fun isTrackingParamKey(lowercaseKey: String): Boolean {
        return lowercaseKey.startsWith("utm_") || lowercaseKey in TRACKING_PARAMS_EXACT
    }

    fun defaultPortForScheme(scheme: String): Int {
        return when (scheme.lowercase()) {
            "https" -> 443
            else -> 80
        }
    }

    internal fun isLikelyValidIpLiteral(host: String): Boolean {
        if (host.startsWith("[") && host.endsWith("]")) {
            return parseIpv6Bytes(host.substring(1, host.length - 1)) != null
        }
        return parseIpv4Bytes(host) != null
    }

    internal fun isLocalDomainName(asciiHost: String): Boolean {
        return asciiHost == "localhost" ||
            asciiHost.endsWith(".localhost") ||
            asciiHost.endsWith(".local")
    }

    internal fun parseIpv4Bytes(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3) return null
            if (part.length > 1 && part[0] == '0') return null // tolak oktal ambigu (0177.0.0.1)
            if (!part.all { it in '0'..'9' }) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[i] = value
        }
        return octets
    }

    internal fun isLocalOrLoopbackIpv4(octets: IntArray): Boolean {
        val b0 = octets[0]
        val b1 = octets[1]
        return when {
            b0 == 0 -> true // 0.0.0.0/8 unspecified
            b0 == 10 -> true // 10.0.0.0/8 RFC1918
            b0 == 127 -> true // 127.0.0.0/8 loopback
            b0 == 169 && b1 == 254 -> true // 169.254.0.0/16 link-local
            b0 == 172 && b1 in 16..31 -> true // 172.16.0.0/12 RFC1918
            b0 == 192 && b1 == 168 -> true // 192.168.0.0/16 RFC1918
            else -> false
        }
    }

    internal fun parseIpv6Bytes(rawAddr: String): ByteArray? {
        if (rawAddr.isEmpty() || rawAddr.contains('%') || rawAddr.any { it.isWhitespace() }) {
            return null
        }

        // Tangani IPv4-mapped suffix seperti ::ffff:127.0.0.1
        var working = rawAddr
        var ipv4Tail: IntArray? = null
        val lastColon = working.lastIndexOf(':')
        if (lastColon >= 0) {
            val afterLastColon = working.substring(lastColon + 1)
            if (afterLastColon.contains('.')) {
                ipv4Tail = parseIpv4Bytes(afterLastColon) ?: return null
                working = working.substring(0, lastColon + 1)
                if (!working.endsWith("::") && working.endsWith(":")) {
                    working = working.dropLast(1)
                }
            }
        }

        val doubleColonIndex = working.indexOf("::")
        if (doubleColonIndex >= 0 && working.indexOf("::", doubleColonIndex + 2) >= 0) {
            return null // hanya boleh maksimal satu "::"
        }

        val targetGroups = if (ipv4Tail != null) 6 else 8
        val groups = IntArray(8)

        if (doubleColonIndex >= 0) {
            val leftPart = working.substring(0, doubleColonIndex)
            val rightPart = working.substring(doubleColonIndex + 2)
            val leftGroups = if (leftPart.isEmpty()) emptyList() else leftPart.split(':')
            val rightGroups = if (rightPart.isEmpty()) emptyList() else rightPart.split(':')

            val totalExplicit = leftGroups.size + rightGroups.size
            // RFC 4291: "::" wajib mengompres minimal 1 grup 16-bit (tolak 1:2:3:4:5:6:7:8::).
            // Untuk "::" saja, totalExplicit == 0 < targetGroups sehingga tetap valid.
            if (totalExplicit >= targetGroups) return null

            for (i in leftGroups.indices) {
                groups[i] = parseHexGroup(leftGroups[i]) ?: return null
            }
            val rightStart = targetGroups - rightGroups.size
            for (i in rightGroups.indices) {
                groups[rightStart + i] = parseHexGroup(rightGroups[i]) ?: return null
            }
        } else {
            val allGroups = working.split(':')
            if (allGroups.size != targetGroups) return null
            for (i in allGroups.indices) {
                groups[i] = parseHexGroup(allGroups[i]) ?: return null
            }
        }

        if (ipv4Tail != null) {
            groups[6] = (ipv4Tail[0] shl 8) or ipv4Tail[1]
            groups[7] = (ipv4Tail[2] shl 8) or ipv4Tail[3]
        }

        val bytes = ByteArray(16)
        for (i in 0 until 8) {
            bytes[i * 2] = ((groups[i] shr 8) and 0xFF).toByte()
            bytes[i * 2 + 1] = (groups[i] and 0xFF).toByte()
        }
        return bytes
    }

    internal fun isLocalOrLoopbackIpv6(bytes: ByteArray): Boolean {
        val allZeroFirst15 = (0 until 15).all { bytes[it].toInt() == 0 }
        val lastByte = bytes[15].toInt() and 0xFF
        if (allZeroFirst15 && (lastByte == 0 || lastByte == 1)) {
            return true // :: unspecified or ::1 loopback
        }

        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF

        // fc00::/7 Unique Local Address (fc00:: - fdff::)
        if ((b0 and 0xFE) == 0xFC) return true

        // fe80::/10 Link-Local
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true

        // ::ffff:0:0/96 IPv4-mapped IPv6
        val isIpv4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
            (bytes[10].toInt() and 0xFF) == 0xFF &&
            (bytes[11].toInt() and 0xFF) == 0xFF
        if (isIpv4Mapped) {
            val mappedOctets = intArrayOf(
                bytes[12].toInt() and 0xFF,
                bytes[13].toInt() and 0xFF,
                bytes[14].toInt() and 0xFF,
                bytes[15].toInt() and 0xFF,
            )
            return isLocalOrLoopbackIpv4(mappedOctets)
        }

        return false
    }

    private fun parseHexGroup(group: String): Int? {
        if (group.isEmpty() || group.length > 4) return null
        var value = 0
        for (ch in group) {
            val digit = when (ch) {
                in '0'..'9' -> ch - '0'
                in 'a'..'f' -> ch - 'a' + 10
                in 'A'..'F' -> ch - 'A' + 10
                else -> return null
            }
            value = (value shl 4) or digit
        }
        return value
    }

    private data class ParsedHostPort(
        val asciiHost: String,
        val displayHost: String,
        val port: Int?,
        val warnings: UrlWarnings,
    )

    private fun parseHostAndPort(hostPort: String, defaultPort: Int): ParsedHostPort? {
        val rawHost: String
        val explicitPort: Int?

        if (hostPort.startsWith("[")) {
            val closingBracket = hostPort.indexOf(']')
            if (closingBracket <= 1) return null
            rawHost = hostPort.substring(0, closingBracket + 1)
            val remainder = hostPort.substring(closingBracket + 1)
            explicitPort = when {
                remainder.isEmpty() -> null
                remainder.startsWith(":") -> {
                    val portStr = remainder.substring(1)
                    if (portStr.isEmpty() || !portStr.all { it in '0'..'9' }) return null
                    val parsed = portStr.toIntOrNull() ?: return null
                    if (parsed !in 1..65535) return null
                    parsed
                }
                else -> return null
            }

            val ipv6Bytes = parseIpv6Bytes(rawHost.substring(1, rawHost.length - 1)) ?: return null
            val normalizedIpv6 = rawHost.lowercase()
            val normalizedPort = if (explicitPort == defaultPort) null else explicitPort
            return ParsedHostPort(
                asciiHost = normalizedIpv6,
                displayHost = normalizedIpv6,
                port = normalizedPort,
                warnings = UrlWarnings(
                    isIpLiteral = true,
                    isLocalNetworkOrLoopback = isLocalOrLoopbackIpv6(ipv6Bytes),
                ),
            )
        } else {
            val colonIndex = hostPort.indexOf(':')
            if (colonIndex >= 0) {
                if (hostPort.indexOf(':', colonIndex + 1) >= 0) return null
                rawHost = hostPort.substring(0, colonIndex)
                val portStr = hostPort.substring(colonIndex + 1)
                if (portStr.isEmpty() || !portStr.all { it in '0'..'9' }) return null
                val parsed = portStr.toIntOrNull() ?: return null
                if (parsed !in 1..65535) return null
                explicitPort = parsed
            } else {
                rawHost = hostPort
                explicitPort = null
            }
        }

        if (rawHost.isEmpty() || rawHost.contains('%')) return null
        val hostNoTrailingDot = if (rawHost.length > 1 && rawHost.endsWith('.')) {
            rawHost.dropLast(1)
        } else {
            rawHost
        }
        if (hostNoTrailingDot.isEmpty() ||
            hostNoTrailingDot.startsWith('.') ||
            hostNoTrailingDot.contains("..")
        ) {
            return null
        }

        val normalizedPort = if (explicitPort == defaultPort) null else explicitPort

        // Cek IPv4 standar
        val ipv4Bytes = parseIpv4Bytes(hostNoTrailingDot)
        if (ipv4Bytes != null) {
            return ParsedHostPort(
                asciiHost = hostNoTrailingDot,
                displayHost = hostNoTrailingDot,
                port = normalizedPort,
                warnings = UrlWarnings(
                    isIpLiteral = true,
                    isLocalNetworkOrLoopback = isLocalOrLoopbackIpv4(ipv4Bytes),
                ),
            )
        }

        // Tolak IPv4 obfuscated (oktal 0177.0.0.1, hex 0x7f.0.0.1, atau integer 2130706433)
        if (isObfuscatedNumericIpv4(hostNoTrailingDot)) {
            return null
        }

        val hasNonAscii = hostNoTrailingDot.any { it.code > 0x7F }
        val asciiHost = try {
            IDN.toASCII(hostNoTrailingDot, IDN.USE_STD3_ASCII_RULES).lowercase()
        } catch (_: IllegalArgumentException) {
            return null
        }

        if (asciiHost.isEmpty() || asciiHost.length > MAX_DNS_HOST_LENGTH) return null
        val labels = asciiHost.split('.')
        if (labels.any { it.length > MAX_DNS_LABEL_LENGTH || !ASCII_DNS_LABEL_REGEX.matches(it) }) {
            return null
        }

        val hasPunycodeLabel = labels.any { it.startsWith("xn--") }
        val unicodeDisplayHost = if (hasPunycodeLabel || hasNonAscii) {
            try {
                IDN.toUnicode(asciiHost)
            } catch (_: IllegalArgumentException) {
                hostNoTrailingDot.lowercase()
            }
        } else {
            asciiHost
        }

        val mixedScriptSuspicious = detectMixedOrSuspiciousHostScripts(
            rawHost = hostNoTrailingDot,
            unicodeDisplayHost = unicodeDisplayHost,
        )

        val isLocal = isLocalDomainName(asciiHost)

        return ParsedHostPort(
            asciiHost = asciiHost,
            displayHost = if (hasPunycodeLabel || hasNonAscii) asciiHost else unicodeDisplayHost,
            port = normalizedPort,
            warnings = UrlWarnings(
                isPunycodeOrNonAsciiHost = hasNonAscii || hasPunycodeLabel,
                isIpLiteral = false,
                isLocalNetworkOrLoopback = isLocal,
                hasMixedOrSuspiciousChars = mixedScriptSuspicious,
            ),
        )
    }

    private fun isObfuscatedNumericIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size == 1 && parts[0].all { it in '0'..'9' }) return true
        if (parts.size in 2..4 && parts.all { OBFUSCATED_IPV4_LABEL_REGEX.matches(it) }) {
            return true
        }
        return false
    }

    private fun detectMixedOrSuspiciousHostScripts(
        rawHost: String,
        unicodeDisplayHost: String,
    ): Boolean {
        val candidate = if (unicodeDisplayHost.any { it.code > 0x7F }) {
            unicodeDisplayHost
        } else {
            rawHost
        }

        val hostScripts = mutableSetOf<Character.UnicodeScript>()
        for (label in candidate.split('.')) {
            val labelScripts = mutableSetOf<Character.UnicodeScript>()
            var index = 0
            while (index < label.length) {
                val cp = label.codePointAt(index)
                index += Character.charCount(cp)
                val script = Character.UnicodeScript.of(cp)
                if (script != Character.UnicodeScript.COMMON &&
                    script != Character.UnicodeScript.INHERITED &&
                    script != Character.UnicodeScript.UNKNOWN
                ) {
                    labelScripts += script
                    hostScripts += script
                }
            }
            if (labelScripts.size > 1) {
                return true
            }
        }

        // Tangkap homograph lintas-label seperti Cyrillic label + Latin TLD (.com)
        val hasLatin = Character.UnicodeScript.LATIN in hostScripts
        val hasConfusableCyrillicOrGreek =
            Character.UnicodeScript.CYRILLIC in hostScripts ||
                Character.UnicodeScript.GREEK in hostScripts
        return hasLatin && hasConfusableCyrillicOrGreek
    }

    private fun hasPortSyntaxError(hostPort: String): Boolean {
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close < 0) return false
            val rem = hostPort.substring(close + 1)
            return rem.startsWith(":")
        }
        val colon = hostPort.indexOf(':')
        return colon > 0
    }

    private fun findAuthorityEnd(remainder: String): Int {
        for (i in remainder.indices) {
            when (remainder[i]) {
                '/', '?', '#' -> return i
            }
        }
        return remainder.length
    }

    private fun normalizePathQueryFragment(tail: String): String {
        return when {
            tail.isEmpty() -> "/"
            tail.startsWith("?") || tail.startsWith("#") -> "/$tail"
            else -> tail
        }
    }
}
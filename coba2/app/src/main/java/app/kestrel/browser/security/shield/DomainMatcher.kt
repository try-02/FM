package app.kestrel.browser.security.shield

/**
 * Pencocok domain immutable berkecepatan tinggi untuk Kestrel Shield:
 * - Hot path `findBlockMatch` berjalan dengan label-walk O(jumlah label) tanpa regex dan tanpa lock.
 * - Mendukung batas titik ketat (`notdoubleclick.net` tidak cocok dengan `doubleclick.net`).
 * - Menyediakan parser daftar filter aman serta helper `areSameSite` berbasis eTLD+1 sederhana.
 */
class DomainMatcher(
    blockedDomains: Map<String, ShieldRuleCategory>,
    exceptionDomains: Set<String> = emptySet(),
) {

    private val blocked: Map<String, ShieldRuleCategory> = buildMap(blockedDomains.size) {
        blockedDomains.forEach { (rawDomain, category) ->
            normalizeHost(rawDomain)?.let { normalized ->
                put(normalized, category)
            }
        }
    }

    private val exceptions: Set<String> = buildSet(exceptionDomains.size) {
        exceptionDomains.forEach { rawDomain ->
            normalizeHost(rawDomain)?.let { normalized ->
                add(normalized)
            }
        }
    }

    val ruleCount: Int
        get() = blocked.size

    val exceptionCount: Int
        get() = exceptions.size

    data class ParsedFilterSet(
        val blockedDomains: Map<String, ShieldRuleCategory>,
        val exceptionDomains: Set<String>,
    ) {
        fun toDomainMatcher(): DomainMatcher = DomainMatcher(blockedDomains, exceptionDomains)
    }

    /**
     * Mengharapkan host sudah dinormalisasi atau sembarang host mentah; mengembalikan null jika diizinkan.
     */
    fun findBlockMatch(rawHost: String): ShieldRuleEntry? {
        val normalizedHost = normalizeHost(rawHost) ?: return null
        return findBlockMatchNormalized(normalizedHost)
    }

    internal fun findBlockMatchNormalized(normalizedHost: String): ShieldRuleEntry? {
        if (matchesDomainSet(normalizedHost, exceptions)) {
            return null
        }

        var start = 0
        while (true) {
            val candidate = if (start == 0) normalizedHost else normalizedHost.substring(start)
            val category = blocked[candidate]
            if (category != null) {
                return ShieldRuleEntry(domain = candidate, category = category)
            }
            val dotIndex = normalizedHost.indexOf('.', start)
            if (dotIndex < 0 || dotIndex + 1 >= normalizedHost.length) {
                return null
            }
            start = dotIndex + 1
        }
    }

    private fun matchesDomainSet(normalizedHost: String, domainSet: Set<String>): Boolean {
        if (domainSet.isEmpty()) return false
        var start = 0
        while (true) {
            val candidate = if (start == 0) normalizedHost else normalizedHost.substring(start)
            if (candidate in domainSet) {
                return true
            }
            val dotIndex = normalizedHost.indexOf('.', start)
            if (dotIndex < 0 || dotIndex + 1 >= normalizedHost.length) {
                return false
            }
            start = dotIndex + 1
        }
    }

    companion object {
        private const val MAX_HOST_LENGTH = 253
        private const val MAX_LABEL_LENGTH = 63

        private val MULTI_LABEL_PUBLIC_SUFFIXES = setOf(
            // Indonesia
            "co.id", "or.id", "ac.id", "go.id", "web.id", "net.id", "sch.id", "mil.id", "my.id", "biz.id",
            // Internasional umum
            "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk",
            "com.au", "net.au", "org.au", "edu.au",
            "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
            "com.br", "net.br", "org.br",
            "com.sg", "org.sg", "edu.sg",
            "com.my", "net.my", "org.my",
            "co.in", "net.in", "org.in",
            "co.kr", "or.kr",
            "com.tw", "org.tw",
            "com.hk", "co.nz", "co.za", "com.cn", "com.tr", "co.il", "com.ar", "com.mx",
        )

        fun fromEntries(
            entries: Iterable<ShieldRuleEntry>,
            exceptions: Iterable<String> = emptyList(),
        ): DomainMatcher {
            val blockedMap = LinkedHashMap<String, ShieldRuleCategory>()
            entries.forEach { entry ->
                normalizeHost(entry.domain)?.let { normalized ->
                    blockedMap.putIfAbsent(normalized, entry.category)
                }
            }
            val exceptionSet = LinkedHashSet<String>()
            exceptions.forEach { raw ->
                normalizeHost(raw)?.let { normalized ->
                    exceptionSet.add(normalized)
                }
            }
            return DomainMatcher(blockedDomains = blockedMap, exceptionDomains = exceptionSet)
        }

        fun parseFilterLines(
            lines: Sequence<String>,
            defaultCategory: ShieldRuleCategory = ShieldRuleCategory.ADVERTISING,
        ): ParsedFilterSet {
            val blockedMap = LinkedHashMap<String, ShieldRuleCategory>()
            val exceptionSet = LinkedHashSet<String>()

            for (rawLine in lines) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() ||
                    trimmed.startsWith('!') ||
                    trimmed.startsWith('#') ||
                    trimmed.startsWith('[')
                ) {
                    continue
                }

                when {
                    trimmed.startsWith("@@||") -> {
                        val candidate = extractEasyListDomain(trimmed.substring(4)) ?: continue
                        exceptionSet.add(candidate)
                    }
                    trimmed.startsWith("||") -> {
                        val candidate = extractEasyListDomain(trimmed.substring(2)) ?: continue
                        blockedMap.putIfAbsent(candidate, defaultCategory)
                    }
                    trimmed.startsWith("0.0.0.0") || trimmed.startsWith("127.0.0.1") -> {
                        val candidate = extractHostsFileDomain(trimmed) ?: continue
                        blockedMap.putIfAbsent(candidate, defaultCategory)
                    }
                    else -> {
                        val candidate = validateFilterDomain(trimmed) ?: continue
                        blockedMap.putIfAbsent(candidate, defaultCategory)
                    }
                }
            }

            return ParsedFilterSet(
                blockedDomains = blockedMap,
                exceptionDomains = exceptionSet,
            )
        }

        /**
         * Normalisasi cepat hostname tanpa alokasi regex.
         * Menerima hostname DNS lowercase/uppercase maupun IP literal (v4 atau `[v6]`).
         */
        fun normalizeHost(rawHost: String?): String? {
            if (rawHost.isNullOrEmpty()) return null

            var start = 0
            var end = rawHost.length
            while (start < end && rawHost[start] <= ' ') start++
            while (end > start && rawHost[end - 1] <= ' ') end--
            if (end > start + 1 && rawHost[end - 1] == '.') {
                end--
            }

            val length = end - start
            if (length <= 0 || length > MAX_HOST_LENGTH) return null

            // Tangani IPv6 dalam kurung siku
            if (rawHost[start] == '[' && rawHost[end - 1] == ']') {
                if (length < 4) return null
                val sb = StringBuilder(length)
                for (i in start until end) {
                    val ch = rawHost[i]
                    val lower = when (ch) {
                        in 'A'..'F' -> (ch.code + 32).toChar()
                        in '0'..'9', in 'a'..'f', ':', '[', ']', '.' -> ch
                        else -> return null
                    }
                    sb.append(lower)
                }
                return sb.toString()
            }

            if (rawHost[start] == '.' || rawHost[end - 1] == '.') return null

            var hasUppercase = false
            var previousWasDot = false
            for (i in start until end) {
                val ch = rawHost[i]
                when {
                    ch == '.' -> {
                        if (previousWasDot) return null
                        previousWasDot = true
                    }
                    ch in 'a'..'z' || ch in '0'..'9' || ch == '-' -> {
                        previousWasDot = false
                    }
                    ch in 'A'..'Z' -> {
                        hasUppercase = true
                        previousWasDot = false
                    }
                    else -> return null
                }
            }

            if (!hasUppercase && start == 0 && end == rawHost.length) {
                return rawHost
            }

            val sb = StringBuilder(length)
            for (i in start until end) {
                val ch = rawHost[i]
                sb.append(if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch)
            }
            return sb.toString()
        }

        fun areSameSite(hostA: String, hostB: String): Boolean {
            val regA = extractRegistrableDomain(hostA) ?: return false
            val regB = extractRegistrableDomain(hostB) ?: return false
            return regA == regB
        }

        fun extractRegistrableDomain(rawHost: String): String? {
            val host = normalizeHost(rawHost) ?: return null
            if (host.startsWith('[') || isIpv4Literal(host)) {
                return host
            }

            val labels = host.split('.')
            val count = labels.size
            if (count <= 1) return host

            val lastTwo = "${labels[count - 2]}.${labels[count - 1]}"
            if (count >= 3 && lastTwo in MULTI_LABEL_PUBLIC_SUFFIXES) {
                return "${labels[count - 3]}.$lastTwo"
            }
            return lastTwo
        }

        private fun extractEasyListDomain(bodyAfterDoublePipe: String): String? {
            val domainPart = if (bodyAfterDoublePipe.endsWith('^')) {
                bodyAfterDoublePipe.dropLast(1)
            } else {
                bodyAfterDoublePipe
            }
            return validateFilterDomain(domainPart)
        }

        private fun extractHostsFileDomain(line: String): String? {
            val withoutInlineComment = line.substringBefore('#').trim()
            val firstSpace = withoutInlineComment.indexOfFirst { it <= ' ' }
            if (firstSpace < 0) return null
            val ipToken = withoutInlineComment.substring(0, firstSpace)
            if (ipToken != "0.0.0.0" && ipToken != "127.0.0.1") return null

            val rest = withoutInlineComment.substring(firstSpace).trim()
            if (rest.isEmpty()) return null
            val secondSpace = rest.indexOfFirst { it <= ' ' }
            val domainToken = if (secondSpace >= 0) rest.substring(0, secondSpace) else rest
            return validateFilterDomain(domainToken)
        }

        private fun validateFilterDomain(raw: String): String? {
            if (raw.isEmpty()) return null
            for (ch in raw) {
                when (ch) {
                    '*', '/', '?', '=', '$', '~', '[', ']', '(', ')', '\\', '{', '}', '|', '^', '@', ':' -> {
                        return null
                    }
                    else -> if (ch <= ' ') return null
                }
            }

            val normalized = normalizeHost(raw) ?: return null
            if (!normalized.contains('.')) return null
            if (isIpv4Literal(normalized)) return null

            val labels = normalized.split('.')
            if (labels.size < 2) return null
            for (label in labels) {
                if (label.isEmpty() || label.length > MAX_LABEL_LENGTH) return null
                if (label.first() == '-' || label.last() == '-') return null
            }

            // Tolak TLD serba angka agar IP malformed/angka tidak lolos sebagai domain filter.
            val tld = labels.last()
            if (!tld.any { it in 'a'..'z' }) return null

            return normalized
        }

        private fun isIpv4Literal(host: String): Boolean {
            val parts = host.split('.')
            if (parts.size != 4) return false
            for (part in parts) {
                if (part.isEmpty() || part.length > 3) return false
                if (!part.all { it in '0'..'9' }) return false
                val value = part.toIntOrNull() ?: return false
                if (value !in 0..255) return false
            }
            return true
        }
    }
}
package app.kestrel.browser.core.reader

import app.kestrel.browser.core.model.ReaderArticle
import app.kestrel.browser.core.model.ReaderBlock
import app.kestrel.browser.core.model.ReaderBlockType
import app.kestrel.browser.core.url.UrlClassifier
import app.kestrel.browser.core.url.UrlSanitizer

/**
 * Parser hasil `WebView.evaluateJavascript` untuk Reader Mode.
 *
 * Invarian:
 * - Murni Kotlin/JVM: nol import Android, nol `org.json`, nol dependency baru (lulus unit test JVM).
 * - Decoder JSON bounded: maks [MAX_PAYLOAD_LENGTH] karakter, kedalaman [MAX_NESTING_DEPTH],
 *   jumlah item array & field objek dibatasi. Seluruh input malformed ditolak dengan `null`
 *   (tidak pernah melempar exception).
 * - Mendukung double-encoded JSON string (hasil `JSON.stringify` yang di-JSON-encode lagi oleh
 *   WebView) maupun objek JSON langsung.
 * - Seluruh teks disanitasi: karakter kontrol & BiDi spoofing dibuang, whitespace dinormalisasi,
 *   panjang dibatasi per field, dan surrogate menggantung dipotong aman.
 */
object ReaderModeParser {
    /**
     * Batas payload hasil `evaluateJavascript`. Skrip ekstraksi membatasi JSON internal
     * maksimum 88.000 karakter; encoding JSON lapis kedua oleh WebView paling buruk
     * menggandakan panjang (setiap karakter menjadi maksimal 2 karakter), sehingga
     * 2 x 88.000 = 176.000 < 180.000. Artikel panjang tidak mungkin tertolak palsu.
     */
    const val MAX_PAYLOAD_LENGTH = 180_000
    const val MAX_NESTING_DEPTH = 8
    const val MAX_BLOCKS = 400
    const val MAX_BLOCK_TEXT_LENGTH = 1200
    const val MAX_TITLE_LENGTH = 240
    const val MAX_BYLINE_LENGTH = 120
    const val MAX_SITE_NAME_LENGTH = 100
    const val MIN_ARTICLE_TEXT_LENGTH = 180

    private const val WORDS_PER_MINUTE = 200

    /** Hanya URL http/https yang lolos sanitasi penuh yang layak untuk Reader Mode. */
    fun isEligibleUrl(url: String?): Boolean {
        val clean = UrlSanitizer.sanitizeIncomingExternalUrl(url) ?: return false
        return clean.startsWith("https://") || clean.startsWith("http://")
    }

    /**
     * Mengubah hasil mentah `evaluateJavascript` menjadi [ReaderArticle] yang aman dirender.
     * Mengembalikan `null` bila hasil kosong/`null`, malformed, terlalu dalam, terlalu besar,
     * atau total teks artikel di bawah [MIN_ARTICLE_TEXT_LENGTH].
     */
    fun parseEvaluateJavascriptResult(rawResult: String?, sourceUrl: String): ReaderArticle? {
        if (rawResult == null || rawResult.length > MAX_PAYLOAD_LENGTH) return null
        val cleanSource = UrlSanitizer.sanitizeIncomingExternalUrl(sourceUrl) ?: return null
        val trimmed = rawResult.trim()
        if (trimmed.isEmpty()) return null

        val outer = JsonDecoder(trimmed).parse() ?: return null
        val root: JsonValue.Obj = when (outer) {
            is JsonValue.Obj -> outer
            is JsonValue.Str -> {
                val inner = outer.value
                if (inner.length > MAX_PAYLOAD_LENGTH) return null
                val decoded = JsonDecoder(inner).parse()
                decoded as? JsonValue.Obj ?: return null
            }
            else -> return null
        }

        val blocksArray = root.fields["blocks"] as? JsonValue.Arr ?: return null
        val blocks = ArrayList<ReaderBlock>()
        var totalTextLength = 0
        var wordCount = 0
        for (item in blocksArray.items) {
            if (blocks.size >= MAX_BLOCKS) break
            val blockObject = item as? JsonValue.Obj ?: continue
            val type = blockTypeOf((blockObject.fields["t"] as? JsonValue.Str)?.value) ?: continue
            val text = sanitizeText(
                raw = (blockObject.fields["c"] as? JsonValue.Str)?.value,
                maxLength = MAX_BLOCK_TEXT_LENGTH,
            )
            if (text.isEmpty()) continue
            blocks.add(ReaderBlock(type = type, text = text))
            totalTextLength += text.length
            wordCount += countWords(text)
        }
        if (blocks.isEmpty() || totalTextLength < MIN_ARTICLE_TEXT_LENGTH) return null

        val host = UrlClassifier.parseUrlInfo(cleanSource)?.displayHost ?: cleanSource
        val title = sanitizeText(
            raw = (root.fields["title"] as? JsonValue.Str)?.value,
            maxLength = MAX_TITLE_LENGTH,
        ).ifEmpty { host }
        val byline = sanitizeText(
            raw = (root.fields["byline"] as? JsonValue.Str)?.value,
            maxLength = MAX_BYLINE_LENGTH,
        ).takeIf { it.isNotEmpty() }
        val siteName = sanitizeText(
            raw = (root.fields["siteName"] as? JsonValue.Str)?.value,
            maxLength = MAX_SITE_NAME_LENGTH,
        ).takeIf { it.isNotEmpty() }

        return ReaderArticle(
            sourceUrl = cleanSource,
            host = host,
            title = title,
            byline = byline,
            siteName = siteName,
            blocks = blocks,
            wordCount = wordCount,
            estimatedReadMinutes = (wordCount / WORDS_PER_MINUTE).coerceAtLeast(1),
        )
    }

    private fun blockTypeOf(raw: String?): ReaderBlockType? {
        return when (raw?.trim()?.uppercase()) {
            "H2", "HEADING_2" -> ReaderBlockType.HEADING_2
            "H3", "HEADING_3" -> ReaderBlockType.HEADING_3
            "P", "PARAGRAPH" -> ReaderBlockType.PARAGRAPH
            "LI", "LIST_ITEM" -> ReaderBlockType.LIST_ITEM
            "QUOTE", "BLOCKQUOTE" -> ReaderBlockType.QUOTE
            else -> null
        }
    }

    /**
     * Normalisasi whitespace sekali jalan + buang karakter kontrol/BiDi + batas panjang keras.
     * Surrogate tinggi di ujung (akibat pemotongan) dibuang agar tidak menghasilkan glyph rusak.
     */
    private fun sanitizeText(raw: String?, maxLength: Int): String {
        if (raw.isNullOrEmpty() || maxLength <= 0) return ""
        val builder = StringBuilder(raw.length.coerceAtMost(maxLength))
        var pendingSpace = false
        for (ch in raw) {
            if (builder.length >= maxLength) break
            if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t' ||
                ch == '\u00A0' || ch == '\u2028' || ch == '\u2029'
            ) {
                if (builder.isNotEmpty()) pendingSpace = true
                continue
            }
            if (UrlSanitizer.isControlOrBiDiSpoofingChar(ch)) continue
            if (pendingSpace) {
                if (builder.length >= maxLength) break
                builder.append(' ')
                pendingSpace = false
            }
            if (builder.length >= maxLength) break
            builder.append(ch)
        }
        var result = builder.toString().trim()
        if (result.isNotEmpty() && result.last().isHighSurrogate()) {
            result = result.substring(0, result.length - 1)
        }
        return result
    }

    private fun countWords(text: String): Int {
        var count = 0
        var inWord = false
        for (ch in text) {
            if (ch.isWhitespace()) {
                inWord = false
            } else if (!inWord) {
                inWord = true
                count += 1
            }
        }
        return count
    }
}

private sealed interface JsonValue {
    data object Null : JsonValue
    data class Bool(val value: Boolean) : JsonValue
    data class Num(val value: Double) : JsonValue
    data class Str(val value: String) : JsonValue
    data class Arr(val items: List<JsonValue>) : JsonValue
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue
}

/**
 * Recursive-descent JSON decoder bounded. Tidak pernah melempar: setiap kegagalan
 * mengembalikan `null`. Mendukung escape `\\ \" \/ \b \f \n \r \t \uXXXX` termasuk
 * surrogate pair; surrogate menggantung diganti U+FFFD.
 */
private class JsonDecoder(private val text: String) {
    private var index = 0
    private var depth = 0

    fun parse(): JsonValue? {
        skipWhitespace()
        val value = parseValue() ?: return null
        skipWhitespace()
        if (index != text.length) return null
        return value
    }

    private fun parseValue(): JsonValue? {
        if (index >= text.length) return null
        return when (text[index]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> {
                val raw = parseString() ?: return null
                JsonValue.Str(raw)
            }
            't' -> parseLiteral("true", JsonValue.Bool(true))
            'f' -> parseLiteral("false", JsonValue.Bool(false))
            'n' -> parseLiteral("null", JsonValue.Null)
            else -> parseNumber()
        }
    }

    private fun parseObject(): JsonValue? {
        if (depth >= ReaderModeParser.MAX_NESTING_DEPTH) return null
        depth += 1
        val result = parseObjectBody()
        depth -= 1
        return result
    }

    private fun parseObjectBody(): JsonValue? {
        index += 1
        val fields = LinkedHashMap<String, JsonValue>()
        skipWhitespace()
        if (index < text.length && text[index] == '}') {
            index += 1
            return JsonValue.Obj(fields)
        }
        while (true) {
            if (fields.size >= MAX_OBJECT_FIELDS) return null
            skipWhitespace()
            val key = parseString() ?: return null
            skipWhitespace()
            if (index >= text.length || text[index] != ':') return null
            index += 1
            skipWhitespace()
            val value = parseValue() ?: return null
            fields[key] = value
            skipWhitespace()
            if (index >= text.length) return null
            when (text[index]) {
                ',' -> index += 1
                '}' -> {
                    index += 1
                    return JsonValue.Obj(fields)
                }
                else -> return null
            }
        }
    }

    private fun parseArray(): JsonValue? {
        if (depth >= ReaderModeParser.MAX_NESTING_DEPTH) return null
        depth += 1
        val result = parseArrayBody()
        depth -= 1
        return result
    }

    private fun parseArrayBody(): JsonValue? {
        index += 1
        val items = ArrayList<JsonValue>()
        skipWhitespace()
        if (index < text.length && text[index] == ']') {
            index += 1
            return JsonValue.Arr(items)
        }
        while (true) {
            if (items.size >= MAX_ARRAY_ITEMS) return null
            skipWhitespace()
            val value = parseValue() ?: return null
            items.add(value)
            skipWhitespace()
            if (index >= text.length) return null
            when (text[index]) {
                ',' -> index += 1
                ']' -> {
                    index += 1
                    return JsonValue.Arr(items)
                }
                else -> return null
            }
        }
    }

    private fun parseString(): String? {
        if (index >= text.length || text[index] != '"') return null
        index += 1
        val builder = StringBuilder()
        while (index < text.length) {
            val ch = text[index]
            when {
                ch == '"' -> {
                    index += 1
                    return builder.toString()
                }
                ch == '\\' -> {
                    index += 1
                    if (index >= text.length) return null
                    when (text[index]) {
                        '"' -> { builder.append('"'); index += 1 }
                        '\\' -> { builder.append('\\'); index += 1 }
                        '/' -> { builder.append('/'); index += 1 }
                        'b' -> { builder.append('\b'); index += 1 }
                        'f' -> { builder.append('\u000C'); index += 1 }
                        'n' -> { builder.append('\n'); index += 1 }
                        'r' -> { builder.append('\r'); index += 1 }
                        't' -> { builder.append('\t'); index += 1 }
                        'u' -> {
                            index += 1
                            val first = readHex4() ?: return null
                            when {
                                first in 0xD800..0xDBFF -> {
                                    val mark = index
                                    if (index + 1 < text.length &&
                                        text[index] == '\\' &&
                                        text[index + 1] == 'u'
                                    ) {
                                        index += 2
                                        val second = readHex4()
                                        if (second != null && second in 0xDC00..0xDFFF) {
                                            builder.append(first.toChar())
                                            builder.append(second.toChar())
                                        } else {
                                            index = mark
                                            builder.append(REPLACEMENT_CHAR)
                                        }
                                    } else {
                                        builder.append(REPLACEMENT_CHAR)
                                    }
                                }
                                first in 0xDC00..0xDFFF -> builder.append(REPLACEMENT_CHAR)
                                else -> builder.append(first.toChar())
                            }
                        }
                        else -> return null
                    }
                }
                ch.code < 0x20 -> return null
                else -> {
                    builder.append(ch)
                    index += 1
                }
            }
        }
        return null
    }

    private fun readHex4(): Int? {
        if (index + 4 > text.length) return null
        var value = 0
        for (offset in 0 until 4) {
            val ch = text[index + offset]
            val digit = when (ch) {
                in '0'..'9' -> ch - '0'
                in 'a'..'f' -> ch - 'a' + 10
                in 'A'..'F' -> ch - 'A' + 10
                else -> return null
            }
            value = (value shl 4) or digit
        }
        index += 4
        return value
    }

    private fun parseNumber(): JsonValue? {
        val start = index
        if (index < text.length && text[index] == '-') index += 1
        while (index < text.length && text[index] in '0'..'9') index += 1
        if (index < text.length && text[index] == '.') {
            index += 1
            while (index < text.length && text[index] in '0'..'9') index += 1
        }
        if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
            index += 1
            if (index < text.length && (text[index] == '+' || text[index] == '-')) index += 1
            while (index < text.length && text[index] in '0'..'9') index += 1
        }
        if (index == start) return null
        val value = text.substring(start, index).toDoubleOrNull() ?: return null
        return JsonValue.Num(value)
    }

    private fun parseLiteral(literal: String, value: JsonValue): JsonValue? {
        if (!text.startsWith(literal, index)) return null
        index += literal.length
        return value
    }

    private fun skipWhitespace() {
        while (index < text.length) {
            val ch = text[index]
            if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r') {
                index += 1
            } else {
                return
            }
        }
    }

    private companion object {
        const val MAX_ARRAY_ITEMS = 2048
        const val MAX_OBJECT_FIELDS = 64
        const val REPLACEMENT_CHAR = '\uFFFD'
    }
}
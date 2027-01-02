package app.kestrel.browser.core.reader

import app.kestrel.browser.core.model.ReaderBlockType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderModeParserTest {
    private val sourceUrl = "https://example.com/article"
    private val longParagraph = "Kestrel adalah browser ringan yang privat. ".repeat(6)

    /** Encoder JSON minimal agar fixture identik dengan hasil JSON.stringify di JS. */
    private fun jsonQuote(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                ch.code < 0x20 -> {
                    sb.append("\\u")
                    sb.append(ch.code.toString(16).padStart(4, '0'))
                }
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun articleJson(
        title: String? = null,
        byline: String? = null,
        siteName: String? = null,
        blocks: List<Pair<String, String>> = emptyList(),
    ): String {
        val parts = mutableListOf<String>()
        if (title != null) parts.add("\"title\":" + jsonQuote(title))
        if (byline != null) parts.add("\"byline\":" + jsonQuote(byline))
        if (siteName != null) parts.add("\"siteName\":" + jsonQuote(siteName))
        val blockJson = blocks.joinToString(",") { (type, text) ->
            "{\"t\":" + jsonQuote(type) + ",\"c\":" + jsonQuote(text) + "}"
        }
        parts.add("\"blocks\":[$blockJson]")
        return "{" + parts.joinToString(",") + "}"
    }

    /** evaluateJavascript mengembalikan string JS yang di-JSON-encode lagi oleh WebView. */
    private fun doubleEncoded(inner: String): String = jsonQuote(inner)

    @Test
    fun parse_acceptsDoubleEncodedJson_withUnicodeEscapeAndSurrogatePair() {
        val inner = "{\"title\":\"Judul \\ud83d\\ude00\",\"byline\":\"Penulis\"," +
            "\"siteName\":\"Contoh\",\"blocks\":[{\"t\":\"h2\",\"c\":\"Subjudul\"}," +
            "{\"t\":\"p\",\"c\":" + jsonQuote(longParagraph) + "}]}"
        val article = ReaderModeParser.parseEvaluateJavascriptResult(doubleEncoded(inner), sourceUrl)
        assertNotNull(article)
        val safe = article!!
        assertEquals("Judul \uD83D\uDE00", safe.title)
        assertEquals("Penulis", safe.byline)
        assertEquals("Contoh", safe.siteName)
        assertEquals("example.com", safe.host)
        assertEquals("https://example.com/article", safe.sourceUrl)
        assertEquals(2, safe.blocks.size)
        assertEquals(ReaderBlockType.HEADING_2, safe.blocks[0].type)
        assertEquals(ReaderBlockType.PARAGRAPH, safe.blocks[1].type)
        assertEquals(37, safe.wordCount)
        assertEquals(1, safe.estimatedReadMinutes)
    }

    @Test
    fun parse_acceptsPlainJsonObject_andMapsAllBlockTypes() {
        val inner = articleJson(
            title = "Judul",
            blocks = listOf(
                "h2" to "Subjudul",
                "HEADING_3" to "Sub-subjudul",
                "p" to longParagraph,
                "li" to "Butir daftar",
                "blockquote" to "Kutipan singkat",
            ),
        )
        val article = ReaderModeParser.parseEvaluateJavascriptResult(inner, sourceUrl)
        assertNotNull(article)
        val types = article!!.blocks.map { it.type }
        assertEquals(
            listOf(
                ReaderBlockType.HEADING_2,
                ReaderBlockType.HEADING_3,
                ReaderBlockType.PARAGRAPH,
                ReaderBlockType.LIST_ITEM,
                ReaderBlockType.QUOTE,
            ),
            types,
        )
        assertNull(article.byline)
        assertNull(article.siteName)
    }

    @Test
    fun parse_rejectsNullLiteralNullStringAndBlankResults() {
        val rejected = listOf(null, "", "   ", "null", "\"null\"", "\"\"", "undefined")
        rejected.forEach { raw ->
            assertNull(
                "Expected null article for raw=$raw",
                ReaderModeParser.parseEvaluateJavascriptResult(raw, sourceUrl),
            )
        }
    }

    @Test
    fun parse_rejectsMalformedAndTruncatedPayloadsWithoutThrowing() {
        val validInner = articleJson(title = "Judul", blocks = listOf("p" to longParagraph))
        val malformed = listOf(
            "{",
            "{invalid}",
            "{\"title\":",
            "{\"blocks\":[{\"t\":\"p\",\"c\":\"x\"}],}",
            "{\"blocks\":[{\"t\":\"p\",\"c\":\"x\"}",
            "\"unterminated",
            "{\"blocks\":\"bukan-array\"}",
            "{\"blocks\":[]}",
            doubleEncoded(validInner).dropLast(3),
            doubleEncoded(validInner) + " trailing",
            "{\"title\":\"raw\u0001control\",\"blocks\":[]}",
            "{\"title\":\"bad\\qescape\",\"blocks\":[]}",
        )
        malformed.forEach { raw ->
            assertNull(
                "Expected null article for malformed payload",
                ReaderModeParser.parseEvaluateJavascriptResult(raw, sourceUrl),
            )
        }
    }

    @Test
    fun parse_rejectsExcessiveNestingDepth() {
        val deepField = "\"extra\":" + "[".repeat(8) + "1" + "]".repeat(8) + ","
        val inner = articleJson(title = "Judul", blocks = listOf("p" to longParagraph))
            .removePrefix("{")
            .let { "{" + deepField + it }
        assertNull(ReaderModeParser.parseEvaluateJavascriptResult(inner, sourceUrl))
        assertNull(ReaderModeParser.parseEvaluateJavascriptResult(doubleEncoded(inner), sourceUrl))
        // Kedalaman wajar (root -> blocks -> block) tetap diterima.
        val shallow = articleJson(title = "Judul", blocks = listOf("p" to longParagraph))
        assertNotNull(ReaderModeParser.parseEvaluateJavascriptResult(shallow, sourceUrl))
    }

    @Test
    fun parse_rejectsArticleShorterThanMinimumTextLength() {
        val inner = articleJson(title = "Pendek", blocks = listOf("p" to "Pendek sekali."))
        assertNull(ReaderModeParser.parseEvaluateJavascriptResult(doubleEncoded(inner), sourceUrl))
        val emptyText = articleJson(title = "Kosong", blocks = listOf("p" to "   "))
        assertNull(ReaderModeParser.parseEvaluateJavascriptResult(doubleEncoded(emptyText), sourceUrl))
    }

    @Test
    fun parse_stripsBiDiSpoofingAndControlCharacters() {
        val dirtyText = "A\u202EB\u0007C " + "teks bersih ".repeat(20)
        val inner = articleJson(
            title = "Judul\u202E",
            byline = "Pen\u200Bulis",
            blocks = listOf("p" to dirtyText),
        )
        val article = ReaderModeParser.parseEvaluateJavascriptResult(doubleEncoded(inner), sourceUrl)
        assertNotNull(article)
        val safe = article!!
        assertEquals("Judul", safe.title)
        assertEquals("Penulis", safe.byline)
        val text = safe.blocks.single().text
        assertTrue(text.startsWith("ABC teks bersih"))
        assertFalse(text.contains('\u202E'))
        assertFalse(text.contains('\u0007'))
        assertFalse(text.contains('\u200B'))
        assertEquals(243, text.length)
    }

    @Test
    fun parse_enforcesFieldLengthLimitsAndMaxBlockCount() {
        val clampInner = articleJson(
            title = "T".repeat(300),
            byline = "B".repeat(200),
            siteName = "S".repeat(200),
            blocks = listOf("p" to "Kalimat panjang. ".repeat(100)),
        )
        val clamped = ReaderModeParser.parseEvaluateJavascriptResult(
            doubleEncoded(clampInner),
            sourceUrl,
        )
        assertNotNull(clamped)
        assertEquals(ReaderModeParser.MAX_TITLE_LENGTH, clamped!!.title.length)
        assertEquals(ReaderModeParser.MAX_BYLINE_LENGTH, clamped.byline!!.length)
        assertEquals(ReaderModeParser.MAX_SITE_NAME_LENGTH, clamped.siteName!!.length)
        assertEquals(ReaderModeParser.MAX_BLOCK_TEXT_LENGTH, clamped.blocks.single().text.length)

        val manyBlocks = (0 until 420).map { index ->
            "p" to ("Paragraf $index " + "isi teks ".repeat(30))
        }
        val manyInner = articleJson(title = "Panjang", blocks = manyBlocks)
        val rawMany = doubleEncoded(manyInner)
        assertTrue(rawMany.length <= ReaderModeParser.MAX_PAYLOAD_LENGTH)
        val many = ReaderModeParser.parseEvaluateJavascriptResult(rawMany, sourceUrl)
        assertNotNull(many)
        assertEquals(ReaderModeParser.MAX_BLOCKS, many!!.blocks.size)
    }

    @Test
    fun parse_skipsUnknownBlockTypesAndEmptyText() {
        val inner = articleJson(
            title = "Tipe",
            blocks = listOf(
                "video" to "x".repeat(200),
                "" to "y".repeat(200),
                "h2" to "Subjudul",
                "p" to longParagraph,
                "p" to "   ",
            ),
        )
        val article = ReaderModeParser.parseEvaluateJavascriptResult(doubleEncoded(inner), sourceUrl)
        assertNotNull(article)
        assertEquals(2, article!!.blocks.size)
        assertEquals(ReaderBlockType.HEADING_2, article.blocks[0].type)
        assertEquals(ReaderBlockType.PARAGRAPH, article.blocks[1].type)
    }

    @Test
    fun parse_rejectsOversizedPayload() {
        val oversized = "x".repeat(ReaderModeParser.MAX_PAYLOAD_LENGTH + 1)
        assertNull(ReaderModeParser.parseEvaluateJavascriptResult(oversized, sourceUrl))
    }

    @Test
    fun parse_replacesLoneSurrogateWithReplacementChar() {
        val inner = "{\"title\":\"Judul \\ud83d\",\"blocks\":[{\"t\":\"p\",\"c\":" +
            jsonQuote(longParagraph) + "}]}"
        val article = ReaderModeParser.parseEvaluateJavascriptResult(doubleEncoded(inner), sourceUrl)
        assertNotNull(article)
        val title = article!!.title
        assertTrue(title.contains('\uFFFD'))
        assertFalse(title.any { it.isHighSurrogate() || it.isLowSurrogate() })
    }

    @Test
    fun estimatedReadMinutes_scalesByTwoHundredWordsPerMinute() {
        val block = "kata ".repeat(100).trim()
        val inner = articleJson(
            title = "Hitung Kata",
            blocks = List(5) { "p" to block },
        )
        val article = ReaderModeParser.parseEvaluateJavascriptResult(doubleEncoded(inner), sourceUrl)
        assertNotNull(article)
        assertEquals(500, article!!.wordCount)
        assertEquals(2, article.estimatedReadMinutes)
    }

    @Test
    fun isEligibleUrl_acceptsOnlySanitizedHttpAndHttps() {
        assertTrue(ReaderModeParser.isEligibleUrl("https://example.com/a"))
        assertTrue(ReaderModeParser.isEligibleUrl("http://example.com/a"))
        val rejected = listOf(
            null,
            "",
            "   ",
            "about:blank",
            "kestrel://start",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "content://com.example/item",
            "data:text/html,<p>x</p>",
            "blob:https://example.com/uuid",
            "https://trusted.com\\@evil.com",
            "https://example.com/\u202E",
        )
        rejected.forEach { url ->
            assertFalse("Expected ineligible url=$url", ReaderModeParser.isEligibleUrl(url))
        }
    }

    @Test
    fun parse_rejectsIneligibleSourceUrl() {
        val inner = articleJson(title = "Judul", blocks = listOf("p" to longParagraph))
        assertNull(
            ReaderModeParser.parseEvaluateJavascriptResult(doubleEncoded(inner), "about:blank"),
        )
        assertNull(
            ReaderModeParser.parseEvaluateJavascriptResult(
                doubleEncoded(inner),
                "https://trusted.com\\@evil.com",
            ),
        )
    }
}
package com.fmanager.org

import com.fmanager.org.ui.editor.EditorSearchEngine
import com.fmanager.org.ui.editor.TextMateSetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorSearchAndSyntaxTest {

    @Test
    fun scopeForFileName_mapsAllSupportedLanguages() {
        assertEquals("source.kotlin", TextMateSetup.scopeForFileName("Main.kt"))
        assertEquals("source.java", TextMateSetup.scopeForFileName("App.java"))
        assertEquals("text.xml", TextMateSetup.scopeForFileName("AndroidManifest.xml"))
        assertEquals("source.json", TextMateSetup.scopeForFileName("data.json"))
        assertEquals("text.html.markdown", TextMateSetup.scopeForFileName("README.md"))
        assertEquals("source.python", TextMateSetup.scopeForFileName("script.py"))
        assertEquals("source.js", TextMateSetup.scopeForFileName("index.mjs"))
        assertEquals("source.ts", TextMateSetup.scopeForFileName("App.tsx"))
        assertEquals("text.html.basic", TextMateSetup.scopeForFileName("index.html"))
        assertEquals("source.css", TextMateSetup.scopeForFileName("style.scss"))
        assertEquals("source.shell", TextMateSetup.scopeForFileName("gradlew"))
        assertEquals("source.yaml", TextMateSetup.scopeForFileName("a.yml"))
        assertEquals("source.ini", TextMateSetup.scopeForFileName(".gitignore"))
        assertEquals("source.sql", TextMateSetup.scopeForFileName("query.sql"))
        assertEquals("source.cpp", TextMateSetup.scopeForFileName("native.hpp"))
        assertEquals("source.go", TextMateSetup.scopeForFileName("main.go"))
        assertEquals("source.rust", TextMateSetup.scopeForFileName("lib.rs"))
        assertEquals("source.dart", TextMateSetup.scopeForFileName("widget.dart"))
        assertEquals("source.lua", TextMateSetup.scopeForFileName("init.lua"))
        assertEquals("source.smali", TextMateSetup.scopeForFileName("Main.smali"))
        assertEquals("source.diff", TextMateSetup.scopeForFileName("fix.patch"))
        assertNull(TextMateSetup.scopeForFileName("photo.png"))
    }

    @Test
    fun shouldAutoHighlight_respectsTwoMegabyteLimitAndModes() {
        val twoMb = TextMateSetup.AUTO_HIGHLIGHT_LIMIT_BYTES
        assertTrue(TextMateSetup.shouldAutoHighlight("Main.kt", twoMb, isBinary = false, isPagedMode = false))
        assertFalse(TextMateSetup.shouldAutoHighlight("Main.kt", twoMb + 1, isBinary = false, isPagedMode = false))
        assertFalse(TextMateSetup.shouldAutoHighlight("Main.kt", 1024, isBinary = true, isPagedMode = false))
        assertFalse(TextMateSetup.shouldAutoHighlight("Main.kt", 1024, isBinary = false, isPagedMode = true))
        assertFalse(TextMateSetup.shouldAutoHighlight("unknown.xyz", 1024, isBinary = false, isPagedMode = false))
    }

    @Test
    fun findMatches_tracksLineAndColumnAcrossMultilineText() {
        val text = "fun halo() {\n    val x = 1\n    val y = valX\n}"
        val res = EditorSearchEngine.findMatches(
            text = text,
            query = "val",
            caseSensitive = true,
            useRegex = false,
        )
        assertFalse(res.invalidRegex)
        assertFalse(res.capped)
        assertEquals(3, res.matches.size)

        assertEquals(1, res.matches[0].startLine)
        assertEquals(4, res.matches[0].startColumn)
        assertEquals(1, res.matches[0].endLine)
        assertEquals(7, res.matches[0].endColumn)

        assertEquals(2, res.matches[1].startLine)
        assertEquals(4, res.matches[1].startColumn)
        assertEquals(2, res.matches[2].startLine)
        assertEquals(12, res.matches[2].startColumn)
    }

    @Test
    fun findMatches_handlesCaseSensitivityAndInvalidRegex() {
        val text = "Alpha alpha ALPHA"
        assertEquals(
            1,
            EditorSearchEngine.findMatches(text, "Alpha", caseSensitive = true, useRegex = false).matches.size,
        )
        assertEquals(
            3,
            EditorSearchEngine.findMatches(text, "Alpha", caseSensitive = false, useRegex = false).matches.size,
        )

        val bad = EditorSearchEngine.findMatches(text, "[unclosed", caseSensitive = true, useRegex = true)
        assertTrue(bad.invalidRegex)
        assertTrue(bad.matches.isEmpty())
    }

    @Test
    fun findMatches_handlesZeroLengthRegexWithoutLoopAndCapsResults() {
        val resZero = EditorSearchEngine.findMatches(
            text = "abc",
            query = "z*",
            caseSensitive = true,
            useRegex = true,
        )
        assertFalse(resZero.invalidRegex)
        assertTrue(resZero.matches.isEmpty())

        val many = "a".repeat(25)
        val capped = EditorSearchEngine.findMatches(
            text = many,
            query = "a",
            caseSensitive = true,
            useRegex = false,
            maxMatches = 10,
        )
        assertTrue(capped.capped)
        assertEquals(10, capped.matches.size)
    }

    @Test
    fun replaceSingle_and_replaceAll_supportRegexGroupsAndLiteralDollar() {
        val text = "id_10 and id_20"
        val found = EditorSearchEngine.findMatches(
            text = text,
            query = "id_(\\d+)",
            caseSensitive = true,
            useRegex = true,
        )
        assertEquals(2, found.matches.size)

        val single = EditorSearchEngine.computeSingleReplacement(
            text = text,
            match = found.matches[0],
            query = "id_(\\d+)",
            replacement = "#$1:$9",
            caseSensitive = true,
            useRegex = true,
        )
        assertEquals("#10:$9", single)

        val all = EditorSearchEngine.replaceAll(
            text = text,
            query = "id_(\\d+)",
            replacement = "[$1]",
            caseSensitive = true,
            useRegex = true,
        )
        assertEquals(2, all?.replacedCount)
        assertEquals("[10] and [20]", all?.newText)
    }
}
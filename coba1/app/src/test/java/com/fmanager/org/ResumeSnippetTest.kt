package com.fmanager.org

import com.fmanager.org.ui.editor.buildResumeSnippet
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeSnippetTest {
    @Test
    fun buildResumeSnippet_handlesEmptyAndSingleLine() {
        assertEquals(listOf(1 to ""), buildResumeSnippet("", cursorLine = 0))
        assertEquals(listOf(1 to "hello"), buildResumeSnippet("hello", cursorLine = 0))
    }

    @Test
    fun buildResumeSnippet_picksWindowAroundCursorAndStripsCrLf() {
        val text = "line1\r\nline2\r\nline3\r\nline4"
        assertEquals(
            listOf(1 to "line1", 2 to "line2"),
            buildResumeSnippet(text, cursorLine = 0),
        )
        assertEquals(
            listOf(2 to "line2", 3 to "line3"),
            buildResumeSnippet(text, cursorLine = 2),
        )
        assertEquals(
            listOf(3 to "line3", 4 to "line4"),
            buildResumeSnippet(text, cursorLine = 99),
        )
    }

    @Test
    fun buildResumeSnippet_truncatesVeryLongLines() {
        val huge = "a".repeat(300)
        val res = buildResumeSnippet(huge, cursorLine = 0, maxLineChars = 10)
        assertEquals(listOf(1 to "aaaaaaaaaa…"), res)
    }
}
package com.fmanager.org

import com.fmanager.org.util.formatSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatTest {
    @Test
    fun bytesBelowKilobyte() {
        assertEquals("0 B", formatSize(0))
        assertEquals("512 B", formatSize(512))
    }

    @Test
    fun scalesToLargerUnits() {
        assertTrue(formatSize(1536).endsWith(" KB"))
        assertTrue(formatSize(5L * 1024 * 1024).endsWith(" MB"))
        assertTrue(formatSize(3L * 1024 * 1024 * 1024).endsWith(" GB"))
    }
}

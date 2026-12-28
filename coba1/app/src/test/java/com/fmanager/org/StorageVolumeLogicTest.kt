package com.fmanager.org

import com.fmanager.org.data.StorageKind
import com.fmanager.org.data.StorageVolumeInfo
import com.fmanager.org.data.StorageVolumeLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageVolumeLogicTest {

    private val internal = StorageVolumeInfo(
        id = "primary",
        path = "/storage/emulated/0",
        label = "Internal",
        kind = StorageKind.INTERNAL,
        isPrimary = true,
        accessible = true,
        freeBytes = 100L,
        totalBytes = 200L,
        freeText = "100 B",
        totalText = "200 B",
    )
    private val sdCard = StorageVolumeInfo(
        id = "ABCD-1234",
        path = "/storage/ABCD-1234",
        label = "SD Card",
        kind = StorageKind.SD_CARD,
        isPrimary = false,
        accessible = true,
        freeBytes = 50L,
        totalBytes = 100L,
        freeText = "50 B",
        totalText = "100 B",
    )
    private val usbOtg = StorageVolumeInfo(
        id = "USB-9999",
        path = "/storage/USB-9999",
        label = "USB Drive",
        kind = StorageKind.USB,
        isPrimary = false,
        accessible = false,
        freeBytes = 0L,
        totalBytes = 0L,
        freeText = "",
        totalText = "",
    )

    @Test
    fun classifyKind_detectsInternalSdAndUsb() {
        assertEquals(StorageKind.INTERNAL, StorageVolumeLogic.classifyKind(true, "Internal", "/storage/emulated/0"))
        assertEquals(StorageKind.USB, StorageVolumeLogic.classifyKind(false, "SanDisk USB Drive", "/storage/1111-2222"))
        assertEquals(StorageKind.USB, StorageVolumeLogic.classifyKind(false, "OTG storage", "/storage/1111-2222"))
        assertEquals(StorageKind.SD_CARD, StorageVolumeLogic.classifyKind(false, "External SD", "/storage/ABCD-1234"))
    }

    @Test
    fun findActiveVolume_matchesLongestPathAndIgnoresUnknownSibling() {
        val list = listOf(internal, sdCard, usbOtg)
        assertEquals(internal, StorageVolumeLogic.findActiveVolume("/storage/emulated/0/Download", list))
        assertEquals(sdCard, StorageVolumeLogic.findActiveVolume("/storage/ABCD-1234/DCIM", list))
        assertNull(StorageVolumeLogic.findActiveVolume("/storage/ABCD-12345/fake", list))
    }

    @Test
    fun canGoUpWithinVolume_stopsAtVolumeRoot() {
        assertFalse(StorageVolumeLogic.canGoUpWithinVolume("/storage/emulated/0", "/storage/emulated/0"))
        assertTrue(StorageVolumeLogic.canGoUpWithinVolume("/storage/emulated/0/Download", "/storage/emulated/0"))
        assertFalse(StorageVolumeLogic.canGoUpWithinVolume("/storage/ABCD-1234", "/storage/ABCD-1234"))
        assertTrue(StorageVolumeLogic.canGoUpWithinVolume("/storage/ABCD-1234/Music", "/storage/ABCD-1234"))
    }
}
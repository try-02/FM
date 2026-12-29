package com.fmanager.org

import com.fmanager.org.data.BrowserCategory
import com.fmanager.org.data.BrowserDatePreset
import com.fmanager.org.data.BrowserFilterState
import com.fmanager.org.data.BrowserSizePreset
import com.fmanager.org.data.BrowserSort
import com.fmanager.org.data.BrowserTypeFilter
import com.fmanager.org.data.FileItem
import com.fmanager.org.data.FileRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset

class BrowserFilterSortTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 29)
    private val todayDay = today.toEpochDay()

    private fun epochMillis(daysAgo: Long): Long =
        today.minusDays(daysAgo).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun sampleItems(): List<FileItem> = listOf(
        FileItem("zeta", "/root/zeta", true, 0L, epochMillis(2), "", ""),
        FileItem("Alpha", "/root/Alpha", true, 0L, epochMillis(0), "", ""),
        FileItem("notes.md", "/root/notes.md", false, 50L * 1024L, epochMillis(1), "50 KB", ""),
        FileItem("app.apk", "/root/app.apk", false, 15L * 1024L * 1024L, epochMillis(10), "15 MB", ""),
        FileItem("Main.kt", "/root/Main.kt", false, 200L * 1024L, epochMillis(0), "200 KB", ""),
        FileItem("data.json", "/root/data.json", false, 2L * 1024L * 1024L, epochMillis(40), "2 MB", ""),
        FileItem("backup.zip", "/root/backup.zip", false, 5L * 1024L * 1024L, epochMillis(5), "5 MB", ""),
    )

    @Test
    fun extensionLower_handlesDotfilesAndMultipleDots() {
        assertEquals("kts", FileRepository.extensionLower("build.gradle.kts"))
        assertEquals("", FileRepository.extensionLower(".gitignore"))
        assertEquals("", FileRepository.extensionLower("Makefile"))
        assertEquals("", FileRepository.extensionLower("trailing."))
        assertEquals("apk", FileRepository.extensionLower("APP.APK"))
    }

    @Test
    fun filterAndSort_ordersFoldersAndFilesAcrossAllSortModes() {
        val items = sampleItems()

        val byName = FileRepository.filterAndSort(items, BrowserFilterState(), BrowserSort.NAME, zone, todayDay)
        assertEquals(listOf("Alpha", "zeta"), byName.folders.map { it.name })
        assertEquals(
            listOf("app.apk", "backup.zip", "data.json", "Main.kt", "notes.md"),
            byName.files.map { it.name },
        )

        val byDate = FileRepository.filterAndSort(items, BrowserFilterState(), BrowserSort.DATE, zone, todayDay)
        assertEquals(listOf("Alpha", "zeta"), byDate.folders.map { it.name })
        assertEquals(
            listOf("Main.kt", "notes.md", "backup.zip", "app.apk", "data.json"),
            byDate.files.map { it.name },
        )

        val bySize = FileRepository.filterAndSort(items, BrowserFilterState(), BrowserSort.SIZE, zone, todayDay)
        assertEquals(
            listOf("app.apk", "backup.zip", "data.json", "Main.kt", "notes.md"),
            bySize.files.map { it.name },
        )

        val byType = FileRepository.filterAndSort(items, BrowserFilterState(), BrowserSort.TYPE, zone, todayDay)
        assertEquals(
            listOf("app.apk", "data.json", "Main.kt", "notes.md", "backup.zip"),
            byType.files.map { it.name },
        )
    }

    @Test
    fun filterAndSort_filtersByTypeAndMultipleCategories() {
        val items = sampleItems()

        val dirsOnly = FileRepository.filterAndSort(
            items,
            BrowserFilterState(typeFilter = BrowserTypeFilter.DIRS_ONLY),
            BrowserSort.NAME,
            zone,
            todayDay,
        )
        assertEquals(2, dirsOnly.folders.size)
        assertTrue(dirsOnly.files.isEmpty())

        val codeOrApp = FileRepository.filterAndSort(
            items,
            BrowserFilterState(categories = setOf(BrowserCategory.CODE, BrowserCategory.APP)),
            BrowserSort.NAME,
            zone,
            todayDay,
        )
        assertTrue(codeOrApp.folders.isEmpty())
        assertEquals(listOf("app.apk", "Main.kt"), codeOrApp.files.map { it.name })

        val archives = FileRepository.filterAndSort(
            items,
            BrowserFilterState(categories = setOf(BrowserCategory.ARCHIVE)),
            BrowserSort.NAME,
            zone,
            todayDay,
        )
        assertEquals(listOf("backup.zip"), archives.files.map { it.name })
    }

    @Test
    fun filterAndSort_filtersBySizePresetAndCustomBounds() {
        val items = sampleItems()

        val large = FileRepository.filterAndSort(
            items,
            BrowserFilterState(sizePreset = BrowserSizePreset.LARGE),
            BrowserSort.NAME,
            zone,
            todayDay,
        )
        assertEquals(listOf("backup.zip", "data.json"), large.files.map { it.name })

        val custom = FileRepository.filterAndSort(
            items,
            BrowserFilterState(
                sizePreset = BrowserSizePreset.LARGE,
                minSizeBytes = 100L * 1024L,
                maxSizeBytes = 3L * 1024L * 1024L,
            ),
            BrowserSort.NAME,
            zone,
            todayDay,
        )
        assertEquals(listOf("data.json", "Main.kt"), custom.files.map { it.name })

        val reversed = FileRepository.filterAndSort(
            items,
            BrowserFilterState(minSizeBytes = 5000L, maxSizeBytes = 100L),
            BrowserSort.NAME,
            zone,
            todayDay,
        )
        assertTrue(reversed.combined.isEmpty())
    }

    @Test
    fun filterAndSort_filtersByDatePresetAndCustomRange() {
        val items = sampleItems()

        val last7 = FileRepository.filterAndSort(
            items,
            BrowserFilterState(datePreset = BrowserDatePreset.LAST_7_DAYS),
            BrowserSort.NAME,
            zone,
            todayDay,
        )
        assertEquals(listOf("Alpha", "zeta"), last7.folders.map { it.name })
        assertEquals(listOf("backup.zip", "Main.kt", "notes.md"), last7.files.map { it.name })

        val custom = FileRepository.filterAndSort(
            items,
            BrowserFilterState(
                fromEpochDay = today.minusDays(10).toEpochDay(),
                toEpochDay = today.minusDays(2).toEpochDay(),
            ),
            BrowserSort.NAME,
            zone,
            todayDay,
        )
        assertEquals(listOf("zeta"), custom.folders.map { it.name })
        assertEquals(listOf("app.apk", "backup.zip"), custom.files.map { it.name })

        val activeFilter = BrowserFilterState(
            typeFilter = BrowserTypeFilter.FILES_ONLY,
            categories = setOf(BrowserCategory.DOC, BrowserCategory.DATA),
            sizePreset = BrowserSizePreset.SMALL,
            datePreset = BrowserDatePreset.TODAY,
        )
        assertEquals(5, activeFilter.activeFilterCount)
    }

    @Test
    fun countChildren_respectsHiddenFilesCapAndSymlinkLoop() = runBlocking {
        val dir = temp.newFolder("parent")
        File(dir, "one.txt").writeText("1")
        File(dir, ".hidden").writeText("h")
        val sub = File(dir, "sub").apply { mkdir() }
        Files.createSymbolicLink(File(dir, "loop").toPath(), dir.toPath())

        // Tanpa hidden: one.txt, sub, loop = 3
        assertEquals(3, FileRepository.countChildren(dir, showHidden = false))
        // Dengan hidden: + .hidden = 4
        assertEquals(4, FileRepository.countChildren(dir, showHidden = true))
        // Batas cap = 2 -> mengembalikan cap + 1 = 3
        assertEquals(3, FileRepository.countChildren(dir, showHidden = false, cap = 2))
        // Folder kosong
        assertEquals(0, FileRepository.countChildren(sub, showHidden = false))
        // File biasa / tidak ada -> -1
        assertEquals(-1, FileRepository.countChildren(File(dir, "one.txt"), showHidden = false))
        assertEquals(-1, FileRepository.countChildren(File(dir, "missing"), showHidden = false))
    }
}
package com.fmanager.org
import com.fmanager.org.data.FileSearchRepository
import com.fmanager.org.data.NameMatchMode
import com.fmanager.org.data.SearchEvent
import com.fmanager.org.data.SearchQuery
import com.fmanager.org.data.SearchResultItem
import com.fmanager.org.data.SearchTypeFilter
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
class FileSearchRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()
    @Test
    fun searchStreaming_supportsContainsGlobAndRegexModes() = runBlocking {
        val root = temp.newFolder("proj")
        File(root, "MainActivity.kt").writeText("fun main() {}")
        File(root, "Utils.kt").writeText("object Utils {}")
        File(root, "notes.txt").writeText("hello")
        File(root, "sub").apply { mkdir() }.let {
            File(it, "Helper.java").writeText("class Helper {}")
        }
        val containsItems = collectItems(SearchQuery(rootDir = root, nameQuery = "util"))
        assertEquals(listOf("Utils.kt"), containsItems.map { it.name })
        val globItems = collectItems(SearchQuery(rootDir = root, nameQuery = "*.kt", nameMode = NameMatchMode.GLOB))
        assertEquals(setOf("MainActivity.kt", "Utils.kt"), globItems.map { it.name }.toSet())
        val regexItems = collectItems(
            SearchQuery(
                rootDir = root,
                nameQuery = "^[HU].*\\.(kt|java)$",
                nameMode = NameMatchMode.REGEX,
                caseSensitive = true,
            ),
        )
        assertEquals(setOf("Utils.kt", "Helper.java"), regexItems.map { it.name }.toSet())
    }
    @Test
    fun searchStreaming_respectsHiddenTypeAndSizeFilters() = runBlocking {
        val root = temp.newFolder("filter")
        File(root, ".secret.txt").writeText("hidden")
        File(root, "small.bin").writeBytes(ByteArray(10))
        File(root, "large.bin").writeBytes(ByteArray(500))
        File(root, "folder").mkdir()
        val noHiddenDirs = collectItems(
            SearchQuery(rootDir = root, typeFilter = SearchTypeFilter.DIRS_ONLY, includeHidden = false),
        )
        assertEquals(listOf("folder"), noHiddenDirs.map { it.name })
        val withHidden = collectItems(SearchQuery(rootDir = root, includeHidden = true))
        assertTrue(withHidden.any { it.name == ".secret.txt" })
        val sizeFiltered = collectItems(SearchQuery(rootDir = root, minSizeBytes = 100L, maxSizeBytes = 1000L))
        assertEquals(listOf("large.bin"), sizeFiltered.map { it.name })
    }
    @Test
    fun searchStreaming_doesNotFollowSymlinkLoop() = runBlocking {
        val root = temp.newFolder("sym")
        File(root, "ok.txt").writeText("aman")
        val sub = File(root, "sub").apply { mkdir() }
        Files.createSymbolicLink(File(sub, "loop").toPath(), root.toPath())
        val items = collectItems(SearchQuery(rootDir = root, nameQuery = "ok"))
        assertEquals(listOf("ok.txt"), items.map { it.name })
    }
    @Test
    fun searchStreaming_contentSearchCrossesChunkBoundaryAndSkipsBinary() = runBlocking {
        val root = temp.newFolder("content")
        val prefix = "a".repeat(90)
        val suffix = "b".repeat(90)
        File(root, "match.txt").writeText("${prefix}KATA_KUNCI_UNIK${suffix}")
        File(root, "binary.bin").writeBytes(byteArrayOf(0x00, 0x01) + "KATA_KUNCI_UNIK".toByteArray())
        File(root, "miss.txt").writeText("tidak ada kecocokan di sini")
        val items = collectItems(
            SearchQuery(
                rootDir = root,
                contentQuery = "kata_kunci_unik",
                caseSensitive = false,
                contentChunkChars = 32,
            ),
        )
        assertEquals(1, items.size)
        assertEquals("match.txt", items[0].name)
        assertNotNull(items[0].snippet)
        assertTrue(items[0].snippet!!.contains("KATA_KUNCI_UNIK"))
    }
    @Test
    fun searchStreaming_singleCharContentQueryHandlesLargeNonMatchingAndTailMatch() = runBlocking {
        val root = temp.newFolder("single_char")
        val noMatchPayload = ByteArray(1024 * 1024) { 'a'.code.toByte() }
        File(root, "nomatch.txt").writeBytes(noMatchPayload)
        val matchPayload = ByteArray(1024 * 1024) { 'a'.code.toByte() }
        matchPayload[matchPayload.lastIndex] = 'Z'.code.toByte()
        File(root, "tailmatch.txt").writeBytes(matchPayload)
        val items = collectItems(
            SearchQuery(
                rootDir = root,
                contentQuery = "z",
                caseSensitive = false,
                contentChunkChars = 512,
            ),
        )
        assertEquals(listOf("tailmatch.txt"), items.map { it.name })
        assertNotNull(items[0].snippet)
        assertTrue(items[0].snippet!!.contains("Z"))
    }
    @Test
    fun searchStreaming_enforcesMaxResultsCap() = runBlocking {
        val root = temp.newFolder("cap")
        repeat(15) { i ->
            File(root, "file_$i.txt").writeText("x")
        }
        val events = FileSearchRepository.searchStreaming(
            SearchQuery(rootDir = root, nameQuery = "file_", maxResults = 5),
        ).toList()
        val completed = events.filterIsInstance<SearchEvent.Completed>().single()
        assertEquals(5, completed.totalMatched)
        assertTrue(completed.capped)
    }
    @Test
    fun searchStreaming_invalidRegexEmitsInvalidPatternEvent() = runBlocking {
        val root = temp.newFolder("badregex")
        val events = FileSearchRepository.searchStreaming(
            SearchQuery(rootDir = root, nameQuery = "[unclosed", nameMode = NameMatchMode.REGEX),
        ).toList()
        assertEquals(listOf(SearchEvent.InvalidPattern), events)
    }
    @Test
    fun searchStreaming_globToRegexEscapesRegexMetacharacters() {
        val matcher = FileSearchRepository.compileNameMatcher("app.v1+(final)?.kt", NameMatchMode.GLOB, caseSensitive = true)
        assertNotNull(matcher)
        assertTrue(matcher!!("app.v1+(final)2.kt"))
        assertFalse(matcher("appXv1+(final)2.kt"))
    }
    private suspend fun collectItems(query: SearchQuery): List<SearchResultItem> {
        val out = mutableListOf<SearchResultItem>()
        FileSearchRepository.searchStreaming(query).collect { event ->
            if (event is SearchEvent.Batch) {
                out.addAll(event.items)
            }
        }
        return out
    }
}
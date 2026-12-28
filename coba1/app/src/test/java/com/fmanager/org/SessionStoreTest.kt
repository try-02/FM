package com.fmanager.org
import com.fmanager.org.data.AppSession
import com.fmanager.org.data.BookmarkEntry
import com.fmanager.org.data.EditorTabSnapshot
import com.fmanager.org.data.SessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
class SessionStoreTest {
    @get:Rule
    val temp = TemporaryFolder()
    @Test
    fun load_returnsEmptySessionWhenFileAbsent() = runBlocking {
        val store = SessionStore(File(temp.root, "session"))
        assertEquals(AppSession(), store.load())
    }
    @Test
    fun saveAndLoad_roundTripsTabsAndBookmarks() = runBlocking {
        val dir = File(temp.root, "session")
        val store = SessionStore(dir)
        val expected = AppSession(
            schemaVersion = SessionStore.CURRENT_SCHEMA_VERSION,
            tabs = listOf(
                EditorTabSnapshot(
                    path = "/storage/emulated/0/proyek/Main.kt",
                    cursorLine = 12,
                    cursorColumn = 4,
                    scrollX = 0,
                    scrollY = 240,
                    wordWrap = true,
                    readOnly = false,
                    fontSizeSp = 16f,
                ),
                EditorTabSnapshot(
                    path = "/storage/emulated/0/proyek/notes.md",
                    readOnly = true,
                    fontSizeSp = 13.5f,
                ),
            ),
            activeTabIndex = 1,
            bookmarks = listOf(
                BookmarkEntry(
                    path = "/storage/emulated/0/proyek",
                    label = "Proyek",
                    addedAt = 1_700_000_000_000L,
                ),
            ),
        )
        store.save(expected)
        assertEquals(expected, store.load())
    }
    @Test
    fun save_sanitizesInvalidFieldsAndDuplicates() = runBlocking {
        val store = SessionStore(File(temp.root, "session"))
        val dirty = AppSession(
            tabs = listOf(
                EditorTabSnapshot(path = "   "),
                EditorTabSnapshot(
                    path = " /a/b.kt ",
                    cursorLine = -10,
                    cursorColumn = -2,
                    scrollX = -5,
                    scrollY = -1,
                    fontSizeSp = Float.NaN,
                    pagedPageIndex = -3,
                    draftId = "../evil",
                ),
                EditorTabSnapshot(path = "/a/b.kt", cursorLine = 99),
                EditorTabSnapshot(path = "/a/c.kt", fontSizeSp = 80f, draftId = "valid-draft_1"),
                EditorTabSnapshot(path = "/a/d.kt", fontSizeSp = 2f),
            ),
            activeTabIndex = 99,
            bookmarks = listOf(
                BookmarkEntry(path = "", label = "Kosong"),
                BookmarkEntry(path = "/folder/Download", label = "   ", addedAt = -5L),
                BookmarkEntry(path = "/folder/Download", label = "Duplikat"),
            ),
        )
        store.save(dirty)
        val loaded = store.load()
        assertEquals(3, loaded.tabs.size)
        assertEquals("/a/b.kt", loaded.tabs[0].path)
        assertEquals(0, loaded.tabs[0].cursorLine)
        assertEquals(0, loaded.tabs[0].cursorColumn)
        assertEquals(0, loaded.tabs[0].scrollX)
        assertEquals(0, loaded.tabs[0].scrollY)
        assertEquals(0, loaded.tabs[0].pagedPageIndex)
        assertNull(loaded.tabs[0].draftId)
        assertEquals(SessionStore.DEFAULT_FONT_SP, loaded.tabs[0].fontSizeSp, 0.001f)
        assertEquals(SessionStore.MAX_FONT_SP, loaded.tabs[1].fontSizeSp, 0.001f)
        assertEquals("valid-draft_1", loaded.tabs[1].draftId)
        assertEquals(SessionStore.MIN_FONT_SP, loaded.tabs[2].fontSizeSp, 0.001f)
        assertEquals(2, loaded.activeTabIndex)
        assertEquals(1, loaded.bookmarks.size)
        assertEquals("Download", loaded.bookmarks[0].label)
        assertEquals(0L, loaded.bookmarks[0].addedAt)
    }
    @Test
    fun load_returnsEmptyOnCorruptedJson() = runBlocking {
        val dir = File(temp.root, "session").apply { mkdirs() }
        File(dir, "session.json").writeText("{rusak: [123", Charsets.UTF_8)
        val store = SessionStore(dir)
        assertEquals(AppSession(), store.load())
    }
    @Test
    fun load_ignoresUnknownJsonKeys() = runBlocking {
        val dir = File(temp.root, "session").apply { mkdirs() }
        File(dir, "session.json").writeText(
            """
            {
              "schemaVersion": 99,
              "unknownFutureField": "ok",
              "tabs": [
                { "path": "/tmp/a.kt", "futureFlag": true }
              ],
              "activeTabIndex": 0,
              "bookmarks": []
            }
            """.trimIndent(),
            Charsets.UTF_8,
        )
        val store = SessionStore(dir)
        val loaded = store.load()
        assertEquals(1, loaded.tabs.size)
        assertEquals("/tmp/a.kt", loaded.tabs[0].path)
    }
    @Test
    fun save_leavesNoTempFilesBehind() = runBlocking {
        val dir = File(temp.root, "session")
        val store = SessionStore(dir)
        store.save(AppSession(tabs = listOf(EditorTabSnapshot(path = "/a.txt"))))
        store.save(AppSession(tabs = listOf(EditorTabSnapshot(path = "/b.txt"))))
        val names = dir.listFiles()?.map { it.name }.orEmpty()
        assertEquals(listOf("session.json"), names)
    }
    @Test
    fun drafts_saveLoadAndPruneOrphansOnSaveTabsAndClearTabs() = runBlocking {
        val dir = File(temp.root, "session")
        val store = SessionStore(dir)
        assertTrue(store.saveDraft("d1", "isi satu"))
        assertTrue(store.saveDraft("d2", "isi dua"))
        assertFalse(store.saveDraft("../bad", "x"))
        assertEquals("isi satu", store.loadDraft("d1"))
        store.saveTabs(
            listOf(EditorTabSnapshot(path = "/a.kt", draftId = "d1")),
            activeTabIndex = 0,
        )
        assertEquals("isi satu", store.loadDraft("d1"))
        assertNull(store.loadDraft("d2"))
        store.clearTabs()
        assertNull(store.loadDraft("d1"))
        assertFalse(File(dir, "drafts").exists())
    }
    @Test
    fun saveTabsAndClearTabs_preserveBookmarks() = runBlocking {
        val store = SessionStore(File(temp.root, "session"))
        store.addBookmark("/docs", "Dokumen", addedAt = 100L)
        store.saveTabs(listOf(EditorTabSnapshot(path = "/docs/a.txt")), activeTabIndex = 0)
        var loaded = store.load()
        assertEquals(1, loaded.tabs.size)
        assertEquals(1, loaded.bookmarks.size)
        store.clearTabs()
        loaded = store.load()
        assertTrue(loaded.tabs.isEmpty())
        assertEquals(1, loaded.bookmarks.size)
        assertEquals("Dokumen", loaded.bookmarks[0].label)
    }
    @Test
    fun addAndRemoveBookmark_updateAndPreserveTabs() = runBlocking {
        val store = SessionStore(File(temp.root, "session"))
        store.saveTabs(listOf(EditorTabSnapshot(path = "/code/Main.kt")), activeTabIndex = 0)
        store.addBookmark("/code", "Code", addedAt = 1L)
        store.addBookmark("/code", "Kode Utama", addedAt = 2L)
        var loaded = store.load()
        assertEquals(1, loaded.bookmarks.size)
        assertEquals("Kode Utama", loaded.bookmarks[0].label)
        assertEquals(1, loaded.tabs.size)
        store.removeBookmark("/code")
        loaded = store.load()
        assertTrue(loaded.bookmarks.isEmpty())
        assertEquals(1, loaded.tabs.size)
    }
    @Test
    fun concurrentUpdates_doNotLoseEntries() = runBlocking {
        val store = SessionStore(File(temp.root, "session"))
        val jobs = (0 until 20).map { i ->
            async(Dispatchers.Default) {
                store.addBookmark("/dir/$i", "Folder $i", addedAt = i.toLong())
            }
        }
        jobs.awaitAll()
        val loaded = store.load()
        assertEquals(20, loaded.bookmarks.size)
    }
}
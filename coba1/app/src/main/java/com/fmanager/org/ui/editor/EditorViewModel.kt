package com.fmanager.org.ui.editor

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fmanager.org.R
import com.fmanager.org.data.EditorTabSnapshot
import com.fmanager.org.data.LineEnding
import com.fmanager.org.data.SessionStore
import com.fmanager.org.data.TextFileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

data class EditorSnack(
    val textRes: Int,
    val count: Int = 0,
    val isPlural: Boolean = false,
)

sealed interface EditorPrompt {
    data class BinaryFileConfirm(val file: File, val sizeBytes: Long) : EditorPrompt
    data class CloseTabConfirm(val tabId: String, val fileName: String) : EditorPrompt
    data class ExitAppConfirm(val openCount: Int, val dirtyNames: List<String>) : EditorPrompt
}

data class EditorTab(
    val id: String,
    val path: String,
    val name: String,
    val loading: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
    val isDirty: Boolean = false,
    val isBinary: Boolean = false,
    val isPagedMode: Boolean = false,
    val pagedPageIndex: Int = 0,
    val pagedTotalPages: Int = 1,
    val pagedContent: String = "",
    val pagedTotalBytes: Long = 0L,
    val canForceFullLoad: Boolean = false,
    val wordWrap: Boolean = false,
    val readOnly: Boolean = false,
    val syntaxHighlighting: Boolean = false,
    val fontSizeSp: Float = SessionStore.DEFAULT_FONT_SP,
    val cursorLine: Int = 0,
    val lineEnding: LineEnding = LineEnding.LF,
    val bufferVersion: Int = 0,
)

data class SearchUiState(
    val open: Boolean = false,
    val showReplace: Boolean = false,
    val query: String = "",
    val replacement: String = "",
    val caseSensitive: Boolean = false,
    val useRegex: Boolean = false,
    val searching: Boolean = false,
    val invalidRegex: Boolean = false,
    val capped: Boolean = false,
    val matches: List<SearchMatch> = emptyList(),
    val activeMatchIndex: Int = 0,
    val jumpVersion: Int = 0,
) {
    val activeMatch: SearchMatch? get() = matches.getOrNull(activeMatchIndex)
}

data class EditorUi(
    val tabs: List<EditorTab> = emptyList(),
    val activeTabIndex: Int = 0,
    val immersive: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val saving: Boolean = false,
    val search: SearchUiState = SearchUiState(),
    val prompt: EditorPrompt? = null,
) {
    val activeTab: EditorTab? get() = tabs.getOrNull(activeTabIndex)
}

/**
 * Mengelola multi-tab editor, buffer teks berbatas RAM, Cari & Ganti asinkron, dan sesi tutup/keluar.
 */
class EditorViewModel(
    private val sessionStore: SessionStore,
) : ViewModel() {

    private val _ui = MutableStateFlow(EditorUi())
    val ui: StateFlow<EditorUi> = _ui.asStateFlow()

    private val _snack = Channel<EditorSnack>(capacity = Channel.BUFFERED)
    val snack: Flow<EditorSnack> = _snack.receiveAsFlow()

    // Cache LRU buffer teks per tabId. Tab bersih tidak aktif bisa dibersihkan jika melebihi anggaran RAM.
    private val buffers = LinkedHashMap<String, String>(8, 0.75f, true)
    private val loadJobs = mutableMapOf<String, Job>()
    private var openJob: Job? = null
    private var saveJob: Job? = null
    private var searchJob: Job? = null

    init {
        restoreSavedSession()
    }

    fun bufferTextFor(tabId: String): String? = buffers[tabId]

    private fun restoreSavedSession() {
        viewModelScope.launch {
            val session = sessionStore.load()
            if (session.tabs.isEmpty()) return@launch
            val existingTabs = withContext(Dispatchers.IO) {
                session.tabs.mapNotNull { snap ->
                    val path = File(snap.path).toPath()
                    if (Files.isRegularFile(path)) {
                        val size = try {
                            Files.size(path)
                        } catch (_: IOException) {
                            0L
                        }
                        snap to size
                    } else {
                        null
                    }
                }
            }
            if (existingTabs.isEmpty()) return@launch

            val restored = existingTabs.map { (snap, size) ->
                val f = File(snap.path)
                val name = f.name.ifEmpty { snap.path }
                EditorTab(
                    id = UUID.randomUUID().toString(),
                    path = snap.path,
                    name = name,
                    wordWrap = snap.wordWrap,
                    readOnly = snap.readOnly,
                    syntaxHighlighting = TextMateSetup.shouldAutoHighlight(
                        name = name,
                        sizeBytes = size,
                        isBinary = false,
                        isPagedMode = false,
                    ),
                    fontSizeSp = snap.fontSizeSp.coerceIn(
                        SessionStore.MIN_FONT_SP,
                        SessionStore.MAX_FONT_SP,
                    ),
                    cursorLine = snap.cursorLine.coerceAtLeast(0),
                    pagedTotalBytes = size,
                )
            }
            val safeIndex = session.activeTabIndex.coerceIn(0, restored.lastIndex)
            _ui.update { s ->
                if (s.tabs.isNotEmpty()) s
                else s.copy(tabs = restored, activeTabIndex = safeIndex)
            }
        }
    }

    fun ensureActiveTabLoaded() {
        val active = _ui.value.activeTab ?: return
        if (active.loading || active.errorRes != null) return
        if (!active.isPagedMode && buffers[active.id] == null) {
            loadFullIntoTab(active.id, File(active.path), isBinary = active.isBinary)
        }
    }

    fun openFile(file: File, onNavigateToEditor: () -> Unit = {}) {
        val normalizedPath = normalizePath(file)
        val existingIdx = _ui.value.tabs.indexOfFirst { it.path == normalizedPath }
        if (existingIdx >= 0) {
            selectTab(existingIdx)
            onNavigateToEditor()
            return
        }

        openJob?.cancel()
        openJob = viewModelScope.launch {
            try {
                val probe = TextFileRepository.probe(file)
                if (probe.isBinary) {
                    _ui.update {
                        it.copy(
                            prompt = EditorPrompt.BinaryFileConfirm(
                                file = File(normalizedPath),
                                sizeBytes = probe.sizeBytes,
                            ),
                        )
                    }
                    return@launch
                }
                val paged = probe.sizeBytes > TextFileRepository.FULL_EDITOR_LIMIT_BYTES
                addAndLoadTab(
                    file = File(normalizedPath),
                    isBinary = false,
                    readOnly = paged,
                    paged = paged,
                    totalBytes = probe.sizeBytes,
                    lineEnding = probe.preferredLineEnding,
                )
                onNavigateToEditor()
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _snack.trySend(EditorSnack(R.string.editor_load_failed))
            } catch (_: SecurityException) {
                _snack.trySend(EditorSnack(R.string.editor_load_failed))
            }
        }
    }

    fun openBinaryReadOnly(
        file: File,
        forcePaged: Boolean,
        onNavigateToEditor: () -> Unit = {},
    ) {
        dismissPrompt()
        val normalizedPath = normalizePath(file)
        val existingIdx = _ui.value.tabs.indexOfFirst { it.path == normalizedPath }
        if (existingIdx >= 0) {
            selectTab(existingIdx)
            onNavigateToEditor()
            return
        }

        openJob?.cancel()
        openJob = viewModelScope.launch {
            try {
                val probe = TextFileRepository.probe(file)
                val usePaged = forcePaged || probe.sizeBytes > TextFileRepository.FULL_EDITOR_LIMIT_BYTES
                addAndLoadTab(
                    file = File(normalizedPath),
                    isBinary = true,
                    readOnly = true,
                    paged = usePaged,
                    totalBytes = probe.sizeBytes,
                    lineEnding = probe.preferredLineEnding,
                )
                onNavigateToEditor()
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _snack.trySend(EditorSnack(R.string.editor_load_failed))
            } catch (_: SecurityException) {
                _snack.trySend(EditorSnack(R.string.editor_load_failed))
            }
        }
    }

    fun forceLoadFullActiveTab() {
        val active = _ui.value.activeTab ?: return
        if (!active.isPagedMode || active.loading) return
        if (active.pagedTotalBytes > TextFileRepository.HARD_FULL_EDITOR_LIMIT_BYTES) {
            _snack.trySend(EditorSnack(R.string.editor_too_large))
            return
        }
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map {
                    if (it.id == active.id) {
                        it.copy(
                            isPagedMode = false,
                            pagedContent = "",
                            canForceFullLoad = false,
                            readOnly = it.isBinary,
                            syntaxHighlighting = TextMateSetup.shouldAutoHighlight(
                                name = it.name,
                                sizeBytes = it.pagedTotalBytes,
                                isBinary = it.isBinary,
                                isPagedMode = false,
                            ),
                            loading = true,
                            errorRes = null,
                        )
                    } else {
                        it
                    }
                },
            )
        }
        loadFullIntoTab(active.id, File(active.path), isBinary = active.isBinary)
    }

    private fun addAndLoadTab(
        file: File,
        isBinary: Boolean,
        readOnly: Boolean,
        paged: Boolean,
        totalBytes: Long,
        lineEnding: LineEnding,
    ) {
        val id = UUID.randomUUID().toString()
        val name = file.name.ifEmpty { file.absolutePath }
        val tab = EditorTab(
            id = id,
            path = file.absolutePath,
            name = name,
            loading = true,
            isBinary = isBinary,
            isPagedMode = paged,
            pagedTotalBytes = totalBytes,
            canForceFullLoad = paged && totalBytes <= TextFileRepository.HARD_FULL_EDITOR_LIMIT_BYTES,
            readOnly = readOnly,
            syntaxHighlighting = TextMateSetup.shouldAutoHighlight(
                name = name,
                sizeBytes = totalBytes,
                isBinary = isBinary,
                isPagedMode = paged,
            ),
            lineEnding = lineEnding,
        )
        _ui.update { s ->
            val updated = s.tabs + tab
            s.copy(
                tabs = updated,
                activeTabIndex = updated.lastIndex,
                canUndo = false,
                canRedo = false,
            )
        }
        if (paged) {
            loadPagedIntoTab(id, file, pageIndex = 0, sanitizeBinary = isBinary)
        } else {
            loadFullIntoTab(id, file, isBinary = isBinary)
        }
    }

    private fun loadFullIntoTab(tabId: String, file: File, isBinary: Boolean) {
        loadJobs[tabId]?.cancel()
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map {
                    if (it.id == tabId) it.copy(loading = true, errorRes = null) else it
                },
            )
        }
        loadJobs[tabId] = viewModelScope.launch {
            try {
                val result = TextFileRepository.loadFullText(file)
                buffers[tabId] = result.text
                evictCleanInactiveBuffers(keepTabId = tabId)
                _ui.update { s ->
                    s.copy(
                        tabs = s.tabs.map { tab ->
                            if (tab.id == tabId) {
                                tab.copy(
                                    loading = false,
                                    errorRes = null,
                                    isBinary = isBinary,
                                    lineEnding = result.lineEnding,
                                    pagedTotalBytes = result.sizeBytes,
                                    syntaxHighlighting = TextMateSetup.shouldAutoHighlight(
                                        name = tab.name,
                                        sizeBytes = result.sizeBytes,
                                        isBinary = isBinary,
                                        isPagedMode = false,
                                    ),
                                    bufferVersion = tab.bufferVersion + 1,
                                )
                            } else {
                                tab
                            }
                        },
                        canUndo = false,
                        canRedo = false,
                    )
                }
                if (_ui.value.activeTab?.id == tabId && _ui.value.search.open) {
                    scheduleSearch(debounceMs = 0L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _ui.update { s ->
                    s.copy(
                        tabs = s.tabs.map {
                            if (it.id == tabId) it.copy(loading = false, errorRes = R.string.editor_load_failed)
                            else it
                        },
                    )
                }
                _snack.trySend(EditorSnack(R.string.editor_load_failed))
            } catch (_: SecurityException) {
                _ui.update { s ->
                    s.copy(
                        tabs = s.tabs.map {
                            if (it.id == tabId) it.copy(loading = false, errorRes = R.string.editor_load_failed)
                            else it
                        },
                    )
                }
                _snack.trySend(EditorSnack(R.string.editor_load_failed))
            }
        }
    }

    fun loadPagedPage(tabId: String, pageIndex: Int) {
        val tab = _ui.value.tabs.firstOrNull { it.id == tabId } ?: return
        loadPagedIntoTab(tabId, File(tab.path), pageIndex = pageIndex, sanitizeBinary = tab.isBinary)
    }

    private fun loadPagedIntoTab(
        tabId: String,
        file: File,
        pageIndex: Int,
        sanitizeBinary: Boolean,
    ) {
        loadJobs[tabId]?.cancel()
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map {
                    if (it.id == tabId) it.copy(loading = true, errorRes = null) else it
                },
            )
        }
        loadJobs[tabId] = viewModelScope.launch {
            try {
                val res = TextFileRepository.loadPage(
                    file = file,
                    pageIndex = pageIndex,
                    sanitizeBinary = sanitizeBinary,
                )
                _ui.update { s ->
                    s.copy(
                        tabs = s.tabs.map { tab ->
                            if (tab.id == tabId) {
                                tab.copy(
                                    loading = false,
                                    errorRes = null,
                                    isPagedMode = true,
                                    pagedPageIndex = res.pageIndex,
                                    pagedTotalPages = res.totalPages,
                                    pagedContent = res.pageText,
                                    pagedTotalBytes = res.totalBytes,
                                    canForceFullLoad = res.totalBytes <= TextFileRepository.HARD_FULL_EDITOR_LIMIT_BYTES,
                                )
                            } else {
                                tab
                            }
                        },
                    )
                }
                if (_ui.value.activeTab?.id == tabId && _ui.value.search.open) {
                    scheduleSearch(debounceMs = 0L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _ui.update { s ->
                    s.copy(
                        tabs = s.tabs.map {
                            if (it.id == tabId) it.copy(loading = false, errorRes = R.string.editor_load_failed)
                            else it
                        },
                    )
                }
                _snack.trySend(EditorSnack(R.string.editor_load_failed))
            } catch (_: SecurityException) {
                _ui.update { s ->
                    s.copy(
                        tabs = s.tabs.map {
                            if (it.id == tabId) it.copy(loading = false, errorRes = R.string.editor_load_failed)
                            else it
                        },
                    )
                }
                _snack.trySend(EditorSnack(R.string.editor_load_failed))
            }
        }
    }

    fun selectTab(index: Int) {
        val current = _ui.value
        if (index !in current.tabs.indices) return
        val target = current.tabs[index]
        _ui.update {
            it.copy(
                activeTabIndex = index,
                canUndo = false,
                canRedo = false,
                search = if (it.search.open) {
                    it.search.copy(matches = emptyList(), activeMatchIndex = 0, capped = false)
                } else {
                    it.search
                },
            )
        }
        if (!target.isPagedMode && buffers[target.id] == null && !target.loading) {
            loadFullIntoTab(target.id, File(target.path), isBinary = target.isBinary)
        } else if (_ui.value.search.open) {
            scheduleSearch(debounceMs = 0L)
        }
    }

    fun requestCloseTab(tabId: String) {
        val tab = _ui.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.isDirty) {
            _ui.update { it.copy(prompt = EditorPrompt.CloseTabConfirm(tab.id, tab.name)) }
        } else {
            removeTab(tabId)
        }
    }

    fun confirmCloseTabSave(tabId: String) {
        dismissPrompt()
        if (saveJob?.isActive == true) return
        val tab = _ui.value.tabs.firstOrNull { it.id == tabId } ?: return
        val text = buffers[tab.id] ?: return
        saveJob = viewModelScope.launch {
            _ui.update { it.copy(saving = true) }
            try {
                TextFileRepository.saveText(File(tab.path), text, tab.lineEnding)
                _ui.update { it.copy(saving = false) }
                removeTab(tabId)
                _snack.trySend(EditorSnack(R.string.editor_saved))
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _ui.update { it.copy(saving = false) }
                _snack.trySend(EditorSnack(R.string.editor_save_failed))
            } catch (_: SecurityException) {
                _ui.update { it.copy(saving = false) }
                _snack.trySend(EditorSnack(R.string.editor_save_failed))
            }
        }
    }

    fun confirmCloseTabDiscard(tabId: String) {
        dismissPrompt()
        removeTab(tabId)
    }

    private fun removeTab(tabId: String) {
        loadJobs.remove(tabId)?.cancel()
        buffers.remove(tabId)
        _ui.update { s ->
            val removedIdx = s.tabs.indexOfFirst { it.id == tabId }
            if (removedIdx < 0) return@update s
            val remaining = s.tabs.filterNot { it.id == tabId }
            val nextIdx = when {
                remaining.isEmpty() -> 0
                s.activeTabIndex > removedIdx -> s.activeTabIndex - 1
                s.activeTabIndex >= remaining.size -> remaining.lastIndex
                else -> s.activeTabIndex
            }
            s.copy(
                tabs = remaining,
                activeTabIndex = nextIdx,
                immersive = if (remaining.isEmpty()) false else s.immersive,
                canUndo = false,
                canRedo = false,
                search = if (remaining.isEmpty()) {
                    s.search.copy(open = false, matches = emptyList(), activeMatchIndex = 0)
                } else {
                    s.search
                },
            )
        }
        val active = _ui.value.activeTab
        if (active != null && !active.isPagedMode && buffers[active.id] == null && !active.loading) {
            loadFullIntoTab(active.id, File(active.path), isBinary = active.isBinary)
        } else if (active != null && _ui.value.search.open) {
            scheduleSearch(debounceMs = 0L)
        }
    }

    fun syncActiveBuffer(
        tabId: String,
        text: String,
        cursorLine: Int,
        isDirty: Boolean,
        canUndo: Boolean,
        canRedo: Boolean,
    ) {
        if (_ui.value.tabs.none { it.id == tabId }) return
        val prev = buffers[tabId]
        val contentChanged = prev != text
        buffers[tabId] = text
        evictCleanInactiveBuffers(keepTabId = tabId)
        _ui.update { s ->
            val isActive = s.activeTab?.id == tabId
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == tabId) {
                        tab.copy(
                            cursorLine = cursorLine.coerceAtLeast(0),
                            isDirty = tab.isDirty || isDirty,
                        )
                    } else {
                        tab
                    }
                },
                canUndo = if (isActive) canUndo else s.canUndo,
                canRedo = if (isActive) canRedo else s.canRedo,
            )
        }
        if (contentChanged && _ui.value.activeTab?.id == tabId && _ui.value.search.open) {
            scheduleSearch(debounceMs = 0L)
        }
    }

    fun updateDirtyAndUndoState(
        tabId: String,
        isDirty: Boolean,
        canUndo: Boolean,
        canRedo: Boolean,
    ) {
        _ui.update { s ->
            val isActive = s.activeTab?.id == tabId
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == tabId && !tab.isDirty && isDirty) {
                        tab.copy(isDirty = true)
                    } else {
                        tab
                    }
                },
                canUndo = if (isActive) canUndo else s.canUndo,
                canRedo = if (isActive) canRedo else s.canRedo,
            )
        }
    }

    fun updateUndoRedoState(tabId: String, canUndo: Boolean, canRedo: Boolean) {
        _ui.update { s ->
            if (s.activeTab?.id != tabId) s
            else s.copy(canUndo = canUndo, canRedo = canRedo)
        }
    }

    fun updateFontSize(tabId: String, fontSizeSp: Float) {
        val clamped = fontSizeSp.coerceIn(SessionStore.MIN_FONT_SP, SessionStore.MAX_FONT_SP)
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == tabId) tab.copy(fontSizeSp = clamped) else tab
                },
            )
        }
    }

    fun zoomPagedText(tabId: String, deltaSp: Float) {
        val tab = _ui.value.tabs.firstOrNull { it.id == tabId } ?: return
        updateFontSize(tabId, tab.fontSizeSp + deltaSp)
    }

    fun resetZoomActiveTab() {
        val active = _ui.value.activeTab ?: return
        updateFontSize(active.id, SessionStore.DEFAULT_FONT_SP)
    }

    fun toggleWordWrapActiveTab() {
        val active = _ui.value.activeTab ?: return
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == active.id) tab.copy(wordWrap = !tab.wordWrap) else tab
                },
            )
        }
    }

    fun toggleReadOnlyActiveTab() {
        val active = _ui.value.activeTab ?: return
        if (active.isPagedMode) return
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == active.id) tab.copy(readOnly = !tab.readOnly) else tab
                },
            )
        }
    }

    fun toggleSyntaxHighlightingActiveTab() {
        val active = _ui.value.activeTab ?: return
        if (active.isPagedMode || active.isBinary) return
        if (TextMateSetup.scopeForFileName(active.name) == null) return
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == active.id) {
                        tab.copy(syntaxHighlighting = !tab.syntaxHighlighting)
                    } else {
                        tab
                    }
                },
            )
        }
    }

    fun toggleImmersive() = _ui.update { it.copy(immersive = !it.immersive) }

    fun exitImmersive() = _ui.update { it.copy(immersive = false) }

    // ---------- Cari & Ganti ----------

    fun toggleSearch() {
        val willOpen = !_ui.value.search.open
        if (willOpen) {
            _ui.update {
                it.copy(
                    immersive = false,
                    search = it.search.copy(open = true),
                )
            }
            if (_ui.value.search.query.isNotEmpty()) {
                scheduleSearch(debounceMs = 0L)
            }
        } else {
            closeSearch()
        }
    }

    fun openSearch() {
        _ui.update {
            it.copy(
                immersive = false,
                search = it.search.copy(open = true),
            )
        }
        if (_ui.value.search.query.isNotEmpty()) {
            scheduleSearch(debounceMs = 0L)
        }
    }

    fun closeSearch() {
        searchJob?.cancel()
        _ui.update {
            it.copy(
                search = it.search.copy(
                    open = false,
                    searching = false,
                    matches = emptyList(),
                    activeMatchIndex = 0,
                    capped = false,
                    invalidRegex = false,
                ),
            )
        }
    }

    fun toggleReplaceBar() {
        _ui.update { it.copy(search = it.search.copy(showReplace = !it.search.showReplace)) }
    }

    fun updateSearchQuery(query: String) {
        _ui.update { it.copy(search = it.search.copy(query = query)) }
        scheduleSearch(debounceMs = 120L)
    }

    fun updateReplacement(replacement: String) {
        _ui.update { it.copy(search = it.search.copy(replacement = replacement)) }
    }

    fun toggleCaseSensitive() {
        _ui.update { it.copy(search = it.search.copy(caseSensitive = !it.search.caseSensitive)) }
        scheduleSearch(debounceMs = 0L)
    }

    fun toggleRegex() {
        _ui.update { it.copy(search = it.search.copy(useRegex = !it.search.useRegex)) }
        scheduleSearch(debounceMs = 0L)
    }

    fun findNext() {
        val search = _ui.value.search
        if (search.matches.isEmpty()) return
        val next = (search.activeMatchIndex + 1) % search.matches.size
        _ui.update {
            it.copy(
                search = it.search.copy(
                    activeMatchIndex = next,
                    jumpVersion = it.search.jumpVersion + 1,
                ),
            )
        }
    }

    fun findPrev() {
        val search = _ui.value.search
        if (search.matches.isEmpty()) return
        val prev = if (search.activeMatchIndex <= 0) {
            search.matches.lastIndex
        } else {
            search.activeMatchIndex - 1
        }
        _ui.update {
            it.copy(
                search = it.search.copy(
                    activeMatchIndex = prev,
                    jumpVersion = it.search.jumpVersion + 1,
                ),
            )
        }
    }

    fun replaceCurrentMatch(onApply: (start: Int, end: Int, replacement: String) -> Boolean) {
        val tab = _ui.value.activeTab ?: return
        if (tab.readOnly || tab.isPagedMode) return
        val search = _ui.value.search
        val match = search.activeMatch ?: return
        val text = buffers[tab.id] ?: return

        val replacementText = EditorSearchEngine.computeSingleReplacement(
            text = text,
            match = match,
            query = search.query,
            replacement = search.replacement,
            caseSensitive = search.caseSensitive,
            useRegex = search.useRegex,
        ) ?: return

        if (onApply(match.startIndex, match.endIndex, replacementText)) {
            scheduleSearch(debounceMs = 0L, keepIndex = search.activeMatchIndex)
        }
    }

    fun replaceAllMatches(onApplyFullText: (String) -> Boolean) {
        val tab = _ui.value.activeTab ?: return
        if (tab.readOnly || tab.isPagedMode) return
        val search = _ui.value.search
        if (search.query.isEmpty() || search.invalidRegex) return
        val text = buffers[tab.id] ?: return
        val tabId = tab.id

        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _ui.update { it.copy(search = it.search.copy(searching = true)) }
            val outcome = withContext(Dispatchers.Default) {
                val ctx = currentCoroutineContext()
                EditorSearchEngine.replaceAll(
                    text = text,
                    query = search.query,
                    replacement = search.replacement,
                    caseSensitive = search.caseSensitive,
                    useRegex = search.useRegex,
                    ensureActive = { ctx.ensureActive() },
                )
            }
            if (outcome == null) {
                _ui.update {
                    it.copy(search = it.search.copy(searching = false, invalidRegex = true))
                }
                return@launch
            }
            if (_ui.value.activeTab?.id != tabId) {
                _ui.update { it.copy(search = it.search.copy(searching = false)) }
                return@launch
            }
            if (outcome.replacedCount == 0) {
                _ui.update { it.copy(search = it.search.copy(searching = false)) }
                _snack.trySend(EditorSnack(R.string.editor_nothing_replaced))
                return@launch
            }
            if (onApplyFullText(outcome.newText)) {
                _snack.trySend(
                    EditorSnack(
                        textRes = R.plurals.editor_replaced_count,
                        count = outcome.replacedCount,
                        isPlural = true,
                    ),
                )
            } else {
                _ui.update { it.copy(search = it.search.copy(searching = false)) }
            }
        }
    }

    private fun scheduleSearch(debounceMs: Long, keepIndex: Int = 0) {
        searchJob?.cancel()
        val tab = _ui.value.activeTab ?: return
        val search = _ui.value.search
        if (!search.open) return
        if (search.query.isEmpty()) {
            _ui.update {
                it.copy(
                    search = it.search.copy(
                        searching = false,
                        invalidRegex = false,
                        capped = false,
                        matches = emptyList(),
                        activeMatchIndex = 0,
                    ),
                )
            }
            return
        }

        val targetText = if (tab.isPagedMode) tab.pagedContent else (buffers[tab.id] ?: "")
        val tabId = tab.id
        val query = search.query
        val caseSensitive = search.caseSensitive
        val useRegex = search.useRegex

        searchJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            _ui.update { it.copy(search = it.search.copy(searching = true)) }
            val outcome = withContext(Dispatchers.Default) {
                val ctx = currentCoroutineContext()
                EditorSearchEngine.findMatches(
                    text = targetText,
                    query = query,
                    caseSensitive = caseSensitive,
                    useRegex = useRegex,
                    ensureActive = { ctx.ensureActive() },
                )
            }
            _ui.update { s ->
                if (s.activeTab?.id != tabId ||
                    !s.search.open ||
                    s.search.query != query ||
                    s.search.caseSensitive != caseSensitive ||
                    s.search.useRegex != useRegex
                ) {
                    return@update s
                }
                val safeIdx = if (outcome.matches.isEmpty()) {
                    0
                } else {
                    keepIndex.coerceIn(0, outcome.matches.lastIndex)
                }
                s.copy(
                    search = s.search.copy(
                        searching = false,
                        invalidRegex = outcome.invalidRegex,
                        capped = outcome.capped,
                        matches = outcome.matches,
                        activeMatchIndex = safeIdx,
                        jumpVersion = if (outcome.matches.isNotEmpty()) {
                            s.search.jumpVersion + 1
                        } else {
                            s.search.jumpVersion
                        },
                    ),
                )
            }
        }
    }

    fun dismissPrompt() = _ui.update { it.copy(prompt = null) }

    fun saveActiveTab() {
        val active = _ui.value.activeTab ?: return
        if (active.readOnly || active.isPagedMode || !active.isDirty) return
        if (saveJob?.isActive == true) return
        val text = buffers[active.id] ?: return

        saveJob = viewModelScope.launch {
            _ui.update { it.copy(saving = true) }
            try {
                val res = TextFileRepository.saveText(File(active.path), text, active.lineEnding)
                _ui.update { s ->
                    s.copy(
                        saving = false,
                        tabs = s.tabs.map { tab ->
                            if (tab.id == active.id) {
                                tab.copy(isDirty = false, pagedTotalBytes = res.sizeBytes)
                            } else {
                                tab
                            }
                        },
                    )
                }
                _snack.trySend(EditorSnack(R.string.editor_saved))
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _ui.update { it.copy(saving = false) }
                _snack.trySend(EditorSnack(R.string.editor_save_failed))
            } catch (_: SecurityException) {
                _ui.update { it.copy(saving = false) }
                _snack.trySend(EditorSnack(R.string.editor_save_failed))
            }
        }
    }

    fun requestExitApp(onExitApproved: () -> Unit) {
        val tabs = _ui.value.tabs
        if (tabs.isEmpty()) {
            onExitApproved()
            return
        }
        val dirtyNames = tabs.filter { it.isDirty }.map { it.name }
        _ui.update {
            it.copy(prompt = EditorPrompt.ExitAppConfirm(openCount = tabs.size, dirtyNames = dirtyNames))
        }
    }

    fun confirmExitSaveAndClose(onExitApproved: () -> Unit) {
        if (saveJob?.isActive == true) return
        val snapshotTabs = _ui.value.tabs
        saveJob = viewModelScope.launch {
            _ui.update { it.copy(saving = true, prompt = null) }
            try {
                for (tab in snapshotTabs) {
                    if (tab.isDirty && !tab.isPagedMode) {
                        val text = buffers[tab.id] ?: continue
                        TextFileRepository.saveText(File(tab.path), text, tab.lineEnding)
                    }
                }
                val snapshots = _ui.value.tabs.map { tab ->
                    EditorTabSnapshot(
                        path = tab.path,
                        cursorLine = tab.cursorLine,
                        wordWrap = tab.wordWrap,
                        readOnly = tab.readOnly,
                        fontSizeSp = tab.fontSizeSp,
                    )
                }
                sessionStore.saveTabs(snapshots, _ui.value.activeTabIndex)
                _ui.update { s ->
                    s.copy(
                        saving = false,
                        tabs = s.tabs.map { it.copy(isDirty = false) },
                    )
                }
                onExitApproved()
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _ui.update { it.copy(saving = false) }
                _snack.trySend(EditorSnack(R.string.editor_save_failed))
            } catch (_: SecurityException) {
                _ui.update { it.copy(saving = false) }
                _snack.trySend(EditorSnack(R.string.editor_save_failed))
            }
        }
    }

    fun confirmExitDiscardAndClose(onExitApproved: () -> Unit) {
        if (saveJob?.isActive == true) return
        saveJob = viewModelScope.launch {
            _ui.update { it.copy(saving = true, prompt = null) }
            try {
                sessionStore.clearTabs()
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                // Tetap lanjutkan keluar meski gagal membersihkan file sesi.
            } finally {
                _ui.update { it.copy(saving = false) }
            }
            onExitApproved()
        }
    }

    private fun evictCleanInactiveBuffers(keepTabId: String) {
        var totalChars = buffers.values.sumOf { it.length.toLong() }
        if (totalChars <= MAX_CACHE_CHARS) return

        val dirtyIds = _ui.value.tabs.filter { it.isDirty }.map { it.id }.toSet()
        val iterator = buffers.entries.iterator()
        while (iterator.hasNext() && totalChars > MAX_CACHE_CHARS) {
            val (id, text) = iterator.next()
            if (id != keepTabId && id !in dirtyIds) {
                totalChars -= text.length
                iterator.remove()
            }
        }
    }

    private fun normalizePath(file: File): String =
        try {
            file.toPath().toAbsolutePath().normalize().toString()
        } catch (_: Exception) {
            file.absolutePath
        }

    override fun onCleared() {
        searchJob?.cancel()
        buffers.clear()
        loadJobs.values.forEach { it.cancel() }
        loadJobs.clear()
    }

    private companion object {
        // ~12 juta karakter UTF-16 (~24 MB) menjaga heap 256 MB tetap aman untuk multi-tab.
        const val MAX_CACHE_CHARS = 12_000_000L
    }
}
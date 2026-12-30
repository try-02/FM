package com.fmanager.org.ui.editor

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fmanager.org.R
import com.fmanager.org.data.EditorTabSnapshot
import com.fmanager.org.data.FileProbe
import com.fmanager.org.data.LineEnding
import com.fmanager.org.data.SessionStore
import com.fmanager.org.data.TextFileRepository
import com.fmanager.org.data.archive.ArchiveEditOrigin
import com.fmanager.org.ui.archive.ArchiveUpdateResult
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
import java.util.UUID

data class EditorSnack(
    val textRes: Int,
    val count: Int = 0,
    val isPlural: Boolean = false,
)

data class ResumeEditorSummary(
    val fileName: String,
    val cursorLine: Int,
    val isDirty: Boolean,
    val snippetLines: List<Pair<Int, String>>,
)

sealed interface EditorPrompt {
    data class BinaryFileConfirm(val file: File, val sizeBytes: Long) : EditorPrompt
    data class CloseTabConfirm(
        val tabId: String,
        val fileName: String,
        val returnToBrowser: Boolean = false,
    ) : EditorPrompt
    data class UpdateArchiveConfirm(
        val tabId: String,
        val entryName: String,
        val tempFile: File,
        val origin: ArchiveEditOrigin,
        val closeAfter: Boolean,
        val returnToBrowser: Boolean = false,
    ) : EditorPrompt
    data class ArchiveUpdatePasswordConfirm(
        val tabId: String,
        val entryName: String,
        val tempFile: File,
        val origin: ArchiveEditOrigin,
        val closeAfter: Boolean,
        val exitAfter: Boolean,
        val wrongPassword: Boolean,
        val mayBeCorrupt: Boolean,
        val returnToBrowser: Boolean = false,
    ) : EditorPrompt
    data class ExitAppConfirm(
        val openCount: Int,
        val dirtyNames: List<String>,
        val dirtyArchiveNames: List<String> = emptyList(),
        val hasDirtyApk: Boolean = false,
    ) : EditorPrompt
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
    val pagedLoaded: Boolean = false,
    val canForceFullLoad: Boolean = false,
    val wordWrap: Boolean = false,
    val readOnly: Boolean = false,
    val syntaxHighlighting: Boolean = false,
    val fontSizeSp: Float = SessionStore.DEFAULT_FONT_SP,
    val cursorLine: Int = 0,
    val cursorColumn: Int = 0,
    val lineEnding: LineEnding = LineEnding.LF,
    val bufferVersion: Int = 0,
    val draftId: String? = null,
    val archiveOrigin: ArchiveEditOrigin? = null,
)

data class SearchUiState(
    val open: Boolean = false,
    val showReplace: Boolean = false,
    val query: String = "",
    val replacement: String = "",
    val caseSensitive: Boolean = false,
    val useRegex: Boolean = false,
    val searching: Boolean = false,
    val hasSearched: Boolean = false,
    val searchedQuery: String = "",
    val searchedCaseSensitive: Boolean = false,
    val searchedUseRegex: Boolean = false,
    val invalidRegex: Boolean = false,
    val capped: Boolean = false,
    val matches: List<SearchMatch> = emptyList(),
    val activeMatchIndex: Int = 0,
    val jumpVersion: Int = 0,
) {
    val activeMatch: SearchMatch? get() = matches.getOrNull(activeMatchIndex)
    val isResultCurrent: Boolean
        get() = hasSearched &&
            searchedQuery == query &&
            searchedCaseSensitive == caseSensitive &&
            searchedUseRegex == useRegex
}

data class EditorUi(
    val tabs: List<EditorTab> = emptyList(),
    val activeTabIndex: Int = 0,
    val restoringSession: Boolean = false,
    val immersive: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val saving: Boolean = false,
    @param:StringRes val savingStatusRes: Int? = null,
    val search: SearchUiState = SearchUiState(),
    val prompt: EditorPrompt? = null,
) {
    val activeTab: EditorTab? get() = tabs.getOrNull(activeTabIndex)
}

private class RestoredTabEntry(
    val snap: EditorTabSnapshot,
    val file: File,
    val probe: FileProbe,
    val paged: Boolean,
    val draftText: String?,
)

/**
 * Mengambil hingga 2 baris di sekitar [cursorLine] (0-based) tanpa split('\n')
 * agar hemat memori untuk file teks besar. Nomor baris hasil adalah 1-based.
 */
internal fun buildResumeSnippet(
    text: String,
    cursorLine: Int,
    maxLineChars: Int = 120,
): List<Pair<Int, String>> {
    if (text.isEmpty()) return listOf(1 to "")
    val targetStart = (cursorLine - 1).coerceAtLeast(0)
    val targetEnd = targetStart + 1

    var hit0Line = -1
    var hit0Start = 0
    var hit0End = 0
    var hit1Line = -1
    var hit1Start = 0
    var hit1End = 0

    var prevLine = -1
    var prevStart = 0
    var prevEnd = 0
    var lastLine = -1
    var lastStart = 0
    var lastEnd = 0

    var pos = 0
    var lineIdx = 0
    val len = text.length
    while (true) {
        val nl = text.indexOf('\n', pos)
        val end = if (nl >= 0) nl else len

        if (lineIdx == targetStart) {
            hit0Line = lineIdx
            hit0Start = pos
            hit0End = end
        } else if (lineIdx == targetEnd) {
            hit1Line = lineIdx
            hit1Start = pos
            hit1End = end
            break
        }

        prevLine = lastLine
        prevStart = lastStart
        prevEnd = lastEnd
        lastLine = lineIdx
        lastStart = pos
        lastEnd = end

        if (nl < 0) break
        pos = nl + 1
        lineIdx++
    }

    val result = ArrayList<Pair<Int, String>>(2)
    if (hit0Line >= 0) {
        result.add((hit0Line + 1) to sliceLine(text, hit0Start, hit0End, maxLineChars))
        if (hit1Line >= 0) {
            result.add((hit1Line + 1) to sliceLine(text, hit1Start, hit1End, maxLineChars))
        }
    } else if (lastLine >= 0) {
        if (prevLine >= 0) {
            result.add((prevLine + 1) to sliceLine(text, prevStart, prevEnd, maxLineChars))
        }
        result.add((lastLine + 1) to sliceLine(text, lastStart, lastEnd, maxLineChars))
    } else {
        result.add(1 to "")
    }
    return result
}

private fun sliceLine(text: String, start: Int, end: Int, maxChars: Int): String {
    val cleanEnd = if (end > start && text[end - 1] == '\r') end - 1 else end
    val lineLen = cleanEnd - start
    if (lineLen <= 0) return ""
    return if (lineLen <= maxChars) {
        text.substring(start, cleanEnd)
    } else {
        text.substring(start, start + maxChars) + "…"
    }
}

class EditorViewModel(
    private val sessionStore: SessionStore,
) : ViewModel() {
    private val _ui = MutableStateFlow(EditorUi())
    val ui: StateFlow<EditorUi> = _ui.asStateFlow()

    private val _resumeSummary = MutableStateFlow<ResumeEditorSummary?>(null)
    val resumeSummary: StateFlow<ResumeEditorSummary?> = _resumeSummary.asStateFlow()

    private val _snack = Channel<EditorSnack>(capacity = Channel.BUFFERED)
    val snack: Flow<EditorSnack> = _snack.receiveAsFlow()

    private val _navigateBackToBrowser = Channel<Unit>(capacity = Channel.BUFFERED)
    val navigateBackToBrowser: Flow<Unit> = _navigateBackToBrowser.receiveAsFlow()

    private val buffers = LinkedHashMap<String, String>(8, 0.75f, true)
    private val lastPersistedDraftText = HashMap<String, String>()
    private val loadJobs = mutableMapOf<String, Job>()
    private var openJob: Job? = null
    private var saveJob: Job? = null
    private var searchJob: Job? = null
    private var persistJob: Job? = null
    private var snippetJob: Job? = null
    private var sessionRestored = false
    private var suppressAutoPersist = false

    init {
        restoreSavedSession()
    }

    fun bufferTextFor(tabId: String): String? = buffers[tabId]
    fun activeArchivePreviewPaths(): Set<String> =
        _ui.value.tabs.filter { it.archiveOrigin != null }.map { it.path }.toSet()

    private fun refreshResumeSummary() {
        snippetJob?.cancel()
        val active = _ui.value.activeTab
        if (active == null) {
            _resumeSummary.value = null
            return
        }
        val tabId = active.id
        val fileName = active.name
        val cursorLine = active.cursorLine
        val isDirty = active.isDirty
        val sourceText = if (active.isPagedMode) {
            active.pagedContent
        } else {
            buffers[tabId]
        }
        val prev = _resumeSummary.value
        _resumeSummary.value = ResumeEditorSummary(
            fileName = fileName,
            cursorLine = cursorLine,
            isDirty = isDirty,
            snippetLines = if (prev?.fileName == fileName && sourceText == null) {
                prev.snippetLines
            } else {
                emptyList()
            },
        )
        if (sourceText == null) return
        snippetJob = viewModelScope.launch {
            val lines = withContext(Dispatchers.Default) {
                buildResumeSnippet(sourceText, cursorLine)
            }
            if (_ui.value.activeTab?.id == tabId) {
                val cur = _resumeSummary.value
                _resumeSummary.value = ResumeEditorSummary(
                    fileName = cur?.fileName ?: fileName,
                    cursorLine = cur?.cursorLine ?: cursorLine,
                    isDirty = cur?.isDirty ?: isDirty,
                    snippetLines = lines,
                )
            }
        }
    }

    private fun restoreSavedSession() {
        viewModelScope.launch {
            _ui.update { it.copy(restoringSession = true) }
            try {
                val session = sessionStore.load()
                if (session.tabs.isEmpty()) {
                    sessionRestored = true
                    _ui.update { it.copy(restoringSession = false) }
                    return@launch
                }
                val restoredEntries = withContext(Dispatchers.IO) {
                    val ctx = currentCoroutineContext()
                    session.tabs.mapNotNull { snap ->
                        ctx.ensureActive()
                        val file = File(snap.path)
                        val probe = try {
                            TextFileRepository.probe(file)
                        } catch (_: IOException) {
                            return@mapNotNull null
                        } catch (_: SecurityException) {
                            return@mapNotNull null
                        }
                        val overHardLimit = probe.sizeBytes > TextFileRepository.HARD_FULL_EDITOR_LIMIT_BYTES
                        val overSoftLimit = probe.sizeBytes > TextFileRepository.FULL_EDITOR_LIMIT_BYTES
                        val paged = overHardLimit ||
                            (probe.isBinary && (snap.isPagedMode || overSoftLimit)) ||
                            (overSoftLimit && (snap.isPagedMode || snap.draftId == null))
                        val loadedDraft = if (!paged && !probe.isBinary && snap.draftId != null) {
                            sessionStore.loadDraft(snap.draftId)
                        } else {
                            null
                        }
                        RestoredTabEntry(
                            snap = snap,
                            file = file,
                            probe = probe,
                            paged = paged,
                            draftText = loadedDraft,
                        )
                    }
                }
                sessionRestored = true
                if (restoredEntries.isEmpty() || _ui.value.tabs.isNotEmpty()) {
                    _ui.update { it.copy(restoringSession = false) }
                    return@launch
                }
                val restoredTabs = restoredEntries.map { entry ->
                    val snap = entry.snap
                    val file = entry.file
                    val name = file.name.ifEmpty { snap.path }
                    val draftText = entry.draftText
                    val hasDraft = draftText != null
                    val readOnly = snap.readOnly || entry.probe.isBinary || entry.paged
                    val tabId = UUID.randomUUID().toString()
                    if (draftText != null) {
                        buffers[tabId] = draftText
                        if (snap.draftId != null) {
                            lastPersistedDraftText[tabId] = draftText
                        }
                    }
                    EditorTab(
                        id = tabId,
                        path = snap.path,
                        name = name,
                        isDirty = hasDraft,
                        isBinary = entry.probe.isBinary,
                        isPagedMode = entry.paged,
                        pagedPageIndex = if (entry.paged) snap.pagedPageIndex.coerceAtLeast(0) else 0,
                        pagedTotalBytes = entry.probe.sizeBytes,
                        canForceFullLoad = entry.paged &&
                            entry.probe.sizeBytes <= TextFileRepository.HARD_FULL_EDITOR_LIMIT_BYTES,
                        wordWrap = snap.wordWrap,
                        readOnly = readOnly,
                        syntaxHighlighting = TextMateSetup.shouldAutoHighlight(
                            name = name,
                            sizeBytes = entry.probe.sizeBytes,
                            isBinary = entry.probe.isBinary,
                            isPagedMode = entry.paged,
                        ),
                        fontSizeSp = snap.fontSizeSp.coerceIn(
                            SessionStore.MIN_FONT_SP,
                            SessionStore.MAX_FONT_SP,
                        ),
                        cursorLine = snap.cursorLine.coerceAtLeast(0),
                        cursorColumn = snap.cursorColumn.coerceAtLeast(0),
                        lineEnding = entry.probe.preferredLineEnding,
                        bufferVersion = if (hasDraft) 1 else 0,
                        draftId = if (hasDraft) snap.draftId else null,
                    )
                }
                val safeIndex = session.activeTabIndex.coerceIn(0, restoredTabs.lastIndex)
                _ui.update { s ->
                    if (s.tabs.isNotEmpty()) {
                        s.copy(restoringSession = false)
                    } else {
                        s.copy(
                            tabs = restoredTabs,
                            activeTabIndex = safeIndex,
                            restoringSession = false,
                        )
                    }
                }
                val activeIds = _ui.value.tabs.map { it.id }.toSet()
                for (tab in restoredTabs) {
                    if (tab.id !in activeIds) {
                        buffers.remove(tab.id)
                        lastPersistedDraftText.remove(tab.id)
                    }
                }
                refreshResumeSummary()
                if (restoredEntries.size != session.tabs.size) {
                    schedulePersistSession(immediate = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                sessionRestored = true
                _ui.update { it.copy(restoringSession = false) }
            }
        }
    }

    fun ensureActiveTabLoaded() {
        val active = _ui.value.activeTab ?: return
        if (active.loading || active.errorRes != null) return
        if (active.isPagedMode) {
            if (!active.pagedLoaded) {
                loadPagedIntoTab(
                    tabId = active.id,
                    file = File(active.path),
                    pageIndex = active.pagedPageIndex,
                    sanitizeBinary = active.isBinary,
                )
            }
        } else if (buffers[active.id] == null) {
            loadFullIntoTab(active.id, File(active.path), isBinary = active.isBinary)
        }
    }

    fun persistSessionImmediately() {
        schedulePersistSession(immediate = true)
    }

    fun openFile(
        file: File,
        archiveOrigin: ArchiveEditOrigin? = null,
        onNavigateToEditor: () -> Unit = {},
    ) {
        val normalizedPath = normalizePath(file)
        val existingIdx = _ui.value.tabs.indexOfFirst { tab ->
            if (archiveOrigin != null && tab.archiveOrigin != null) {
                tab.archiveOrigin.archiveFile.absolutePath == archiveOrigin.archiveFile.absolutePath &&
                    tab.archiveOrigin.normalizedEntryPath == archiveOrigin.normalizedEntryPath
            } else {
                tab.path == normalizedPath
            }
        }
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
                val forceReadOnly = paged || (archiveOrigin != null && !archiveOrigin.canWriteBack)
                addAndLoadTab(
                    file = File(normalizedPath),
                    isBinary = false,
                    readOnly = forceReadOnly,
                    paged = paged,
                    totalBytes = probe.sizeBytes,
                    lineEnding = probe.preferredLineEnding,
                    archiveOrigin = archiveOrigin,
                )
                if (archiveOrigin != null && !archiveOrigin.canWriteBack) {
                    _snack.trySend(EditorSnack(R.string.archive_readonly_edit_notice))
                }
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
                    archiveOrigin = null,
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
        val lockedReadOnly = active.isBinary || (active.archiveOrigin != null && !active.archiveOrigin.canWriteBack)
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map {
                    if (it.id == active.id) {
                        it.copy(
                            isPagedMode = false,
                            pagedContent = "",
                            pagedLoaded = false,
                            canForceFullLoad = false,
                            readOnly = lockedReadOnly,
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
        schedulePersistSession(immediate = false)
    }

    private fun addAndLoadTab(
        file: File,
        isBinary: Boolean,
        readOnly: Boolean,
        paged: Boolean,
        totalBytes: Long,
        lineEnding: LineEnding,
        archiveOrigin: ArchiveEditOrigin?,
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
            archiveOrigin = archiveOrigin,
        )
        _ui.update { s ->
            val updated = s.tabs + tab
            s.copy(
                tabs = updated,
                activeTabIndex = updated.lastIndex,
                canUndo = false,
                canRedo = false,
                search = invalidateSearchResults(s.search),
            )
        }
        refreshResumeSummary()
        schedulePersistSession(immediate = false)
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
                        search = if (s.activeTab?.id == tabId) invalidateSearchResults(s.search) else s.search,
                    )
                }
                if (_ui.value.activeTab?.id == tabId) {
                    refreshResumeSummary()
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
                                    pagedLoaded = true,
                                    canForceFullLoad = res.totalBytes <= TextFileRepository.HARD_FULL_EDITOR_LIMIT_BYTES,
                                )
                            } else {
                                tab
                            }
                        },
                        search = if (s.activeTab?.id == tabId) invalidateSearchResults(s.search) else s.search,
                    )
                }
                if (_ui.value.activeTab?.id == tabId) {
                    refreshResumeSummary()
                }
                schedulePersistSession(immediate = false)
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
        searchJob?.cancel()
        _ui.update {
            it.copy(
                activeTabIndex = index,
                canUndo = false,
                canRedo = false,
                search = invalidateSearchResults(it.search),
            )
        }
        refreshResumeSummary()
        schedulePersistSession(immediate = false)
        if (target.isPagedMode) {
            if (!target.pagedLoaded && !target.loading) {
                loadPagedIntoTab(
                    tabId = target.id,
                    file = File(target.path),
                    pageIndex = target.pagedPageIndex,
                    sanitizeBinary = target.isBinary,
                )
            }
        } else if (buffers[target.id] == null && !target.loading) {
            loadFullIntoTab(target.id, File(target.path), isBinary = target.isBinary)
        }
    }

    fun requestCloseTab(tabId: String, returnToBrowser: Boolean = false) {
        val tab = _ui.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.isDirty) {
            _ui.update {
                it.copy(
                    prompt = EditorPrompt.CloseTabConfirm(
                        tabId = tab.id,
                        fileName = tab.name,
                        returnToBrowser = returnToBrowser,
                    ),
                )
            }
        } else {
            removeTab(tabId, returnToBrowser = returnToBrowser)
        }
    }

    fun confirmCloseTabSave(tabId: String, returnToBrowser: Boolean = false) {
        if (saveJob?.isActive == true) {
            _snack.trySend(EditorSnack(R.string.snack_busy))
            return
        }
        dismissPrompt()
        val tab = _ui.value.tabs.firstOrNull { it.id == tabId } ?: return
        val text = buffers[tab.id] ?: return
        saveJob = viewModelScope.launch {
            _ui.update { it.copy(saving = true) }
            try {
                TextFileRepository.saveText(File(tab.path), text, tab.lineEnding)
                val origin = tab.archiveOrigin
                if (origin != null && origin.canWriteBack) {
                    _ui.update {
                        it.copy(
                            saving = false,
                            prompt = EditorPrompt.UpdateArchiveConfirm(
                                tabId = tab.id,
                                entryName = tab.name,
                                tempFile = File(tab.path),
                                origin = origin,
                                closeAfter = true,
                                returnToBrowser = returnToBrowser,
                            ),
                        )
                    }
                } else {
                    _ui.update { it.copy(saving = false) }
                    removeTab(tabId, returnToBrowser = returnToBrowser)
                    _snack.trySend(EditorSnack(R.string.editor_saved))
                }
            } catch (e: CancellationException) {
                _ui.update { it.copy(saving = false) }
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

    fun confirmCloseTabDiscard(tabId: String, returnToBrowser: Boolean = false) {
        dismissPrompt()
        removeTab(tabId, returnToBrowser = returnToBrowser)
    }

    private fun removeTab(tabId: String, returnToBrowser: Boolean = false) {
        loadJobs.remove(tabId)?.cancel()
        buffers.remove(tabId)
        lastPersistedDraftText.remove(tabId)
        searchJob?.cancel()
        var shouldNavigateBack = returnToBrowser
        _ui.update { s ->
            val removedIdx = s.tabs.indexOfFirst { it.id == tabId }
            if (removedIdx < 0) return@update s
            val remaining = s.tabs.filterNot { it.id == tabId }
            if (remaining.isEmpty()) {
                shouldNavigateBack = true
            }
            val nextIdx = when {
                remaining.isEmpty() -> 0
                s.activeTabIndex > removedIdx -> s.activeTabIndex - 1
                s.activeTabIndex >= remaining.size -> remaining.lastIndex
                else -> s.activeTabIndex
            }
            val resetUi = remaining.isEmpty() || shouldNavigateBack
            s.copy(
                tabs = remaining,
                activeTabIndex = nextIdx,
                immersive = if (resetUi) false else s.immersive,
                canUndo = false,
                canRedo = false,
                search = if (resetUi) {
                    invalidateSearchResults(s.search).copy(open = false)
                } else {
                    invalidateSearchResults(s.search)
                },
            )
        }
        refreshResumeSummary()
        schedulePersistSession(immediate = false)
        if (shouldNavigateBack) {
            _navigateBackToBrowser.trySend(Unit)
            return
        }
        val active = _ui.value.activeTab
        if (active != null && !active.loading) {
            if (active.isPagedMode) {
                if (!active.pagedLoaded) {
                    loadPagedIntoTab(
                        tabId = active.id,
                        file = File(active.path),
                        pageIndex = active.pagedPageIndex,
                        sanitizeBinary = active.isBinary,
                    )
                }
            } else if (buffers[active.id] == null) {
                loadFullIntoTab(active.id, File(active.path), isBinary = active.isBinary)
            }
        }
    }

    /**
     * [text] bernilai null saat teks di Sora Editor tidak berubah sejak flush terakhir,
     * sehingga menghindari penyalinan buffer string besar di main thread.
     */
    fun syncActiveBuffer(
        tabId: String,
        text: String?,
        cursorLine: Int,
        cursorColumn: Int,
        isDirty: Boolean,
        canUndo: Boolean,
        canRedo: Boolean,
    ) {
        val currentTab = _ui.value.tabs.firstOrNull { it.id == tabId } ?: return
        val contentChanged = if (text != null) {
            val prev = buffers[tabId]
            val changed = prev != null && prev != text
            buffers[tabId] = text
            evictCleanInactiveBuffers(keepTabId = tabId)
            changed
        } else {
            false
        }
        val safeLine = cursorLine.coerceAtLeast(0)
        val safeCol = cursorColumn.coerceAtLeast(0)
        val cursorChanged = currentTab.cursorLine != safeLine || currentTab.cursorColumn != safeCol
        val dirtyChanged = !currentTab.isDirty && (isDirty || contentChanged)

        _ui.update { s ->
            val isActive = s.activeTab?.id == tabId
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == tabId) {
                        val nextDirty = tab.isDirty || isDirty || contentChanged
                        val nextDraftId = if (nextDirty && tab.archiveOrigin == null && !tab.isPagedMode) {
                            tab.draftId ?: UUID.randomUUID().toString()
                        } else {
                            tab.draftId
                        }
                        tab.copy(
                            cursorLine = safeLine,
                            cursorColumn = safeCol,
                            isDirty = nextDirty,
                            draftId = nextDraftId,
                        )
                    } else {
                        tab
                    }
                },
                canUndo = if (isActive) canUndo else s.canUndo,
                canRedo = if (isActive) canRedo else s.canRedo,
                search = if (contentChanged && isActive && s.search.open) {
                    invalidateSearchResults(s.search)
                } else {
                    s.search
                },
            )
        }
        if (_ui.value.activeTab?.id == tabId && (contentChanged || cursorChanged || dirtyChanged)) {
            refreshResumeSummary()
        }
        if (text != null || cursorChanged || dirtyChanged) {
            schedulePersistSession(immediate = false)
        }
    }

    fun updateDirtyAndUndoState(
        tabId: String,
        isDirty: Boolean,
        canUndo: Boolean,
        canRedo: Boolean,
    ) {
        var dirtyFlipped = false
        _ui.update { s ->
            val isActive = s.activeTab?.id == tabId
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == tabId && !tab.isDirty && isDirty) {
                        dirtyFlipped = true
                        val nextDraftId = if (tab.archiveOrigin == null && !tab.isPagedMode) {
                            tab.draftId ?: UUID.randomUUID().toString()
                        } else {
                            tab.draftId
                        }
                        tab.copy(isDirty = true, draftId = nextDraftId)
                    } else {
                        tab
                    }
                },
                canUndo = if (isActive) canUndo else s.canUndo,
                canRedo = if (isActive) canRedo else s.canRedo,
                search = if (isActive && s.search.open && isDirty) {
                    invalidateSearchResults(s.search)
                } else {
                    s.search
                },
            )
        }
        if (dirtyFlipped && _ui.value.activeTab?.id == tabId) {
            _resumeSummary.update { it?.copy(isDirty = true) }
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
        schedulePersistSession(immediate = false)
    }

    fun stepFontSizeActiveTab(deltaSp: Float) {
        val active = _ui.value.activeTab ?: return
        updateFontSize(active.id, active.fontSizeSp + deltaSp)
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
        schedulePersistSession(immediate = false)
    }

    fun toggleReadOnlyActiveTab() {
        val active = _ui.value.activeTab ?: return
        if (active.isPagedMode) return
        if (active.archiveOrigin != null && !active.archiveOrigin.canWriteBack) {
            _snack.trySend(EditorSnack(R.string.archive_readonly_edit_notice))
            return
        }
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == active.id) tab.copy(readOnly = !tab.readOnly) else tab
                },
            )
        }
        schedulePersistSession(immediate = false)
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

    fun toggleSearch() {
        if (_ui.value.search.open) {
            closeSearch()
        } else {
            openSearch()
        }
    }

    fun openSearch() {
        _ui.update {
            it.copy(
                immersive = false,
                search = it.search.copy(open = true),
            )
        }
    }

    fun closeSearch() {
        searchJob?.cancel()
        _ui.update {
            it.copy(
                search = invalidateSearchResults(it.search).copy(open = false),
            )
        }
    }

    fun toggleReplaceBar() {
        _ui.update { it.copy(search = it.search.copy(showReplace = !it.search.showReplace)) }
    }

    fun updateSearchQuery(query: String) {
        searchJob?.cancel()
        _ui.update {
            it.copy(
                search = invalidateSearchResults(it.search).copy(query = query),
            )
        }
    }

    fun updateReplacement(replacement: String) {
        _ui.update { it.copy(search = it.search.copy(replacement = replacement)) }
    }

    fun toggleCaseSensitive() {
        searchJob?.cancel()
        _ui.update {
            it.copy(
                search = invalidateSearchResults(it.search).copy(caseSensitive = !it.search.caseSensitive),
            )
        }
    }

    fun toggleRegex() {
        searchJob?.cancel()
        _ui.update {
            it.copy(
                search = invalidateSearchResults(it.search).copy(useRegex = !it.search.useRegex),
            )
        }
    }

    fun findNext() {
        val search = _ui.value.search
        if (search.query.isEmpty()) return
        if (!search.isResultCurrent) {
            runSearchAndJump(startAtLast = false)
            return
        }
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
        if (search.query.isEmpty()) return
        if (!search.isResultCurrent) {
            runSearchAndJump(startAtLast = true)
            return
        }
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
        if (!search.isResultCurrent) {
            runSearchAndJump(startAtLast = false)
            return
        }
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
            runSearchAndJump(startAtLast = false, keepIndex = search.activeMatchIndex)
        }
    }

    fun replaceAllMatches(onApplyFullText: (expectedText: String, newText: String) -> Boolean) {
        val tab = _ui.value.activeTab ?: return
        if (tab.readOnly || tab.isPagedMode) return
        val search = _ui.value.search
        if (search.query.isEmpty()) return
        val text = buffers[tab.id] ?: return
        val tabId = tab.id
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _ui.update { it.copy(search = it.search.copy(searching = true, invalidRegex = false)) }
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
            if (_ui.value.activeTab?.id != tabId || buffers[tabId] !== text) {
                _ui.update { it.copy(search = invalidateSearchResults(it.search)) }
                return@launch
            }
            if (outcome.replacedCount == 0) {
                _ui.update {
                    it.copy(
                        search = invalidateSearchResults(it.search).copy(
                            hasSearched = true,
                            searchedQuery = search.query,
                            searchedCaseSensitive = search.caseSensitive,
                            searchedUseRegex = search.useRegex,
                        ),
                    )
                }
                _snack.trySend(EditorSnack(R.string.editor_nothing_replaced))
                return@launch
            }
            if (onApplyFullText(text, outcome.newText)) {
                _ui.update { it.copy(search = invalidateSearchResults(it.search)) }
                _snack.trySend(
                    EditorSnack(
                        textRes = R.plurals.editor_replaced_count,
                        count = outcome.replacedCount,
                        isPlural = true,
                    ),
                )
            } else {
                _ui.update { it.copy(search = invalidateSearchResults(it.search)) }
            }
        }
    }

    private fun runSearchAndJump(startAtLast: Boolean, keepIndex: Int? = null) {
        searchJob?.cancel()
        val tab = _ui.value.activeTab ?: return
        val search = _ui.value.search
        if (!search.open || search.query.isEmpty()) return
        val targetText = if (tab.isPagedMode) tab.pagedContent else (buffers[tab.id] ?: "")
        val tabId = tab.id
        val query = search.query
        val caseSensitive = search.caseSensitive
        val useRegex = search.useRegex
        searchJob = viewModelScope.launch {
            _ui.update { it.copy(search = it.search.copy(searching = true, invalidRegex = false)) }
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
                val idx = when {
                    outcome.matches.isEmpty() -> 0
                    keepIndex != null -> keepIndex.coerceIn(0, outcome.matches.lastIndex)
                    startAtLast -> outcome.matches.lastIndex
                    else -> 0
                }
                s.copy(
                    search = s.search.copy(
                        searching = false,
                        hasSearched = true,
                        searchedQuery = query,
                        searchedCaseSensitive = caseSensitive,
                        searchedUseRegex = useRegex,
                        invalidRegex = outcome.invalidRegex,
                        capped = outcome.capped,
                        matches = outcome.matches,
                        activeMatchIndex = idx,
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

    private fun invalidateSearchResults(s: SearchUiState): SearchUiState = s.copy(
        searching = false,
        hasSearched = false,
        invalidRegex = false,
        capped = false,
        matches = emptyList(),
        activeMatchIndex = 0,
    )

    fun dismissPrompt() = _ui.update { it.copy(prompt = null) }

    fun saveActiveTab() {
        val active = _ui.value.activeTab ?: return
        if (active.readOnly || active.isPagedMode || !active.isDirty) return
        if (saveJob?.isActive == true) {
            _snack.trySend(EditorSnack(R.string.snack_busy))
            return
        }
        val text = buffers[active.id] ?: return
        saveJob = viewModelScope.launch {
            _ui.update { it.copy(saving = true) }
            try {
                val res = TextFileRepository.saveText(File(active.path), text, active.lineEnding)
                val origin = active.archiveOrigin
                if (origin != null && origin.canWriteBack) {
                    _ui.update { s ->
                        s.copy(
                            saving = false,
                            tabs = s.tabs.map { tab ->
                                if (tab.id == active.id) tab.copy(pagedTotalBytes = res.sizeBytes) else tab
                            },
                            prompt = EditorPrompt.UpdateArchiveConfirm(
                                tabId = active.id,
                                entryName = active.name,
                                tempFile = File(active.path),
                                origin = origin,
                                closeAfter = false,
                            ),
                        )
                    }
                } else {
                    lastPersistedDraftText.remove(active.id)
                    _ui.update { s ->
                        s.copy(
                            saving = false,
                            tabs = s.tabs.map { tab ->
                                if (tab.id == active.id) {
                                    tab.copy(isDirty = false, draftId = null, pagedTotalBytes = res.sizeBytes)
                                } else {
                                    tab
                                }
                            },
                        )
                    }
                    refreshResumeSummary()
                    schedulePersistSession(immediate = false)
                    _snack.trySend(EditorSnack(R.string.editor_saved))
                }
            } catch (e: CancellationException) {
                _ui.update { it.copy(saving = false) }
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

    fun confirmArchiveTempOnly(
        tabId: String,
        closeAfter: Boolean,
        returnToBrowser: Boolean = false,
    ) {
        dismissPrompt()
        lastPersistedDraftText.remove(tabId)
        _ui.update { s ->
            s.copy(
                tabs = s.tabs.map { tab ->
                    if (tab.id == tabId) tab.copy(isDirty = false, draftId = null) else tab
                },
            )
        }
        _snack.trySend(EditorSnack(R.string.archive_temp_only_saved))
        if (closeAfter) {
            removeTab(tabId, returnToBrowser = returnToBrowser)
        } else {
            refreshResumeSummary()
            schedulePersistSession(immediate = false)
        }
    }

    fun markArchiveUpdateStarted() {
        _ui.update {
            it.copy(
                saving = true,
                savingStatusRes = R.string.archive_updating,
                prompt = null,
            )
        }
    }

    fun markArchiveUpdateSuccess(
        tabId: String,
        closeAfter: Boolean,
        returnToBrowser: Boolean = false,
    ) {
        lastPersistedDraftText.remove(tabId)
        _ui.update { s ->
            s.copy(
                saving = false,
                savingStatusRes = null,
                tabs = s.tabs.map { tab ->
                    if (tab.id == tabId) tab.copy(isDirty = false, draftId = null) else tab
                },
            )
        }
        _snack.trySend(EditorSnack(R.string.archive_updated))
        if (closeAfter) {
            removeTab(tabId, returnToBrowser = returnToBrowser)
        } else {
            refreshResumeSummary()
            schedulePersistSession(immediate = false)
        }
    }

    fun markArchiveUpdatePasswordRequired(
        tabId: String,
        entryName: String,
        tempFile: File,
        origin: ArchiveEditOrigin,
        closeAfter: Boolean,
        exitAfter: Boolean,
        wrongPassword: Boolean,
        mayBeCorrupt: Boolean,
        returnToBrowser: Boolean = false,
    ) {
        _ui.update {
            it.copy(
                saving = false,
                savingStatusRes = null,
                prompt = EditorPrompt.ArchiveUpdatePasswordConfirm(
                    tabId = tabId,
                    entryName = entryName,
                    tempFile = tempFile,
                    origin = origin,
                    closeAfter = closeAfter,
                    exitAfter = exitAfter,
                    wrongPassword = wrongPassword,
                    mayBeCorrupt = mayBeCorrupt,
                    returnToBrowser = returnToBrowser,
                ),
            )
        }
    }

    fun markArchiveUpdateBusy() {
        _ui.update { it.copy(saving = false, savingStatusRes = null) }
        _snack.trySend(EditorSnack(R.string.snack_busy))
    }

    fun markArchiveUpdateFailed() {
        _ui.update { it.copy(saving = false, savingStatusRes = null, prompt = null) }
        _snack.trySend(EditorSnack(R.string.archive_update_failed))
    }

    fun requestExitApp(onExitApproved: () -> Unit) {
        val tabs = _ui.value.tabs
        if (tabs.isEmpty()) {
            onExitApproved()
            return
        }
        val dirtyTabs = tabs.filter { it.isDirty }
        val dirtyNames = dirtyTabs.map { it.name }
        val dirtyArchiveNames = dirtyTabs.mapNotNull { it.archiveOrigin?.archiveFile?.name }.distinct()
        val hasDirtyApk = dirtyTabs.any { it.archiveOrigin?.isApk == true }
        _ui.update {
            it.copy(
                prompt = EditorPrompt.ExitAppConfirm(
                    openCount = tabs.size,
                    dirtyNames = dirtyNames,
                    dirtyArchiveNames = dirtyArchiveNames,
                    hasDirtyApk = hasDirtyApk,
                ),
            )
        }
    }

    fun confirmExitSaveAndClose(
        onUpdateArchive: suspend (ArchiveEditOrigin, File) -> ArchiveUpdateResult = { _, _ ->
            ArchiveUpdateResult.Failed
        },
        onExitApproved: () -> Unit,
    ) {
        if (saveJob?.isActive == true) {
            _snack.trySend(EditorSnack(R.string.snack_busy))
            return
        }
        suppressAutoPersist = true
        persistJob?.cancel()
        val snapshotTabs = _ui.value.tabs
        val hasDirty = snapshotTabs.any { it.isDirty && !it.isPagedMode }
        saveJob = viewModelScope.launch {
            _ui.update {
                it.copy(
                    saving = true,
                    savingStatusRes = if (hasDirty) R.string.editor_save else null,
                    prompt = null,
                )
            }
            try {
                for (tab in snapshotTabs) {
                    if (tab.isDirty && !tab.isPagedMode) {
                        val text = buffers[tab.id]
                            ?: throw IOException("Missing buffer for dirty tab: ${tab.name}")
                        val origin = tab.archiveOrigin
                        if (origin != null) {
                            if (!origin.canWriteBack) {
                                suppressAutoPersist = false
                                _ui.update { it.copy(saving = false, savingStatusRes = null) }
                                _snack.trySend(EditorSnack(R.string.archive_readonly_edit_notice))
                                return@launch
                            }
                            val tempFile = File(tab.path)
                            tempFile.parentFile?.let { parent ->
                                if (!parent.isDirectory && !parent.mkdirs()) {
                                    throw IOException("Cannot prepare preview directory: $parent")
                                }
                            }
                            _ui.update { it.copy(savingStatusRes = R.string.editor_save) }
                            TextFileRepository.saveText(tempFile, text, tab.lineEnding)
                            _ui.update { it.copy(savingStatusRes = R.string.archive_updating) }
                            when (val updateRes = onUpdateArchive(origin, tempFile)) {
                                ArchiveUpdateResult.Success -> Unit
                                is ArchiveUpdateResult.PasswordRequired -> {
                                    suppressAutoPersist = false
                                    _ui.update {
                                        it.copy(
                                            saving = false,
                                            savingStatusRes = null,
                                            prompt = EditorPrompt.ArchiveUpdatePasswordConfirm(
                                                tabId = tab.id,
                                                entryName = tab.name,
                                                tempFile = tempFile,
                                                origin = origin,
                                                closeAfter = false,
                                                exitAfter = true,
                                                wrongPassword = updateRes.wrongPassword,
                                                mayBeCorrupt = updateRes.mayBeCorrupt,
                                            ),
                                        )
                                    }
                                    return@launch
                                }
                                ArchiveUpdateResult.Failed -> {
                                    suppressAutoPersist = false
                                    _ui.update { it.copy(saving = false, savingStatusRes = null) }
                                    _snack.trySend(EditorSnack(R.string.archive_update_failed))
                                    return@launch
                                }
                            }
                        } else {
                            _ui.update { it.copy(savingStatusRes = R.string.editor_save) }
                            TextFileRepository.saveText(File(tab.path), text, tab.lineEnding)
                        }
                        lastPersistedDraftText.remove(tab.id)
                        _ui.update { s ->
                            s.copy(
                                tabs = s.tabs.map { cur ->
                                    if (cur.id == tab.id) cur.copy(isDirty = false, draftId = null) else cur
                                },
                            )
                        }
                    }
                }
                val persistableTabs = _ui.value.tabs.filter { it.archiveOrigin == null }
                val snapshots = persistableTabs.map { tab ->
                    EditorTabSnapshot(
                        path = tab.path,
                        cursorLine = tab.cursorLine,
                        cursorColumn = tab.cursorColumn,
                        wordWrap = tab.wordWrap,
                        readOnly = tab.readOnly,
                        fontSizeSp = tab.fontSizeSp,
                        isPagedMode = tab.isPagedMode,
                        pagedPageIndex = tab.pagedPageIndex,
                        isBinary = tab.isBinary,
                        draftId = null,
                    )
                }
                val activePath = _ui.value.activeTab?.path
                val safeActiveIdx = persistableTabs.indexOfFirst { it.path == activePath }.coerceAtLeast(0)
                sessionStore.saveTabs(snapshots, safeActiveIdx)
                _ui.update { it.copy(saving = false, savingStatusRes = null) }
                onExitApproved()
            } catch (e: CancellationException) {
                suppressAutoPersist = false
                _ui.update { it.copy(saving = false, savingStatusRes = null) }
                throw e
            } catch (_: IOException) {
                suppressAutoPersist = false
                _ui.update { it.copy(saving = false, savingStatusRes = null) }
                _snack.trySend(EditorSnack(R.string.editor_save_failed))
            } catch (_: SecurityException) {
                suppressAutoPersist = false
                _ui.update { it.copy(saving = false, savingStatusRes = null) }
                _snack.trySend(EditorSnack(R.string.editor_save_failed))
            }
        }
    }

    fun confirmExitDiscardAndClose(onExitApproved: () -> Unit) {
        if (saveJob?.isActive == true) {
            _snack.trySend(EditorSnack(R.string.snack_busy))
            return
        }
        suppressAutoPersist = true
        persistJob?.cancel()
        saveJob = viewModelScope.launch {
            _ui.update { it.copy(saving = true, prompt = null) }
            try {
                lastPersistedDraftText.clear()
                sessionStore.clearTabs()
            } catch (e: CancellationException) {
                suppressAutoPersist = false
                _ui.update { it.copy(saving = false) }
                throw e
            } catch (_: IOException) {
            } finally {
                _ui.update { it.copy(saving = false) }
            }
            onExitApproved()
        }
    }

    private fun schedulePersistSession(immediate: Boolean) {
        if (!sessionRestored || suppressAutoPersist) return
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            if (!immediate) {
                delay(PERSIST_DEBOUNCE_MS)
            }
            persistCurrentStateToStore()
        }
    }

    private suspend fun persistCurrentStateToStore() {
        val state = _ui.value
        val persistableTabs = state.tabs.filter { it.archiveOrigin == null }
        val draftsToWrite = ArrayList<Pair<String, String>>()
        val snapshots = ArrayList<EditorTabSnapshot>(persistableTabs.size)
        for (tab in persistableTabs) {
            currentCoroutineContext().ensureActive()
            var snapDraftId: String? = null
            if (tab.isDirty && !tab.isPagedMode) {
                val text = buffers[tab.id]
                val did = tab.draftId
                if (text != null && did != null) {
                    snapDraftId = did
                    if (lastPersistedDraftText[tab.id] !== text) {
                        draftsToWrite.add(did to text)
                    }
                }
            }
            snapshots.add(
                EditorTabSnapshot(
                    path = tab.path,
                    cursorLine = tab.cursorLine,
                    cursorColumn = tab.cursorColumn,
                    wordWrap = tab.wordWrap,
                    readOnly = tab.readOnly,
                    fontSizeSp = tab.fontSizeSp,
                    isPagedMode = tab.isPagedMode,
                    pagedPageIndex = tab.pagedPageIndex,
                    isBinary = tab.isBinary,
                    draftId = snapDraftId,
                ),
            )
        }
        val activePath = state.activeTab?.path
        val safeActiveIdx = persistableTabs.indexOfFirst { it.path == activePath }.coerceAtLeast(0)
        try {
            for ((draftId, text) in draftsToWrite) {
                currentCoroutineContext().ensureActive()
                if (sessionStore.saveDraft(draftId, text)) {
                    val tabWithDraft = _ui.value.tabs.firstOrNull { it.draftId == draftId }
                    if (tabWithDraft != null && buffers[tabWithDraft.id] === text) {
                        lastPersistedDraftText[tabWithDraft.id] = text
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            sessionStore.saveTabs(snapshots, safeActiveIdx)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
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
        persistJob?.cancel()
        searchJob?.cancel()
        snippetJob?.cancel()
        buffers.clear()
        lastPersistedDraftText.clear()
        loadJobs.values.forEach { it.cancel() }
        loadJobs.clear()
    }

    private companion object {
        const val MAX_CACHE_CHARS = 12_000_000L
        const val PERSIST_DEBOUNCE_MS = 400L
    }
}
package com.fmanager.org.ui.hex
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fmanager.org.R
import com.fmanager.org.data.ByteInspection
import com.fmanager.org.data.ByteInspector
import com.fmanager.org.data.CachedByteSource
import com.fmanager.org.data.FileChannelByteSource
import com.fmanager.org.data.HexBytesMode
import com.fmanager.org.data.HexFormatter
import com.fmanager.org.data.HexRow
import com.fmanager.org.data.HexSearch
import com.fmanager.org.data.OffsetParseResult
import com.fmanager.org.data.OffsetParser
import com.fmanager.org.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.Channel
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
data class HexSnack(
    @param:StringRes val textRes: Int,
    val arg: String? = null,
)
data class HexScrollRequest(
    val token: Int,
    val localRow: Int,
)
data class HexUi(
    val file: File? = null,
    val fileSize: Long = 0L,
    val loading: Boolean = false,
    val readError: Boolean = false,
    val offsetDigits: Int = 8,
    val windowStartRow: Long = 0L,
    val windowRowCount: Int = 0,
    val totalRows: Long = 0L,
    val bytesPerRow: Int = 8,
    val blockEpoch: Int = 0,
    val pendingScrollRequest: HexScrollRequest? = null,
    val selectedOffset: Long? = null,
    val littleEndian: Boolean = true,
    val inspection: ByteInspection? = null,
    val searchOpen: Boolean = false,
    val searchHexMode: Boolean = true,
    val searchQuery: String = "",
    val searching: Boolean = false,
    val searchInvalidInput: Boolean = false,
    val lastFoundOffset: Long? = null,
)
class HexViewModel(
    private val prefs: Prefs,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    val hexFontSp: StateFlow<Float> = prefs.hexFontSp
    val bytesMode: StateFlow<HexBytesMode> = prefs.hexBytesMode
    private val _ui = MutableStateFlow(
        HexUi(
            littleEndian = savedStateHandle.get<Boolean>(KEY_LITTLE_ENDIAN) ?: true,
        ),
    )
    val ui: StateFlow<HexUi> = _ui.asStateFlow()
    private val _searchProgressPct = MutableStateFlow(0)
    val searchProgressPct: StateFlow<Int> = _searchProgressPct.asStateFlow()
    private val _snack = Channel<HexSnack>(capacity = Channel.BUFFERED)
    val snack: Flow<HexSnack> = _snack.receiveAsFlow()
    private var rawSource: FileChannelByteSource? = null
    private var cachedSource: CachedByteSource? = null
    private var openJob: Job? = null
    private var prefetchJob: Job? = null
    private var inspectJob: Job? = null
    private var searchJob: Job? = null
    private var nextScrollToken: Int = 0
    private var anchorOffset: Long = savedStateHandle.get<Long>(KEY_ANCHOR_OFFSET)?.coerceAtLeast(0L) ?: 0L
    private val rowCacheLock = Any()
    private var rowCacheFormatSignature: Long = -1L
    private val rowCache = object : LinkedHashMap<Long, HexRow>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, HexRow>?): Boolean =
            size > MAX_CACHED_ROWS
    }
    init {
        val savedPath = savedStateHandle.get<String>(KEY_FILE_PATH)
        if (!savedPath.isNullOrEmpty()) {
            val savedSel = savedStateHandle.get<Long>(KEY_SELECTED_OFFSET)?.takeIf { it >= 0L }
            openInternal(
                file = File(savedPath),
                initialAnchor = anchorOffset,
                initialSelection = savedSel,
            )
        }
    }
    fun openFile(file: File) {
        savedStateHandle[KEY_FILE_PATH] = file.absolutePath
        savedStateHandle[KEY_ANCHOR_OFFSET] = 0L
        savedStateHandle[KEY_SELECTED_OFFSET] = -1L
        anchorOffset = 0L
        openInternal(file = file, initialAnchor = 0L, initialSelection = null)
    }
    fun retry() {
        val file = _ui.value.file ?: return
        val curAnchor = anchorOffset
        val curSel = _ui.value.selectedOffset
        openInternal(file = file, initialAnchor = curAnchor, initialSelection = curSel)
    }
    private fun openInternal(
        file: File,
        initialAnchor: Long,
        initialSelection: Long?,
    ) {
        openJob?.cancel()
        prefetchJob?.cancel()
        inspectJob?.cancel()
        searchJob?.cancel()
        val oldSource = cachedSource
        cachedSource = null
        rawSource = null
        clearRowCache()
        _searchProgressPct.value = 0
        _ui.update { s ->
            s.copy(
                file = file,
                fileSize = 0L,
                loading = true,
                readError = false,
                windowStartRow = 0L,
                windowRowCount = 0,
                totalRows = 0L,
                pendingScrollRequest = null,
                selectedOffset = initialSelection,
                inspection = null,
                searching = false,
                lastFoundOffset = null,
            )
        }
        openJob = viewModelScope.launch {
            try {
                if (oldSource != null) {
                    withContext(Dispatchers.IO) {
                        try {
                            oldSource.close()
                        } catch (_: IOException) {
                        }
                    }
                }
                val raw = FileChannelByteSource.open(file)
                val cached = CachedByteSource(raw)
                rawSource = raw
                cachedSource = cached
                val fileSize = raw.size
                val bpr = _ui.value.bytesPerRow.coerceAtLeast(1)
                val clampedAnchor = if (fileSize <= 0L) 0L else initialAnchor.coerceIn(0L, fileSize - 1L)
                anchorOffset = clampedAnchor
                savedStateHandle[KEY_ANCHOR_OFFSET] = clampedAnchor
                val clampedSel = if (fileSize <= 0L) {
                    null
                } else {
                    initialSelection?.coerceIn(0L, fileSize - 1L)
                }
                savedStateHandle[KEY_SELECTED_OFFSET] = clampedSel ?: -1L
                val totalRows = computeTotalRows(fileSize, bpr)
                val targetGlobalRow = if (fileSize <= 0L) 0L else clampedAnchor / bpr
                val (winStart, winCount, localRow) = computeWindow(totalRows, targetGlobalRow)
                if (fileSize > 0L) {
                    cached.read(clampedAnchor, CachedByteSource.DEFAULT_BLOCK_SIZE)
                }
                _ui.update { s ->
                    s.copy(
                        loading = false,
                        readError = false,
                        fileSize = fileSize,
                        offsetDigits = HexFormatter.offsetHexDigits(fileSize),
                        totalRows = totalRows,
                        windowStartRow = winStart,
                        windowRowCount = winCount,
                        pendingScrollRequest = if (winCount > 0) newScrollRequest(localRow) else null,
                        blockEpoch = s.blockEpoch + 1,
                        selectedOffset = clampedSel,
                    )
                }
                if (clampedSel != null) {
                    loadInspection(clampedSel)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _ui.update { it.copy(loading = false, readError = true) }
            } catch (_: SecurityException) {
                _ui.update { it.copy(loading = false, readError = true) }
            }
        }
    }
    fun peekRow(globalRow: Long, bytesPerRow: Int, offsetDigits: Int, @Suppress("UNUSED_PARAMETER") blockEpoch: Int): HexRow? {
        val cached = cachedSource ?: return null
        val fileSize = _ui.value.fileSize
        val offset = globalRow * bytesPerRow
        if (offset < 0L || offset >= fileSize) return null
        val sig = (bytesPerRow.toLong() shl 16) or offsetDigits.toLong()
        synchronized(rowCacheLock) {
            if (rowCacheFormatSignature != sig) {
                rowCache.clear()
                rowCacheFormatSignature = sig
            } else {
                rowCache[globalRow]?.let { return it }
            }
        }
        val len = minOf(bytesPerRow.toLong(), fileSize - offset).toInt()
        val bytes = cached.peekCached(offset, len) ?: return null
        val formatted = HexFormatter.formatRow(offset, bytes, offsetDigits)
        synchronized(rowCacheLock) {
            if (rowCacheFormatSignature == sig) {
                rowCache[globalRow] = formatted
            }
        }
        return formatted
    }
    fun onBytesPerRowChanged(newBytesPerRow: Int) {
        if (newBytesPerRow <= 0 || _ui.value.bytesPerRow == newBytesPerRow) return
        val fileSize = _ui.value.fileSize
        val totalRows = computeTotalRows(fileSize, newBytesPerRow)
        val clampedAnchor = if (fileSize <= 0L) 0L else anchorOffset.coerceIn(0L, fileSize - 1L)
        val targetRow = if (fileSize <= 0L) 0L else clampedAnchor / newBytesPerRow
        val (winStart, winCount, localRow) = computeWindow(totalRows, targetRow)
        clearRowCache()
        _ui.update { s ->
            s.copy(
                bytesPerRow = newBytesPerRow,
                totalRows = totalRows,
                windowStartRow = winStart,
                windowRowCount = winCount,
                pendingScrollRequest = if (winCount > 0) newScrollRequest(localRow) else null,
            )
        }
    }
    fun restoreScrollToAnchorIfReset(firstVisibleItemIndex: Int, bytesPerRow: Int) {
        val state = _ui.value
        if (firstVisibleItemIndex != 0 || state.pendingScrollRequest != null || state.fileSize <= 0L) return
        val bpr = bytesPerRow.coerceAtLeast(1)
        if (anchorOffset < bpr.toLong()) return
        val clampedAnchor = anchorOffset.coerceIn(0L, state.fileSize - 1L)
        val targetRow = clampedAnchor / bpr
        val (winStart, winCount, localRow) = computeWindow(state.totalRows, targetRow)
        _ui.update { s ->
            s.copy(
                windowStartRow = winStart,
                windowRowCount = winCount,
                pendingScrollRequest = if (winCount > 0) newScrollRequest(localRow) else null,
            )
        }
    }
    fun consumeScrollRequest(
        token: Int,
        firstLocalRow: Int,
        lastLocalRow: Int,
        bytesPerRow: Int,
    ) {
        if (_ui.value.pendingScrollRequest?.token != token) return
        _ui.update { s ->
            if (s.pendingScrollRequest?.token == token) {
                s.copy(pendingScrollRequest = null)
            } else {
                s
            }
        }
        prefetchViewport(firstLocalRow, lastLocalRow, bytesPerRow)
    }
    fun onViewportChanged(firstLocalRow: Int, lastLocalRow: Int, bytesPerRow: Int) {
        val state = _ui.value
        if (state.pendingScrollRequest != null) return
        val fileSize = state.fileSize
        if (fileSize <= 0L || state.windowRowCount <= 0) return
        val firstGlobal = (state.windowStartRow + firstLocalRow).coerceAtLeast(0L)
        val newAnchor = (firstGlobal * bytesPerRow).coerceIn(0L, fileSize - 1L)
        anchorOffset = newAnchor
        savedStateHandle[KEY_ANCHOR_OFFSET] = newAnchor
        prefetchViewport(firstLocalRow, lastLocalRow, bytesPerRow)
    }
    private fun prefetchViewport(firstLocalRow: Int, lastLocalRow: Int, bytesPerRow: Int) {
        val state = _ui.value
        val fileSize = state.fileSize
        if (fileSize <= 0L || state.windowRowCount <= 0) return
        val cached = cachedSource ?: return
        val firstGlobal = (state.windowStartRow + firstLocalRow).coerceAtLeast(0L)
        val lastGlobal = (state.windowStartRow + lastLocalRow).coerceAtLeast(firstGlobal)
        val blockSize = CachedByteSource.DEFAULT_BLOCK_SIZE.toLong()
        val reqStart = ((firstGlobal * bytesPerRow) - blockSize).coerceAtLeast(0L)
        val reqEnd = minOf(((lastGlobal + 1L) * bytesPerRow) + blockSize, fileSize)
        val reqLen = (reqEnd - reqStart).coerceAtMost(MAX_PREFETCH_BYTES).toInt()
        if (reqLen <= 0 || cached.hasBlocksFor(reqStart, reqLen)) return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            try {
                val prevSize = _ui.value.fileSize
                cached.read(reqStart, reqLen)
                val actualSize = rawSource?.refreshSize() ?: cached.size
                if (actualSize != prevSize) {
                    handleFileSizeChanged(actualSize)
                } else {
                    clearRowCache()
                    _ui.update { it.copy(blockEpoch = it.blockEpoch + 1) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _ui.update { it.copy(readError = true) }
            } catch (_: SecurityException) {
                _ui.update { it.copy(readError = true) }
            }
        }
    }
    fun jumpToOffset(offset: Long, selectByte: Boolean = false) {
        val state = _ui.value
        if (state.fileSize <= 0L) return
        val safeOffset = offset.coerceIn(0L, state.fileSize - 1L)
        val bpr = state.bytesPerRow.coerceAtLeast(1)
        val targetGlobalRow = safeOffset / bpr
        val (winStart, winCount, localRow) = computeWindow(state.totalRows, targetGlobalRow)
        anchorOffset = safeOffset
        savedStateHandle[KEY_ANCHOR_OFFSET] = safeOffset
        _ui.update { s ->
            s.copy(
                windowStartRow = winStart,
                windowRowCount = winCount,
                pendingScrollRequest = if (winCount > 0) newScrollRequest(localRow) else null,
                selectedOffset = if (selectByte) safeOffset else s.selectedOffset,
            )
        }
        if (selectByte) {
            savedStateHandle[KEY_SELECTED_OFFSET] = safeOffset
            loadInspection(safeOffset)
        }
    }
    fun jumpToFraction(fraction: Double) {
        val state = _ui.value
        if (state.totalRows <= 0L || state.fileSize <= 0L) return
        val clampedFrac = fraction.coerceIn(0.0, 1.0)
        val targetGlobalRow = ((state.totalRows - 1L).toDouble() * clampedFrac).toLong()
            .coerceIn(0L, state.totalRows - 1L)
        val targetOffset = (targetGlobalRow * state.bytesPerRow).coerceIn(0L, state.fileSize - 1L)
        jumpToOffset(targetOffset, selectByte = false)
    }
    fun parseAndJumpOffset(input: String, defaultHex: Boolean): OffsetParseResult {
        val fileSize = _ui.value.fileSize
        val result = OffsetParser.parse(input, defaultHex = defaultHex, fileSize = fileSize)
        if (result is OffsetParseResult.Valid) {
            jumpToOffset(result.offset, selectByte = true)
        }
        return result
    }
    fun selectByte(offset: Long) {
        val fileSize = _ui.value.fileSize
        if (fileSize <= 0L || offset !in 0L until fileSize) return
        savedStateHandle[KEY_SELECTED_OFFSET] = offset
        _ui.update { it.copy(selectedOffset = offset) }
        loadInspection(offset)
    }
    fun stepSelectedByte(delta: Long) {
        val state = _ui.value
        val cur = state.selectedOffset ?: return
        if (state.fileSize <= 0L) return
        val next = (cur + delta).coerceIn(0L, state.fileSize - 1L)
        if (next == cur) return
        savedStateHandle[KEY_SELECTED_OFFSET] = next
        val bpr = state.bytesPerRow.coerceAtLeast(1)
        val targetRow = next / bpr
        val needScroll = targetRow < state.windowStartRow ||
            targetRow >= state.windowStartRow + state.windowRowCount
        if (needScroll) {
            jumpToOffset(next, selectByte = true)
        } else {
            _ui.update { it.copy(selectedOffset = next) }
            loadInspection(next)
        }
    }
    fun clearSelection() {
        inspectJob?.cancel()
        savedStateHandle[KEY_SELECTED_OFFSET] = -1L
        _ui.update { it.copy(selectedOffset = null, inspection = null) }
    }
    fun toggleEndian() {
        val next = !_ui.value.littleEndian
        savedStateHandle[KEY_LITTLE_ENDIAN] = next
        _ui.update { it.copy(littleEndian = next) }
        _ui.value.selectedOffset?.let { loadInspection(it) }
    }
    fun setHexFontSp(sp: Float) = prefs.setHexFontSp(sp)
    fun setBytesMode(mode: HexBytesMode) = prefs.setHexBytesMode(mode)
    fun toggleSearch() {
        val willOpen = !_ui.value.searchOpen
        if (!willOpen) {
            closeSearch()
        } else {
            _ui.update { it.copy(searchOpen = true, searchInvalidInput = false) }
        }
    }
    fun closeSearch() {
        searchJob?.cancel()
        _searchProgressPct.value = 0
        _ui.update {
            it.copy(
                searchOpen = false,
                searching = false,
                searchInvalidInput = false,
            )
        }
    }
    fun setSearchMode(hexMode: Boolean) {
        _ui.update {
            it.copy(
                searchHexMode = hexMode,
                searchInvalidInput = false,
                lastFoundOffset = null,
            )
        }
    }
    fun updateSearchQuery(query: String) {
        _ui.update {
            it.copy(
                searchQuery = query,
                searchInvalidInput = false,
                lastFoundOffset = null,
            )
        }
    }
    fun find(next: Boolean) {
        val state = _ui.value
        if (state.fileSize <= 0L) return
        val cached = cachedSource ?: return
        val pattern = if (state.searchHexMode) {
            HexSearch.parseHexPattern(state.searchQuery)
        } else {
            HexSearch.parseTextPattern(state.searchQuery)
        }
        if (pattern == null) {
            _ui.update { it.copy(searchInvalidInput = true) }
            return
        }
        val startOffset = when {
            next && state.lastFoundOffset != null -> state.lastFoundOffset + 1L
            next && state.selectedOffset != null -> state.selectedOffset + 1L
            else -> 0L
        }
        if (startOffset >= state.fileSize) {
            _ui.update { it.copy(lastFoundOffset = null) }
            _snack.trySend(HexSnack(R.string.hex_search_not_found))
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _searchProgressPct.value = 0
            _ui.update {
                it.copy(
                    searching = true,
                    searchInvalidInput = false,
                )
            }
            try {
                val found = HexSearch.findNext(
                    source = cached,
                    pattern = pattern,
                    startOffset = startOffset,
                    onProgress = { pct ->
                        _searchProgressPct.value = pct
                    },
                )
                val actualSize = rawSource?.refreshSize() ?: cached.size
                if (actualSize != _ui.value.fileSize) {
                    handleFileSizeChanged(actualSize)
                }
                _searchProgressPct.value = if (found != null) 100 else 0
                _ui.update {
                    it.copy(
                        searching = false,
                        lastFoundOffset = found,
                    )
                }
                if (found != null) {
                    jumpToOffset(found, selectByte = true)
                    val hexStr = HexFormatter.formatOffset(found, _ui.value.offsetDigits)
                    _snack.trySend(HexSnack(R.string.hex_search_found_at, hexStr))
                } else {
                    _snack.trySend(HexSnack(R.string.hex_search_not_found))
                }
            } catch (e: CancellationException) {
                _searchProgressPct.value = 0
                _ui.update { it.copy(searching = false) }
                throw e
            } catch (_: IOException) {
                _searchProgressPct.value = 0
                _ui.update { it.copy(searching = false, readError = true) }
            } catch (_: SecurityException) {
                _searchProgressPct.value = 0
                _ui.update { it.copy(searching = false, readError = true) }
            }
        }
    }
    fun cancelSearch() {
        searchJob?.cancel()
        _searchProgressPct.value = 0
        _ui.update { it.copy(searching = false) }
    }
    private fun loadInspection(offset: Long) {
        val cached = cachedSource ?: return
        inspectJob?.cancel()
        inspectJob = viewModelScope.launch {
            try {
                val prevSize = _ui.value.fileSize
                val bytes = cached.read(offset, 8)
                val actualSize = rawSource?.refreshSize() ?: cached.size
                if (actualSize != prevSize) {
                    handleFileSizeChanged(actualSize)
                    return@launch
                }
                val le = _ui.value.littleEndian
                val res = ByteInspector.inspect(offset, bytes, littleEndian = le)
                _ui.update { s ->
                    if (s.selectedOffset == offset) s.copy(inspection = res) else s
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                _ui.update { it.copy(readError = true) }
            } catch (_: SecurityException) {
                _ui.update { it.copy(readError = true) }
            }
        }
    }
    private fun handleFileSizeChanged(newSize: Long) {
        cachedSource?.invalidate()
        clearRowCache()
        val state = _ui.value
        val bpr = state.bytesPerRow.coerceAtLeast(1)
        val totalRows = computeTotalRows(newSize, bpr)
        val newAnchor = if (newSize <= 0L) 0L else anchorOffset.coerceIn(0L, newSize - 1L)
        anchorOffset = newAnchor
        savedStateHandle[KEY_ANCHOR_OFFSET] = newAnchor
        val newSel = if (newSize <= 0L) null else state.selectedOffset?.coerceIn(0L, newSize - 1L)
        savedStateHandle[KEY_SELECTED_OFFSET] = newSel ?: -1L
        val targetRow = if (newSize <= 0L) 0L else newAnchor / bpr
        val (winStart, winCount, localRow) = computeWindow(totalRows, targetRow)
        _ui.update { s ->
            s.copy(
                fileSize = newSize,
                offsetDigits = HexFormatter.offsetHexDigits(newSize),
                totalRows = totalRows,
                windowStartRow = winStart,
                windowRowCount = winCount,
                pendingScrollRequest = if (winCount > 0) newScrollRequest(localRow) else null,
                blockEpoch = s.blockEpoch + 1,
                selectedOffset = newSel,
                inspection = if (newSel == null) null else s.inspection,
            )
        }
        _snack.trySend(HexSnack(R.string.hex_file_changed))
        if (newSel != null) {
            loadInspection(newSel)
        }
    }
    private fun newScrollRequest(localRow: Int): HexScrollRequest {
        nextScrollToken++
        return HexScrollRequest(token = nextScrollToken, localRow = localRow)
    }
    private fun clearRowCache() {
        synchronized(rowCacheLock) {
            rowCache.clear()
        }
    }
    private fun computeTotalRows(fileSize: Long, bytesPerRow: Int): Long {
        if (fileSize <= 0L || bytesPerRow <= 0) return 0L
        return (fileSize + bytesPerRow - 1L) / bytesPerRow
    }
    private fun computeWindow(totalRows: Long, targetGlobalRow: Long): Triple<Long, Int, Int> {
        if (totalRows <= 0L) return Triple(0L, 0, 0)
        if (totalRows <= MAX_WINDOW_ROWS) {
            return Triple(0L, totalRows.toInt(), targetGlobalRow.coerceIn(0L, totalRows - 1L).toInt())
        }
        val maxStart = totalRows - MAX_WINDOW_ROWS
        val winStart = (targetGlobalRow - MAX_WINDOW_ROWS / 2L).coerceIn(0L, maxStart)
        val localRow = (targetGlobalRow - winStart).coerceIn(0L, MAX_WINDOW_ROWS - 1L).toInt()
        return Triple(winStart, MAX_WINDOW_ROWS.toInt(), localRow)
    }
    override fun onCleared() {
        openJob?.cancel()
        prefetchJob?.cancel()
        inspectJob?.cancel()
        searchJob?.cancel()
        clearRowCache()
        val toClose = cachedSource
        cachedSource = null
        rawSource = null
        if (toClose != null) {
            Dispatchers.IO.asExecutor().execute {
                try {
                    toClose.close()
                } catch (_: IOException) {
                }
            }
        }
    }
    private companion object {
        const val KEY_FILE_PATH = "hex_file_path"
        const val KEY_ANCHOR_OFFSET = "hex_anchor_offset"
        const val KEY_SELECTED_OFFSET = "hex_selected_offset"
        const val KEY_LITTLE_ENDIAN = "hex_little_endian"
        const val MAX_CACHED_ROWS = 512
        const val MAX_WINDOW_ROWS = 1_000_000_000L
        const val MAX_PREFETCH_BYTES = 512L * 1024L
    }
}
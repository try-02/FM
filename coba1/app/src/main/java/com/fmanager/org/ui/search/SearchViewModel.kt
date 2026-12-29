package com.fmanager.org.ui.search

import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fmanager.org.data.FileRepository
import com.fmanager.org.data.FileSearchRepository
import com.fmanager.org.data.NameMatchMode
import com.fmanager.org.data.Prefs
import com.fmanager.org.data.SearchEvent
import com.fmanager.org.data.SearchQuery
import com.fmanager.org.data.SearchResultItem
import com.fmanager.org.data.SearchTypeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

data class SearchProgressUi(
    val scannedCount: Int = 0,
    val currentDirLabel: String = "",
)

data class SearchUi(
    val scopeDir: File = FileRepository.storageRoot,
    val useInternalRoot: Boolean = false,
    val nameQuery: String = "",
    val contentQuery: String = "",
    val nameMode: NameMatchMode = NameMatchMode.CONTAINS,
    val caseSensitive: Boolean = false,
    val typeFilter: SearchTypeFilter = SearchTypeFilter.ALL,
    val includeHidden: Boolean = false,
    val minSizeKbInput: String = "",
    val maxSizeKbInput: String = "",
    val filtersExpanded: Boolean = false,
    val searching: Boolean = false,
    val hasSearched: Boolean = false,
    val invalidRegex: Boolean = false,
    val invalidSize: Boolean = false,
    val resultCount: Int = 0,
    val capped: Boolean = false,
) {
    val activeRoot: File
        get() = if (useInternalRoot) FileRepository.storageRoot else scopeDir

    val hasActiveExtraFilters: Boolean
        get() = contentQuery.isNotEmpty() ||
            nameMode != NameMatchMode.CONTAINS ||
            caseSensitive ||
            typeFilter != SearchTypeFilter.ALL ||
            minSizeKbInput.isNotBlank() ||
            maxSizeKbInput.isNotBlank()
}

class SearchViewModel(
    private val prefs: Prefs,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val _ui = MutableStateFlow(restoreInitialState())
    val ui: StateFlow<SearchUi> = _ui.asStateFlow()

    private val _progress = MutableStateFlow(SearchProgressUi())
    val progress: StateFlow<SearchProgressUi> = _progress.asStateFlow()

    private val _results = MutableStateFlow<List<SearchResultItem>>(emptyList())
    val results: StateFlow<List<SearchResultItem>> = _results.asStateFlow()

    private val accumulatedResults = ArrayList<SearchResultItem>(256)
    private var lastResultsEmitMs: Long = 0L
    private var searchJob: Job? = null

    private fun restoreInitialState(): SearchUi {
        val scopePath = savedStateHandle.get<String>(KEY_SCOPE_PATH)?.takeIf { it.isNotEmpty() }
        val scopeDir = if (scopePath != null) File(scopePath) else FileRepository.storageRoot
        val mode = savedStateHandle.get<String>(KEY_NAME_MODE)?.let { raw ->
            try {
                NameMatchMode.valueOf(raw)
            } catch (_: IllegalArgumentException) {
                NameMatchMode.CONTAINS
            }
        } ?: NameMatchMode.CONTAINS
        val type = savedStateHandle.get<String>(KEY_TYPE_FILTER)?.let { raw ->
            try {
                SearchTypeFilter.valueOf(raw)
            } catch (_: IllegalArgumentException) {
                SearchTypeFilter.ALL
            }
        } ?: SearchTypeFilter.ALL
        return SearchUi(
            scopeDir = scopeDir,
            useInternalRoot = savedStateHandle.get<Boolean>(KEY_USE_INTERNAL) ?: false,
            nameQuery = savedStateHandle.get<String>(KEY_NAME_QUERY) ?: "",
            contentQuery = savedStateHandle.get<String>(KEY_CONTENT_QUERY) ?: "",
            nameMode = mode,
            caseSensitive = savedStateHandle.get<Boolean>(KEY_CASE_SENSITIVE) ?: false,
            typeFilter = type,
            includeHidden = savedStateHandle.get<Boolean>(KEY_INCLUDE_HIDDEN) ?: prefs.showHidden.value,
            minSizeKbInput = savedStateHandle.get<String>(KEY_MIN_SIZE_KB) ?: "",
            maxSizeKbInput = savedStateHandle.get<String>(KEY_MAX_SIZE_KB) ?: "",
            filtersExpanded = savedStateHandle.get<Boolean>(KEY_FILTERS_EXPANDED) ?: false,
        )
    }

    fun prepareForFolder(folder: File) {
        stopSearch()
        accumulatedResults.clear()
        _results.value = emptyList()
        _progress.value = SearchProgressUi()
        val atRoot = folder.absolutePath == FileRepository.storageRoot.absolutePath
        val showHidden = prefs.showHidden.value
        savedStateHandle[KEY_SCOPE_PATH] = folder.absolutePath
        savedStateHandle[KEY_USE_INTERNAL] = atRoot
        savedStateHandle[KEY_INCLUDE_HIDDEN] = showHidden
        _ui.update {
            it.copy(
                scopeDir = folder,
                useInternalRoot = atRoot,
                includeHidden = showHidden,
                hasSearched = false,
                invalidRegex = false,
                invalidSize = false,
                resultCount = 0,
                capped = false,
            )
        }
    }

    fun updateNameQuery(q: String) {
        savedStateHandle[KEY_NAME_QUERY] = q
        _ui.update { it.copy(nameQuery = q, invalidRegex = false) }
    }

    fun updateContentQuery(q: String) {
        savedStateHandle[KEY_CONTENT_QUERY] = q
        _ui.update { it.copy(contentQuery = q) }
    }

    fun setUseInternalRoot(internalRoot: Boolean) {
        savedStateHandle[KEY_USE_INTERNAL] = internalRoot
        _ui.update { it.copy(useInternalRoot = internalRoot) }
    }

    fun setNameMode(mode: NameMatchMode) {
        savedStateHandle[KEY_NAME_MODE] = mode.name
        _ui.update { it.copy(nameMode = mode, invalidRegex = false) }
    }

    fun toggleCaseSensitive() {
        val next = !_ui.value.caseSensitive
        savedStateHandle[KEY_CASE_SENSITIVE] = next
        _ui.update { it.copy(caseSensitive = next) }
    }

    fun setTypeFilter(type: SearchTypeFilter) {
        savedStateHandle[KEY_TYPE_FILTER] = type.name
        _ui.update { it.copy(typeFilter = type) }
    }

    fun toggleIncludeHidden() {
        val next = !_ui.value.includeHidden
        savedStateHandle[KEY_INCLUDE_HIDDEN] = next
        _ui.update { it.copy(includeHidden = next) }
    }

    fun updateMinSizeKb(input: String) {
        savedStateHandle[KEY_MIN_SIZE_KB] = input
        _ui.update { it.copy(minSizeKbInput = input, invalidSize = false) }
    }

    fun updateMaxSizeKb(input: String) {
        savedStateHandle[KEY_MAX_SIZE_KB] = input
        _ui.update { it.copy(maxSizeKbInput = input, invalidSize = false) }
    }

    fun toggleFiltersExpanded() {
        val next = !_ui.value.filtersExpanded
        savedStateHandle[KEY_FILTERS_EXPANDED] = next
        _ui.update { it.copy(filtersExpanded = next) }
    }

    fun clearFilters() {
        val showHidden = prefs.showHidden.value
        savedStateHandle[KEY_CONTENT_QUERY] = ""
        savedStateHandle[KEY_NAME_MODE] = NameMatchMode.CONTAINS.name
        savedStateHandle[KEY_CASE_SENSITIVE] = false
        savedStateHandle[KEY_TYPE_FILTER] = SearchTypeFilter.ALL.name
        savedStateHandle[KEY_INCLUDE_HIDDEN] = showHidden
        savedStateHandle[KEY_MIN_SIZE_KB] = ""
        savedStateHandle[KEY_MAX_SIZE_KB] = ""
        _ui.update {
            it.copy(
                contentQuery = "",
                nameMode = NameMatchMode.CONTAINS,
                caseSensitive = false,
                typeFilter = SearchTypeFilter.ALL,
                includeHidden = showHidden,
                minSizeKbInput = "",
                maxSizeKbInput = "",
                invalidRegex = false,
                invalidSize = false,
            )
        }
    }

    fun startSearch(locale: Locale = Locale.getDefault()) {
        val state = _ui.value
        val minBytes = parseSizeKb(state.minSizeKbInput)
        val maxBytes = parseSizeKb(state.maxSizeKbInput)
        if ((state.minSizeKbInput.isNotBlank() && minBytes == null) ||
            (state.maxSizeKbInput.isNotBlank() && maxBytes == null) ||
            (minBytes != null && maxBytes != null && minBytes > maxBytes)
        ) {
            _ui.update { it.copy(invalidSize = true) }
            return
        }
        if (state.nameQuery.isBlank() &&
            state.contentQuery.isBlank() &&
            minBytes == null &&
            maxBytes == null
        ) {
            return
        }
        searchJob?.cancel()
        accumulatedResults.clear()
        lastResultsEmitMs = 0L
        _results.value = emptyList()
        _progress.value = SearchProgressUi()

        val query = SearchQuery(
            rootDir = state.activeRoot,
            nameQuery = state.nameQuery.trim(),
            nameMode = state.nameMode,
            caseSensitive = state.caseSensitive,
            typeFilter = state.typeFilter,
            includeHidden = state.includeHidden,
            minSizeBytes = minBytes,
            maxSizeBytes = maxBytes,
            contentQuery = state.contentQuery,
        )
        _ui.update {
            it.copy(
                searching = true,
                hasSearched = true,
                invalidRegex = false,
                invalidSize = false,
                resultCount = 0,
                capped = false,
            )
        }
        searchJob = viewModelScope.launch {
            try {
                FileSearchRepository.searchStreaming(query, locale).collect { event ->
                    when (event) {
                        is SearchEvent.Batch -> {
                            accumulatedResults.addAll(event.items)
                            val count = accumulatedResults.size
                            val now = SystemClock.elapsedRealtime()
                            if (count <= INITIAL_FAST_EMIT_COUNT ||
                                now - lastResultsEmitMs >= RESULTS_EMIT_INTERVAL_MS
                            ) {
                                lastResultsEmitMs = now
                                _results.value = accumulatedResults.toList()
                            }
                            _progress.value = SearchProgressUi(
                                scannedCount = event.scannedCount,
                                currentDirLabel = event.currentDir,
                            )
                            _ui.update { it.copy(resultCount = count) }
                        }
                        is SearchEvent.Progress -> {
                            _progress.value = SearchProgressUi(
                                scannedCount = event.scannedCount,
                                currentDirLabel = event.currentDir,
                            )
                        }
                        is SearchEvent.Completed -> {
                            _results.value = accumulatedResults.toList()
                            _progress.value = SearchProgressUi(
                                scannedCount = event.scannedCount,
                                currentDirLabel = "",
                            )
                            _ui.update {
                                it.copy(
                                    searching = false,
                                    resultCount = accumulatedResults.size,
                                    capped = event.capped,
                                )
                            }
                        }
                        SearchEvent.InvalidPattern -> {
                            accumulatedResults.clear()
                            _results.value = emptyList()
                            _ui.update {
                                it.copy(
                                    searching = false,
                                    resultCount = 0,
                                    invalidRegex = true,
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                if (accumulatedResults.isNotEmpty()) {
                    _results.value = accumulatedResults.toList()
                }
                _ui.update {
                    it.copy(
                        searching = false,
                        resultCount = accumulatedResults.size,
                    )
                }
                throw e
            }
        }
    }

    fun stopSearch() {
        searchJob?.cancel()
        if (accumulatedResults.isNotEmpty()) {
            _results.value = accumulatedResults.toList()
        }
        _ui.update {
            it.copy(
                searching = false,
                resultCount = accumulatedResults.size,
            )
        }
    }

    private fun parseSizeKb(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val kb = trimmed.toLongOrNull() ?: return null
        if (kb < 0L) return null
        return if (kb > Long.MAX_VALUE / 1024L) null else kb * 1024L
    }

    override fun onCleared() {
        searchJob?.cancel()
        accumulatedResults.clear()
    }

    private companion object {
        const val INITIAL_FAST_EMIT_COUNT = 50
        const val RESULTS_EMIT_INTERVAL_MS = 200L
        const val KEY_SCOPE_PATH = "search_scope_path"
        const val KEY_USE_INTERNAL = "search_use_internal"
        const val KEY_NAME_QUERY = "search_name_query"
        const val KEY_CONTENT_QUERY = "search_content_query"
        const val KEY_NAME_MODE = "search_name_mode"
        const val KEY_CASE_SENSITIVE = "search_case_sensitive"
        const val KEY_TYPE_FILTER = "search_type_filter"
        const val KEY_INCLUDE_HIDDEN = "search_include_hidden"
        const val KEY_MIN_SIZE_KB = "search_min_size_kb"
        const val KEY_MAX_SIZE_KB = "search_max_size_kb"
        const val KEY_FILTERS_EXPANDED = "search_filters_expanded"
    }
}
package com.fmanager.org.ui.search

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
    val scannedCount: Int = 0,
    val currentDirLabel: String = "",
    val results: List<SearchResultItem> = emptyList(),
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
) : ViewModel() {

    private val _ui = MutableStateFlow(
        SearchUi(includeHidden = prefs.showHidden.value),
    )
    val ui: StateFlow<SearchUi> = _ui.asStateFlow()

    private var searchJob: Job? = null

    fun prepareForFolder(folder: File) {
        stopSearch()
        val atRoot = folder.absolutePath == FileRepository.storageRoot.absolutePath
        _ui.update {
            it.copy(
                scopeDir = folder,
                useInternalRoot = atRoot,
                includeHidden = prefs.showHidden.value,
                hasSearched = false,
                invalidRegex = false,
                invalidSize = false,
                scannedCount = 0,
                currentDirLabel = "",
                results = emptyList(),
                capped = false,
            )
        }
    }

    fun updateNameQuery(q: String) =
        _ui.update { it.copy(nameQuery = q, invalidRegex = false) }

    fun updateContentQuery(q: String) =
        _ui.update { it.copy(contentQuery = q) }

    fun setUseInternalRoot(internalRoot: Boolean) =
        _ui.update { it.copy(useInternalRoot = internalRoot) }

    fun setNameMode(mode: NameMatchMode) =
        _ui.update { it.copy(nameMode = mode, invalidRegex = false) }

    fun toggleCaseSensitive() =
        _ui.update { it.copy(caseSensitive = !it.caseSensitive) }

    fun setTypeFilter(type: SearchTypeFilter) =
        _ui.update { it.copy(typeFilter = type) }

    fun toggleIncludeHidden() =
        _ui.update { it.copy(includeHidden = !it.includeHidden) }

    fun updateMinSizeKb(input: String) =
        _ui.update { it.copy(minSizeKbInput = input, invalidSize = false) }

    fun updateMaxSizeKb(input: String) =
        _ui.update { it.copy(maxSizeKbInput = input, invalidSize = false) }

    fun toggleFiltersExpanded() =
        _ui.update { it.copy(filtersExpanded = !it.filtersExpanded) }

    fun clearFilters() {
        _ui.update {
            it.copy(
                contentQuery = "",
                nameMode = NameMatchMode.CONTAINS,
                caseSensitive = false,
                typeFilter = SearchTypeFilter.ALL,
                includeHidden = prefs.showHidden.value,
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
                scannedCount = 0,
                currentDirLabel = "",
                results = emptyList(),
                capped = false,
            )
        }

        searchJob = viewModelScope.launch {
            try {
                FileSearchRepository.searchStreaming(query, locale).collect { event ->
                    when (event) {
                        is SearchEvent.Batch -> _ui.update { s ->
                            s.copy(
                                results = s.results + event.items,
                                scannedCount = event.scannedCount,
                                currentDirLabel = event.currentDir,
                            )
                        }
                        is SearchEvent.Progress -> _ui.update { s ->
                            s.copy(
                                scannedCount = event.scannedCount,
                                currentDirLabel = event.currentDir,
                            )
                        }
                        is SearchEvent.Completed -> _ui.update { s ->
                            s.copy(
                                searching = false,
                                scannedCount = event.scannedCount,
                                capped = event.capped,
                            )
                        }
                        SearchEvent.InvalidPattern -> _ui.update { s ->
                            s.copy(
                                searching = false,
                                invalidRegex = true,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                _ui.update { it.copy(searching = false) }
                throw e
            }
        }
    }

    fun stopSearch() {
        searchJob?.cancel()
        _ui.update { it.copy(searching = false) }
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
    }
}
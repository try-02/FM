package com.fmanager.org.ui.editor

import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmanager.org.R
import com.fmanager.org.data.SessionStore
import com.fmanager.org.util.formatSize
import kotlin.math.roundToInt

private const val SEARCH_SYMBOL_KEY = "__SEARCH__"
private val EDITOR_SYMBOLS = listOf(
    "⇥" to "\t",
    "{" to "{",
    "}" to "}",
    "(" to "(",
    ")" to ")",
    "[" to "[",
    "]" to "]",
    ";" to ";",
    "\"" to "\"",
    "'" to "'",
    "<" to "<",
    ">" to ">",
    "/" to "/",
    "\\" to "\\",
    "=" to "=",
    ":" to ":",
    "." to ".",
    "," to ",",
    "🔍" to SEARCH_SYMBOL_KEY,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    vm: EditorViewModel,
    snackbarHostState: SnackbarHostState,
    onBackToBrowser: () -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val activeTab = ui.activeTab
    val controller = remember { SoraEditorController() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var menuExpanded by remember { mutableStateOf(false) }

    val hideKeyboard: () -> Unit = {
        controller.hideKeyboard()
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val imm = view.context.getSystemService(InputMethodManager::class.java)
        val token = view.windowToken
        if (token != null) {
            imm?.hideSoftInputFromWindow(token, 0)
        }
    }
    val exitEditor: () -> Unit = {
        controller.flush()
        hideKeyboard()
        onBackToBrowser()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                controller.flush()
                vm.persistSessionImmediately()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            hideKeyboard()
        }
    }
    LaunchedEffect(activeTab?.id) {
        vm.ensureActiveTabLoaded()
    }
    BackHandler(enabled = ui.immersive) {
        vm.exitImmersive()
    }
    BackHandler(enabled = !ui.immersive && ui.search.open) {
        hideKeyboard()
        vm.closeSearch()
    }
    BackHandler(enabled = !ui.immersive && !ui.search.open) {
        exitEditor()
    }

    Scaffold(
        topBar = {
            if (!ui.immersive) {
                Column {
                    TopAppBar(
                        title = {
                            if (activeTab != null) {
                                Column {
                                    Text(
                                        text = if (activeTab.isDirty) "${activeTab.name} •" else activeTab.name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val zoomLabel = stringResource(
                                        R.string.editor_zoom_badge,
                                        activeTab.fontSizeSp.roundToInt(),
                                    )
                                    val roBadge = if (activeTab.readOnly) {
                                        " • ${stringResource(R.string.editor_read_only_badge)}"
                                    } else {
                                        ""
                                    }
                                    val binBadge = if (activeTab.isBinary) {
                                        " • ${stringResource(R.string.editor_binary_badge)}"
                                    } else {
                                        ""
                                    }
                                    val archiveOrigin = activeTab.archiveOrigin
                                    val archiveBadge = if (archiveOrigin != null) {
                                        " • ${stringResource(R.string.editor_inside_archive, archiveOrigin.archiveFile.name)}"
                                    } else {
                                        ""
                                    }
                                    Text(
                                        text = "$zoomLabel$roBadge$binBadge$archiveBadge",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            } else {
                                Text(stringResource(R.string.editor_title))
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = exitEditor) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.editor_back_to_browser),
                                )
                            }
                        },
                        actions = {
                            if (activeTab != null) {
                                if (!activeTab.isPagedMode && !activeTab.readOnly) {
                                    IconButton(
                                        onClick = controller::undo,
                                        enabled = ui.canUndo,
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Undo,
                                            contentDescription = stringResource(R.string.editor_undo),
                                        )
                                    }
                                    IconButton(
                                        onClick = controller::redo,
                                        enabled = ui.canRedo,
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Redo,
                                            contentDescription = stringResource(R.string.editor_redo),
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            controller.flush()
                                            vm.saveActiveTab()
                                        },
                                        enabled = activeTab.isDirty && !ui.saving,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Save,
                                            contentDescription = stringResource(R.string.editor_save),
                                        )
                                    }
                                }
                                if (!activeTab.loading && activeTab.errorRes == null) {
                                    IconButton(
                                        onClick = {
                                            if (!activeTab.isPagedMode) controller.flush()
                                            vm.toggleSearch()
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Search,
                                            contentDescription = stringResource(R.string.editor_search),
                                        )
                                    }
                                }
                                Box {
                                    IconButton(onClick = { menuExpanded = true }) {
                                        Icon(
                                            imageVector = Icons.Filled.MoreVert,
                                            contentDescription = stringResource(R.string.editor_more),
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.editor_word_wrap)) },
                                            trailingIcon = {
                                                if (activeTab.wordWrap) {
                                                    Icon(Icons.Filled.Check, contentDescription = null)
                                                }
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                vm.toggleWordWrapActiveTab()
                                            },
                                        )
                                        val allowToggleReadOnly = !activeTab.isPagedMode &&
                                            (activeTab.archiveOrigin == null || activeTab.archiveOrigin.canWriteBack)
                                        if (allowToggleReadOnly) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.editor_read_only)) },
                                                trailingIcon = {
                                                    if (activeTab.readOnly) {
                                                        Icon(Icons.Filled.Check, contentDescription = null)
                                                    }
                                                },
                                                onClick = {
                                                    menuExpanded = false
                                                    vm.toggleReadOnlyActiveTab()
                                                },
                                            )
                                        }
                                        if (!activeTab.isPagedMode &&
                                            !activeTab.isBinary &&
                                            TextMateSetup.scopeForFileName(activeTab.name) != null
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.editor_syntax)) },
                                                trailingIcon = {
                                                    if (activeTab.syntaxHighlighting) {
                                                        Icon(Icons.Filled.Check, contentDescription = null)
                                                    }
                                                },
                                                onClick = {
                                                    menuExpanded = false
                                                    vm.toggleSyntaxHighlightingActiveTab()
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.editor_reset_zoom)) },
                                            onClick = {
                                                menuExpanded = false
                                                vm.resetZoomActiveTab()
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.editor_immersive)) },
                                            onClick = {
                                                menuExpanded = false
                                                vm.toggleImmersive()
                                            },
                                        )
                                    }
                                }
                            }
                        },
                    )
                    if (ui.saving) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (ui.tabs.isNotEmpty()) {
                        EditorTabStrip(
                            tabs = ui.tabs,
                            activeIndex = ui.activeTabIndex,
                            onSelectTab = { index ->
                                if (index != ui.activeTabIndex) {
                                    controller.flush()
                                    vm.selectTab(index)
                                }
                            },
                            onCloseTab = { tabId ->
                                if (tabId == activeTab?.id) {
                                    controller.flush()
                                }
                                vm.requestCloseTab(tabId)
                            },
                        )
                    }
                    if (ui.search.open && activeTab != null && !activeTab.loading && activeTab.errorRes == null) {
                        SearchReplaceBar(
                            search = ui.search,
                            canReplace = !activeTab.isPagedMode && !activeTab.readOnly,
                            onQueryChange = vm::updateSearchQuery,
                            onReplacementChange = vm::updateReplacement,
                            onToggleCase = vm::toggleCaseSensitive,
                            onToggleRegex = vm::toggleRegex,
                            onToggleReplace = vm::toggleReplaceBar,
                            onPrev = {
                                if (!activeTab.isPagedMode) controller.flush()
                                vm.findPrev()
                            },
                            onNext = {
                                if (!activeTab.isPagedMode) controller.flush()
                                vm.findNext()
                            },
                            onReplaceOne = {
                                controller.flush()
                                vm.replaceCurrentMatch { start, end, repl ->
                                    controller.replaceRange(start, end, repl)
                                }
                            },
                            onReplaceAll = {
                                controller.flush()
                                vm.replaceAllMatches { expected, fullText ->
                                    controller.replaceAllTextIfUnchanged(expected, fullText)
                                }
                            },
                            onClose = {
                                hideKeyboard()
                                vm.closeSearch()
                            },
                        )
                    }
                }
            }
        },
        bottomBar = {
            if (activeTab != null &&
                !activeTab.isPagedMode &&
                !activeTab.readOnly &&
                !activeTab.loading &&
                activeTab.errorRes == null
            ) {
                SymbolToolbar(
                    onInsert = { value ->
                        if (value == SEARCH_SYMBOL_KEY) {
                            controller.flush()
                            vm.openSearch()
                        } else {
                            controller.insertSymbol(value)
                        }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            val errorRes = activeTab?.errorRes
            when {
                activeTab == null && ui.restoringSession -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                activeTab == null -> EditorEmptyState(onBackToBrowser = exitEditor)
                activeTab.loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                errorRes != null -> EditorErrorState(
                    message = stringResource(errorRes),
                    onBackToBrowser = exitEditor,
                )
                activeTab.isPagedMode -> PagedTextViewer(
                    tab = activeTab,
                    matches = if (ui.search.open && ui.search.isResultCurrent) ui.search.matches else emptyList(),
                    activeMatchIndex = ui.search.activeMatchIndex,
                    onPrevPage = { vm.loadPagedPage(activeTab.id, activeTab.pagedPageIndex - 1) },
                    onNextPage = { vm.loadPagedPage(activeTab.id, activeTab.pagedPageIndex + 1) },
                    onZoomOut = { vm.zoomPagedText(activeTab.id, -2f) },
                    onZoomIn = { vm.zoomPagedText(activeTab.id, 2f) },
                    onLoadFull = vm::forceLoadFullActiveTab,
                )
                else -> {
                    val content = vm.bufferTextFor(activeTab.id) ?: ""
                    val loadToken = "${activeTab.id}:${activeTab.bufferVersion}"
                    SoraEditorView(
                        controller = controller,
                        tabId = activeTab.id,
                        fileName = activeTab.name,
                        loadToken = loadToken,
                        text = content,
                        initialLine = activeTab.cursorLine,
                        initialColumn = activeTab.cursorColumn,
                        wordWrap = activeTab.wordWrap,
                        readOnly = activeTab.readOnly,
                        syntaxHighlighting = activeTab.syntaxHighlighting,
                        fontSizeSp = activeTab.fontSizeSp,
                        searchJumpVersion = ui.search.jumpVersion,
                        activeSearchMatch = if (ui.search.open && ui.search.isResultCurrent) {
                            ui.search.activeMatch
                        } else {
                            null
                        },
                        onContentMutated = { canUndo, canRedo ->
                            vm.updateDirtyAndUndoState(
                                tabId = activeTab.id,
                                isDirty = true,
                                canUndo = canUndo,
                                canRedo = canRedo,
                            )
                        },
                        onUndoRedoChanged = { canUndo, canRedo ->
                            vm.updateUndoRedoState(activeTab.id, canUndo, canRedo)
                        },
                        onFontSizeChanged = { sp ->
                            vm.updateFontSize(activeTab.id, sp)
                        },
                        onFlushBuffer = { id, text, line, column, canUndo, canRedo ->
                            val prev = vm.bufferTextFor(id)
                            val changed = prev != null && prev != text
                            vm.syncActiveBuffer(
                                tabId = id,
                                text = text,
                                cursorLine = line,
                                cursorColumn = column,
                                isDirty = changed,
                                canUndo = canUndo,
                                canRedo = canRedo,
                            )
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            if (ui.immersive && activeTab != null) {
                FilledTonalIconButton(
                    onClick = vm::exitImmersive,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                        )
                        .padding(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.FullscreenExit,
                        contentDescription = stringResource(R.string.editor_exit_immersive),
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchReplaceBar(
    search: SearchUiState,
    canReplace: Boolean,
    onQueryChange: (String) -> Unit,
    onReplacementChange: (String) -> Unit,
    onToggleCase: () -> Unit,
    onToggleRegex: () -> Unit,
    onToggleReplace: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onReplaceOne: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = search.query,
                    onValueChange = onQueryChange,
                    placeholder = { Text(stringResource(R.string.editor_find_hint)) },
                    singleLine = true,
                    isError = search.invalidRegex,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onNext() }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                val countText = when {
                    search.invalidRegex -> stringResource(R.string.editor_regex_invalid)
                    !search.isResultCurrent || search.query.isEmpty() -> ""
                    search.matches.isEmpty() -> "0"
                    search.capped -> {
                        val maxStr = stringResource(
                            R.string.editor_matches_capped,
                            EditorSearchEngine.MAX_INDEXED_MATCHES,
                        )
                        "${search.activeMatchIndex + 1}/$maxStr"
                    }
                    else -> "${search.activeMatchIndex + 1}/${search.matches.size}"
                }
                if (countText.isNotEmpty()) {
                    Text(
                        text = countText,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (search.invalidRegex) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                IconButton(
                    onClick = onPrev,
                    enabled = search.query.isNotEmpty() && !search.searching,
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.editor_find_prev),
                    )
                }
                IconButton(
                    onClick = onNext,
                    enabled = search.query.isNotEmpty() && !search.searching,
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.editor_find_next),
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.editor_search_close),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val caseDesc = stringResource(R.string.editor_case_sensitive)
                FilterChip(
                    selected = search.caseSensitive,
                    onClick = onToggleCase,
                    label = { Text("Aa") },
                    modifier = Modifier.semantics { contentDescription = caseDesc },
                )
                val regexDesc = stringResource(R.string.editor_regex)
                FilterChip(
                    selected = search.useRegex,
                    onClick = onToggleRegex,
                    label = { Text(".*") },
                    modifier = Modifier.semantics { contentDescription = regexDesc },
                )
                if (canReplace) {
                    val replaceToggleDesc = stringResource(R.string.editor_replace_toggle)
                    FilterChip(
                        selected = search.showReplace,
                        onClick = onToggleReplace,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(stringResource(R.string.editor_replace_one)) },
                        modifier = Modifier.semantics { contentDescription = replaceToggleDesc },
                    )
                }
            }
            if (canReplace && search.showReplace) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = search.replacement,
                        onValueChange = onReplacementChange,
                        placeholder = { Text(stringResource(R.string.editor_replace_hint)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(4.dp))
                    TextButton(
                        onClick = onReplaceOne,
                        enabled = search.isResultCurrent && search.matches.isNotEmpty() && !search.searching,
                    ) {
                        Text(stringResource(R.string.editor_replace_one))
                    }
                    TextButton(
                        onClick = onReplaceAll,
                        enabled = search.query.isNotEmpty() && !search.invalidRegex && !search.searching,
                    ) {
                        Text(stringResource(R.string.editor_replace_all))
                    }
                }
            }
        }
    }
    HorizontalDivider()
}

@Composable
private fun EditorTabStrip(
    tabs: List<EditorTab>,
    activeIndex: Int,
    onSelectTab: (Int) -> Unit,
    onCloseTab: (String) -> Unit,
) {
    val safeIndex = activeIndex.coerceIn(0, tabs.lastIndex)
    PrimaryScrollableTabRow(
        selectedTabIndex = safeIndex,
        edgePadding = 4.dp,
    ) {
        tabs.forEachIndexed { index, tab ->
            Tab(
                selected = index == safeIndex,
                onClick = { onSelectTab(index) },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (tab.isDirty) "• ${tab.name}" else tab.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 160.dp),
                        )
                        IconButton(
                            onClick = { onCloseTab(tab.id) },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.editor_close_tab, tab.name),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun SymbolToolbar(onInsert: (String) -> Unit) {
    val bottomInsets = WindowInsets.navigationBars
        .union(WindowInsets.ime)
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    val tabDesc = stringResource(R.string.symbol_tab)
    val searchDesc = stringResource(R.string.editor_search)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
    ) {
        Column {
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(bottomInsets)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EDITOR_SYMBOLS.forEach { (label, value) ->
                    val desc = when (value) {
                        "\t" -> tabDesc
                        SEARCH_SYMBOL_KEY -> searchDesc
                        else -> stringResource(R.string.symbol_insert, label)
                    }
                    TextButton(
                        onClick = { onInsert(value) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = desc },
                    ) {
                        Text(
                            text = label,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PagedTextViewer(
    tab: EditorTab,
    matches: List<SearchMatch>,
    activeMatchIndex: Int,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    onLoadFull: () -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val sizeLabel = remember(tab.pagedTotalBytes, locale) {
        formatSize(tab.pagedTotalBytes, locale)
    }
    val bottomInsets = WindowInsets.navigationBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    val matchBg = MaterialTheme.colorScheme.secondaryContainer
    val activeMatchBg = MaterialTheme.colorScheme.primaryContainer
    val annotatedContent: AnnotatedString = remember(
        tab.pagedContent,
        matches,
        activeMatchIndex,
        matchBg,
        activeMatchBg,
    ) {
        if (matches.isEmpty()) {
            AnnotatedString(tab.pagedContent)
        } else {
            buildAnnotatedString {
                append(tab.pagedContent)
                val len = tab.pagedContent.length
                matches.forEachIndexed { idx, m ->
                    val s = m.startIndex.coerceIn(0, len)
                    val e = m.endIndex.coerceIn(s, len)
                    if (e > s) {
                        addStyle(
                            style = SpanStyle(background = if (idx == activeMatchIndex) activeMatchBg else matchBg),
                            start = s,
                            end = e,
                        )
                    }
                }
            }
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.editor_paged_info,
                        tab.pagedPageIndex + 1,
                        tab.pagedTotalPages,
                        sizeLabel,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.editor_too_large_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (tab.canForceFullLoad) {
                    TextButton(onClick = onLoadFull) {
                        Text(stringResource(R.string.editor_load_full))
                    }
                }
            }
        }
        HorizontalDivider()
        val vScroll = rememberScrollState()
        val hScroll = rememberScrollState()
        LaunchedEffect(tab.pagedPageIndex) {
            vScroll.scrollTo(0)
            hScroll.scrollTo(0)
        }
        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(vScroll)
                .then(if (tab.wordWrap) Modifier else Modifier.horizontalScroll(hScroll))
                .padding(16.dp),
        ) {
            Text(
                text = annotatedContent,
                fontFamily = FontFamily.Monospace,
                fontSize = tab.fontSizeSp.sp,
                lineHeight = (tab.fontSizeSp * 1.4f).sp,
                softWrap = tab.wordWrap,
            )
        }
        HorizontalDivider()
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(bottomInsets)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = onPrevPage,
                    enabled = tab.pagedPageIndex > 0,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.editor_paged_prev),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onZoomOut,
                        enabled = tab.fontSizeSp > SessionStore.MIN_FONT_SP,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Remove,
                            contentDescription = stringResource(R.string.editor_zoom_out),
                        )
                    }
                    Text(
                        text = "${tab.pagedPageIndex + 1} / ${tab.pagedTotalPages}",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    IconButton(
                        onClick = onZoomIn,
                        enabled = tab.fontSizeSp < SessionStore.MAX_FONT_SP,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = stringResource(R.string.editor_zoom_in),
                        )
                    }
                }
                IconButton(
                    onClick = onNextPage,
                    enabled = tab.pagedPageIndex < tab.pagedTotalPages - 1,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.editor_paged_next),
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorEmptyState(onBackToBrowser: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.editor_empty),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.editor_empty_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onBackToBrowser) {
            Text(stringResource(R.string.editor_back_to_browser))
        }
    }
}

@Composable
private fun EditorErrorState(message: String, onBackToBrowser: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onBackToBrowser) {
            Text(stringResource(R.string.editor_back_to_browser))
        }
    }
}
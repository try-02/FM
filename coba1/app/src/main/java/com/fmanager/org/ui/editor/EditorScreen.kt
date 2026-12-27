package com.fmanager.org.ui.editor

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmanager.org.R
import com.fmanager.org.data.SessionStore
import com.fmanager.org.util.formatSize
import kotlin.math.roundToInt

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
    var menuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(activeTab?.id) {
        vm.ensureActiveTabLoaded()
    }

    BackHandler(enabled = ui.immersive) {
        vm.exitImmersive()
    }
    BackHandler(enabled = !ui.immersive) {
        controller.flush()
        onBackToBrowser()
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
                                    Text(
                                        text = "$zoomLabel$roBadge$binBadge",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            } else {
                                Text(stringResource(R.string.editor_title))
                            }
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = {
                                    controller.flush()
                                    onBackToBrowser()
                                },
                            ) {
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
                                        if (!activeTab.isPagedMode) {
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
                SymbolToolbar(onInsert = controller::insertSymbol)
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            when {
                activeTab == null -> EditorEmptyState(onBackToBrowser = onBackToBrowser)
                activeTab.loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                activeTab.errorRes != null -> EditorErrorState(
                    message = stringResource(activeTab.errorRes),
                    onBackToBrowser = onBackToBrowser,
                )
                activeTab.isPagedMode -> PagedTextViewer(
                    tab = activeTab,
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
                        loadToken = loadToken,
                        text = content,
                        initialLine = activeTab.cursorLine,
                        wordWrap = activeTab.wordWrap,
                        readOnly = activeTab.readOnly,
                        fontSizeSp = activeTab.fontSizeSp,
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
                        onFlushBuffer = { id, text, line, canUndo, canRedo ->
                            val prev = vm.bufferTextFor(id)
                            val changed = prev != null && prev != text
                            vm.syncActiveBuffer(
                                tabId = id,
                                text = text,
                                cursorLine = line,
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
                    val desc = if (value == "\t") tabDesc else stringResource(R.string.symbol_insert, label)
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
                text = tab.pagedContent,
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
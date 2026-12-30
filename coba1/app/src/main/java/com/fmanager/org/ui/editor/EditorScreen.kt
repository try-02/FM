package com.fmanager.org.ui.editor

import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmanager.org.R
import com.fmanager.org.data.SessionStore
import com.fmanager.org.ui.components.AppEmptyState
import com.fmanager.org.ui.components.AppIcons
import com.fmanager.org.ui.theme.JetBrainsMonoFamily
import com.fmanager.org.util.formatSize
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val SheetTopShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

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
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var menuSheetOpen by remember { mutableStateOf(false) }
    var editorFocused by remember { mutableStateOf(false) }

    var searchFocusToken by remember { mutableIntStateOf(0) }
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var findBarBounds by remember { mutableStateOf<Rect?>(null) }
    var replaceBarBounds by remember { mutableStateOf<Rect?>(null) }
    var findFocused by remember { mutableStateOf(false) }
    var replaceFocused by remember { mutableStateOf(false) }

    val searchBarVisible = !ui.immersive &&
        ui.search.open &&
        activeTab != null &&
        !activeTab.loading &&
        activeTab.errorRes == null
    val replaceBarVisible = searchBarVisible &&
        !activeTab.isPagedMode &&
        !activeTab.readOnly &&
        ui.search.showReplace
    val latestSearchBarVisible by rememberUpdatedState(searchBarVisible)
    val latestReplaceBarVisible by rememberUpdatedState(replaceBarVisible)
    val latestAnySearchFocused by rememberUpdatedState(findFocused || replaceFocused)

    val hideKeyboard: () -> Unit = {
        controller.hideKeyboard()
        focusManager.clearFocus(force = true)
        if (keyboardController != null) {
            keyboardController.hide()
        }
        val imm = view.context.getSystemService(InputMethodManager::class.java)
        val token = view.windowToken
        if (imm != null && token != null) {
            imm.hideSoftInputFromWindow(token, 0)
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
    LaunchedEffect(activeTab?.readOnly, activeTab?.isPagedMode, activeTab?.loading) {
        if (activeTab == null || activeTab.readOnly || activeTab.isPagedMode || activeTab.loading) {
            editorFocused = false
        }
    }
    BackHandler(enabled = !menuSheetOpen && ui.immersive) {
        vm.exitImmersive()
    }
    BackHandler(enabled = !menuSheetOpen && !ui.immersive && ui.search.open) {
        hideKeyboard()
        vm.closeSearch()
    }
    BackHandler(enabled = !menuSheetOpen && !ui.immersive && !ui.search.open) {
        exitEditor()
    }

    val canShowSymbolBar = activeTab != null &&
        !activeTab.isPagedMode &&
        !activeTab.readOnly &&
        !activeTab.loading &&
        activeTab.errorRes == null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootCoords = it }
            .pointerInput(Unit) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial,
                    )
                    if (!latestSearchBarVisible || !latestAnySearchFocused) {
                        return@awaitEachGesture
                    }

                    val downRootPos = rootCoords?.localToRoot(down.position) ?: down.position
                    val insideFind = findBarBounds?.contains(downRootPos) == true
                    val insideReplace = latestReplaceBarVisible &&
                        (replaceBarBounds?.contains(downRootPos) == true)
                    if (insideFind || insideReplace) {
                        return@awaitEachGesture
                    }

                    var cancelled = false
                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Final)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if ((change.position - down.position).getDistance() > touchSlop) {
                            cancelled = true
                            break
                        }
                        if (!change.pressed) {
                            break
                        }
                    }
                    if (!cancelled) {
                        hideKeyboard()
                    }
                }
            },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                if (!ui.immersive) {
                    Column {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                            title = {
                                if (activeTab != null) {
                                    val openSheetLabel = stringResource(R.string.editor_open_sheet_desc)
                                    val tabCountText = if (ui.tabs.size > 1) {
                                        pluralStringResource(R.plurals.editor_tab_count, ui.tabs.size, ui.tabs.size)
                                    } else {
                                        null
                                    }
                                    val dirtyText = if (activeTab.isDirty) {
                                        stringResource(R.string.editor_unsaved_short)
                                    } else {
                                        null
                                    }
                                    val roText = if (activeTab.readOnly) {
                                        stringResource(R.string.editor_read_only_badge)
                                    } else {
                                        null
                                    }
                                    val binText = if (activeTab.isBinary) {
                                        stringResource(R.string.editor_binary_badge)
                                    } else {
                                        null
                                    }
                                    val archiveOrigin = activeTab.archiveOrigin
                                    val archiveText = archiveOrigin?.let {
                                        stringResource(R.string.editor_inside_archive, it.archiveFile.name)
                                    }
                                    val subtitle = remember(
                                        tabCountText,
                                        dirtyText,
                                        roText,
                                        binText,
                                        archiveText,
                                        activeTab.fontSizeSp,
                                    ) {
                                        buildList {
                                            if (tabCountText != null) add(tabCountText)
                                            if (dirtyText != null) add(dirtyText)
                                            if (roText != null) add(roText)
                                            if (binText != null) add(binText)
                                            if (archiveText != null) add(archiveText)
                                            if (isEmpty()) add("${activeTab.fontSizeSp.roundToInt()}sp")
                                        }.joinToString(" • ")
                                    }

                                    Column(
                                        modifier = Modifier
                                            .clip(MaterialTheme.shapes.small)
                                            .clickable(
                                                role = Role.Button,
                                                onClickLabel = openSheetLabel,
                                            ) {
                                                if (!activeTab.isPagedMode) controller.flush()
                                                menuSheetOpen = true
                                            }
                                            .heightIn(min = 48.dp)
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = activeTab.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (activeTab.isDirty) {
                                                Spacer(Modifier.width(6.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.dp)
                                                        .clip(CircleShape)
                                                        .background(MaterialTheme.colorScheme.primary),
                                                )
                                            }
                                            Spacer(Modifier.width(2.dp))
                                            Icon(
                                                imageVector = Icons.Filled.KeyboardArrowDown,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.bodySmall,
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
                                        val saveEnabled = activeTab.isDirty && !ui.saving
                                        IconButton(
                                            onClick = {
                                                controller.flush()
                                                vm.saveActiveTab()
                                            },
                                            enabled = saveEnabled,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Save,
                                                contentDescription = stringResource(R.string.editor_save),
                                                tint = if (saveEnabled) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                                },
                                            )
                                        }
                                    }
                                    if (!activeTab.loading && activeTab.errorRes == null) {
                                        IconButton(
                                            onClick = {
                                                if (!activeTab.isPagedMode) controller.flush()
                                                if (ui.search.open) {
                                                    hideKeyboard()
                                                } else {
                                                    searchFocusToken += 1
                                                }
                                                vm.toggleSearch()
                                            },
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Search,
                                                contentDescription = stringResource(R.string.editor_search),
                                                tint = if (ui.search.open) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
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
                        AnimatedVisibility(
                            visible = searchBarVisible,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            if (activeTab != null) {
                                DisposableEffect(Unit) {
                                    onDispose {
                                        findFocused = false
                                        replaceFocused = false
                                        findBarBounds = null
                                        replaceBarBounds = null
                                    }
                                }
                                key(activeTab.id) {
                                    SearchReplaceBar(
                                        search = ui.search,
                                        canReplace = !activeTab.isPagedMode && !activeTab.readOnly,
                                        focusToken = searchFocusToken,
                                        onFindBoundsChanged = { findBarBounds = it },
                                        onReplaceBoundsChanged = { replaceBarBounds = it },
                                        onFindFocusChanged = { findFocused = it },
                                        onReplaceFocusChanged = { replaceFocused = it },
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
                    }
                }
            },
            bottomBar = {
                SymbolToolbarHost(
                    canShow = canShowSymbolBar,
                    editorFocused = editorFocused,
                    onInsert = controller::insertSymbol,
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { padding ->
            Box(
                modifier = Modifier
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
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
                    activeTab == null -> AppEmptyState(
                        icon = AppIcons.File,
                        title = stringResource(R.string.editor_empty),
                        description = stringResource(R.string.editor_empty_desc),
                        actionLabel = stringResource(R.string.editor_back_to_browser),
                        onAction = exitEditor,
                    )
                    activeTab.loading -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                    errorRes != null -> AppEmptyState(
                        icon = AppIcons.File,
                        title = stringResource(errorRes),
                        actionLabel = stringResource(R.string.editor_back_to_browser),
                        onAction = exitEditor,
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
                            onFocusChanged = { focused ->
                                editorFocused = focused
                            },
                            onFlushBuffer = { id, text, line, column, canUndo, canRedo ->
                                vm.syncActiveBuffer(
                                    tabId = id,
                                    text = text,
                                    cursorLine = line,
                                    cursorColumn = column,
                                    isDirty = false,
                                    canUndo = canUndo,
                                    canRedo = canRedo,
                                )
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (activeTab != null && !activeTab.loading && activeTab.errorRes == null) {
                    EditorFloatingActions(
                        immersive = ui.immersive,
                        onExitImmersive = vm::exitImmersive,
                        onCloseTab = {
                            if (!activeTab.isPagedMode) controller.flush()
                            hideKeyboard()
                            vm.requestCloseTab(activeTab.id, returnToBrowser = true)
                        },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = 16.dp,
                                bottom = if (activeTab.isPagedMode) 68.dp else 14.dp,
                            ),
                    )
                }
            }
        }
    }

    if (menuSheetOpen && activeTab != null) {
        EditorMenuSheet(
            tabs = ui.tabs,
            activeIndex = ui.activeTabIndex,
            activeTab = activeTab,
            onSelectTab = { index ->
                if (index != ui.activeTabIndex) {
                    controller.flush()
                    vm.selectTab(index)
                }
            },
            onCloseTab = { tabId ->
                if (tabId == activeTab.id) {
                    controller.flush()
                }
                vm.requestCloseTab(tabId, returnToBrowser = (tabId == activeTab.id))
            },
            onToggleWordWrap = vm::toggleWordWrapActiveTab,
            onToggleSyntax = vm::toggleSyntaxHighlightingActiveTab,
            onToggleReadOnly = vm::toggleReadOnlyActiveTab,
            onStepFontSize = vm::stepFontSizeActiveTab,
            onResetZoom = vm::resetZoomActiveTab,
            onToggleImmersive = vm::toggleImmersive,
            onDismiss = { menuSheetOpen = false },
        )
    }
}

@Composable
private fun EditorFloatingActions(
    immersive: Boolean,
    onExitImmersive: () -> Unit,
    onCloseTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (immersive) {
            Surface(
                onClick = onExitImmersive,
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                tonalElevation = 4.dp,
                shadowElevation = 4.dp,
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.FullscreenExit,
                        contentDescription = stringResource(R.string.editor_exit_immersive),
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.editor_exit_immersive_short),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
        }
        Surface(
            onClick = onCloseTab,
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 3.dp,
            shadowElevation = 4.dp,
            modifier = Modifier.heightIn(min = 40.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.editor_exit_tab),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorMenuSheet(
    tabs: List<EditorTab>,
    activeIndex: Int,
    activeTab: EditorTab,
    onSelectTab: (Int) -> Unit,
    onCloseTab: (String) -> Unit,
    onToggleWordWrap: () -> Unit,
    onToggleSyntax: () -> Unit,
    onToggleReadOnly: () -> Unit,
    onStepFontSize: (Float) -> Unit,
    onResetZoom: () -> Unit,
    onToggleImmersive: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    val hideThen: (() -> Unit) -> Unit = { action ->
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            if (!sheetState.isVisible) {
                onDismiss()
                action()
            }
        }
    }
    val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
    val allowToggleReadOnly = !activeTab.isPagedMode &&
        (activeTab.archiveOrigin == null || activeTab.archiveOrigin.canWriteBack)
    val allowToggleSyntax = !activeTab.isPagedMode &&
        !activeTab.isBinary &&
        TextMateSetup.scopeForFileName(activeTab.name) != null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = SheetTopShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .windowInsetsPadding(bottomInsets)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.editor_tabs_section),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .semantics { heading() },
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tabs.forEachIndexed { index, tab ->
                    val isSelected = index == activeIndex
                    val tabBg = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    }
                    val tabFg = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(tabBg)
                            .clickable {
                                if (isSelected) {
                                    hideThen {}
                                } else {
                                    hideThen { onSelectTab(index) }
                                }
                            }
                            .heightIn(min = 48.dp)
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (tab.isDirty) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.primary,
                                    ),
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = tab.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = tabFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { hideThen { onCloseTab(tab.id) } },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.editor_close_tab, tab.name),
                                tint = tabFg,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text(
                text = stringResource(R.string.editor_settings_section),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .semantics { heading() },
            )
            EditorSheetSwitchRow(
                label = stringResource(R.string.editor_word_wrap),
                checked = activeTab.wordWrap,
                onToggle = onToggleWordWrap,
            )
            if (allowToggleSyntax) {
                EditorSheetSwitchRow(
                    label = stringResource(R.string.editor_syntax),
                    checked = activeTab.syntaxHighlighting,
                    onToggle = onToggleSyntax,
                )
            }
            if (allowToggleReadOnly) {
                EditorSheetSwitchRow(
                    label = stringResource(R.string.editor_read_only),
                    checked = activeTab.readOnly,
                    onToggle = onToggleReadOnly,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable { hideThen(onToggleImmersive) }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.editor_immersive),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.editor_font_size_label),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (abs(activeTab.fontSizeSp - SessionStore.DEFAULT_FONT_SP) > 0.1f) {
                        Text(
                            text = stringResource(R.string.editor_reset),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onResetZoom)
                                .padding(vertical = 2.dp),
                        )
                    }
                }
                IconButton(
                    onClick = { onStepFontSize(-1f) },
                    enabled = activeTab.fontSizeSp > SessionStore.MIN_FONT_SP,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Remove,
                        contentDescription = stringResource(R.string.editor_zoom_out),
                    )
                }
                Text(
                    text = stringResource(R.string.editor_zoom_badge, activeTab.fontSizeSp.roundToInt()),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                IconButton(
                    onClick = { onStepFontSize(1f) },
                    enabled = activeTab.fontSizeSp < SessionStore.MAX_FONT_SP,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = stringResource(R.string.editor_zoom_in),
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorSheetSwitchRow(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Switch, onClick = onToggle)
            .heightIn(min = 52.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SymbolToolbarHost(
    canShow: Boolean,
    editorFocused: Boolean,
    onInsert: (String) -> Unit,
) {
    if (!canShow || !editorFocused) return
    val imeVisible = WindowInsets.isImeVisible
    if (!imeVisible) return
    SymbolToolbar(onInsert = onInsert)
}

@Composable
private fun SymbolToolbar(onInsert: (String) -> Unit) {
    val bottomInsets = WindowInsets.navigationBars
        .union(WindowInsets.ime)
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    val tabDesc = stringResource(R.string.symbol_tab)
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(bottomInsets)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EDITOR_SYMBOLS.forEach { (label, value) ->
                    val desc = if (value == "\t") {
                        tabDesc
                    } else {
                        stringResource(R.string.symbol_insert, label)
                    }
                    TextButton(
                        onClick = { onInsert(value) },
                        shape = MaterialTheme.shapes.extraSmall,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = desc },
                    ) {
                        Text(
                            text = label,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchReplaceBar(
    search: SearchUiState,
    canReplace: Boolean,
    focusToken: Int,
    onFindBoundsChanged: (Rect?) -> Unit,
    onReplaceBoundsChanged: (Rect?) -> Unit,
    onFindFocusChanged: (Boolean) -> Unit,
    onReplaceFocusChanged: (Boolean) -> Unit,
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
    val findState = rememberTextFieldState(initialText = search.query)
    val replaceState = rememberTextFieldState(initialText = search.replacement)
    val latestQuery by rememberUpdatedState(search.query)
    val latestReplacement by rememberUpdatedState(search.replacement)
    val findFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(focusToken) {
        if (focusToken > 0) {
            findFocusRequester.requestFocus()
            if (keyboardController != null) {
                keyboardController.show()
            }
        }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { findState.text.toString() }
            .distinctUntilChanged()
            .collect { q ->
                if (q != latestQuery) onQueryChange(q)
            }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { replaceState.text.toString() }
            .distinctUntilChanged()
            .collect { r ->
                if (r != latestReplacement) onReplacementChange(r)
            }
    }

    val canReplaceOne = search.isResultCurrent && search.matches.isNotEmpty() && !search.searching
    val canReplaceAll = search.query.isNotEmpty() && !search.invalidRegex && !search.searching
    val countText = when {
        search.invalidRegex -> ""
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

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (canReplace) {
                    IconButton(
                        onClick = onToggleReplace,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = if (search.showReplace) {
                                Icons.Filled.KeyboardArrowDown
                            } else {
                                Icons.AutoMirrored.Filled.KeyboardArrowRight
                            },
                            contentDescription = stringResource(R.string.editor_replace_toggle),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = if (search.invalidRegex) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                    } else {
                        null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 38.dp)
                        .onGloballyPositioned { onFindBoundsChanged(it.boundsInRoot()) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        BasicTextField(
                            state = findState,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            lineLimits = TextFieldLineLimits.SingleLine,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            onKeyboardAction = { onNext() },
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            decorator = { innerTextField ->
                                Box(
                                    contentAlignment = Alignment.CenterStart,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 38.dp),
                                ) {
                                    if (findState.text.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.editor_find_hint),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    innerTextField()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(findFocusRequester)
                                .onFocusChanged { onFindFocusChanged(it.hasFocus) },
                        )
                        if (findState.text.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    findState.clearText()
                                    onQueryChange("")
                                },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.search_clear_query),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        InlineToggleChip(
                            label = "Aa",
                            selected = search.caseSensitive,
                            contentDescription = stringResource(R.string.editor_case_sensitive),
                            onClick = onToggleCase,
                        )
                        InlineToggleChip(
                            label = ".*",
                            selected = search.useRegex,
                            contentDescription = stringResource(R.string.editor_regex),
                            onClick = onToggleRegex,
                        )
                    }
                }

                if (countText.isNotEmpty()) {
                    Text(
                        text = countText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (search.matches.isEmpty()) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }

                IconButton(
                    onClick = onPrev,
                    enabled = search.query.isNotEmpty() && !search.searching,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.editor_find_prev),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onNext,
                    enabled = search.query.isNotEmpty() && !search.searching,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.editor_find_next),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.editor_search_close),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (search.invalidRegex) {
                Text(
                    text = stringResource(R.string.editor_regex_invalid),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(
                        start = if (canReplace) 44.dp else 12.dp,
                        end = 12.dp,
                    ),
                )
            }

            AnimatedVisibility(
                visible = canReplace && search.showReplace,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                DisposableEffect(Unit) {
                    onDispose {
                        onReplaceFocusChanged(false)
                        onReplaceBoundsChanged(null)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Spacer(Modifier.width(34.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp)
                            .onGloballyPositioned { onReplaceBoundsChanged(it.boundsInRoot()) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = 12.dp,
                                    end = if (replaceState.text.isNotEmpty()) 4.dp else 12.dp,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicTextField(
                                state = replaceState,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                lineLimits = TextFieldLineLimits.SingleLine,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                onKeyboardAction = {
                                    if (canReplaceOne) onReplaceOne()
                                },
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorator = { innerTextField ->
                                    Box(
                                        contentAlignment = Alignment.CenterStart,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 38.dp),
                                    ) {
                                        if (replaceState.text.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.editor_replace_hint),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        innerTextField()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .onFocusChanged { onReplaceFocusChanged(it.hasFocus) },
                            )
                            if (replaceState.text.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        replaceState.clearText()
                                        onReplacementChange("")
                                    },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.search_clear_query),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                    CompactBarAction(
                        label = stringResource(R.string.editor_replace_one),
                        enabled = canReplaceOne,
                        onClick = onReplaceOne,
                    )
                    CompactBarAction(
                        label = stringResource(R.string.editor_replace_all),
                        enabled = canReplaceAll,
                        onClick = onReplaceAll,
                    )
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun InlineToggleChip(
    label: String,
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Checkbox, onClick = onClick)
            .heightIn(min = 28.dp)
            .defaultMinSize(minWidth = 28.dp)
            .semantics {
                this.contentDescription = contentDescription
                this.selected = selected
            },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
        ) {
            Text(
                text = label,
                fontFamily = JetBrainsMonoFamily,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CompactBarAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (enabled) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 38.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                },
                maxLines = 1,
            )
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
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
                fontFamily = JetBrainsMonoFamily,
                fontSize = tab.fontSizeSp.sp,
                lineHeight = (tab.fontSizeSp * 1.4f).sp,
                softWrap = tab.wordWrap,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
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
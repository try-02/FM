package com.fmanager.org.ui.browser

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmanager.org.R
import com.fmanager.org.data.BrowserCategory
import com.fmanager.org.data.BrowserFilterState
import com.fmanager.org.data.BrowserViewMode
import com.fmanager.org.data.FileItem
import com.fmanager.org.data.FileRepository
import com.fmanager.org.data.StorageKind
import com.fmanager.org.data.StorageVolumeInfo
import com.fmanager.org.data.StorageVolumeLogic
import com.fmanager.org.data.TextFileRepository
import com.fmanager.org.data.archive.ArchiveFormat
import com.fmanager.org.data.archive.ArchiveRegistry
import com.fmanager.org.ui.components.AppEmptyState
import com.fmanager.org.ui.components.AppFileRow
import com.fmanager.org.ui.components.AppIcons
import com.fmanager.org.ui.components.AppListSkeleton
import com.fmanager.org.ui.components.AppSectionLabel
import com.fmanager.org.ui.components.AppSelectMark
import com.fmanager.org.ui.components.MiddleEllipsisText
import com.fmanager.org.ui.editor.ResumeEditorSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import com.fmanager.org.ui.editor.EditorTab

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif")

private enum class BrowserSheetType { NONE, VIEW_SORT, CREATE_NEW, FILTER }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    vm: BrowserViewModel,
    editorTabs: List<EditorTab>,
    activeEditorTabIndex: Int,
    resumeSummary: ResumeEditorSummary?,
    onOpenSearch: (File) -> Unit,
    onOpenEditor: () -> Unit,
    onOpenEditorTab: (Int) -> Unit,
    onOpenFileInEditor: (File) -> Unit,
    onOpenFileInHex: (File) -> Unit,
    onOpenFileInArchive: (File, Boolean) -> Unit,
    onExtractArchive: (File, Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onRequestExit: () -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val sortMode by vm.sortMode.collectAsStateWithLifecycle()
    val viewMode by vm.viewMode.collectAsStateWithLifecycle()
    val opActive by vm.opActive.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val locale = LocalLocale.current.platformLocale
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val topAppBarState = rememberTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(state = topAppBarState)

    val prefs = remember(context) {
        (context.applicationContext as com.fmanager.org.FileManagerApp).container.prefs
    }
    val showHidden by prefs.showHidden.collectAsStateWithLifecycle()

    var activeSheet by remember { mutableStateOf(BrowserSheetType.NONE) }
    var resumeExpanded by rememberSaveable { mutableStateOf(false) }

    val primaryRoot = remember { FileRepository.storageRoot }
    val trash = remember { FileRepository.trashDir }
    val activeVolume = remember(ui.current.absolutePath, ui.volumes) {
        StorageVolumeLogic.findActiveVolume(ui.current.absolutePath, ui.volumes)
    }
    val activeRoot = remember(activeVolume, primaryRoot) {
        activeVolume?.takeIf { it.path.isNotEmpty() }?.dir ?: primaryRoot
    }
    val activeRootLabel = volumeDisplayLabel(activeVolume)
    val atTrash = ui.current.absolutePath == trash.absolutePath
    val atVolumeRoot = !atTrash && !StorageVolumeLogic.canGoUpWithinVolume(
        ui.current.absolutePath,
        activeRoot.absolutePath,
    )
    val insideTrash = remember(ui.current.absolutePath, trash.absolutePath) {
        ui.current.toPath().toAbsolutePath().normalize()
            .startsWith(trash.toPath().toAbsolutePath().normalize())
    }
    val selecting = ui.selected.isNotEmpty()

    val selectedFilesMeta = remember(ui.selected, ui.items) {
        if (ui.selected.isEmpty()) {
            Triple(null as FileItem?, false, false)
        } else {
            val selectedItems = ui.items.filter { it.path in ui.selected }
            val hasFiles = selectedItems.any { !it.isDir }
            val singleFile = if (selectedItems.size == 1 && !selectedItems[0].isDir) {
                selectedItems[0]
            } else {
                null
            }
            val canArchive = singleFile?.let { item ->
                val fmt = ArchiveFormat.detect(item.name, allowApk = true)
                fmt != null && ArchiveRegistry.engineFor(fmt) != null
            } == true
            Triple(singleFile, hasFiles, canArchive)
        }
    }
    val selectedSingleFileItem = selectedFilesMeta.first
    val hasSelectedFiles = selectedFilesMeta.second
    val canOpenSingleAsArchive = selectedFilesMeta.third

    var lastPath by rememberSaveable { mutableStateOf(ui.current.absolutePath) }
    LaunchedEffect(ui.current.absolutePath) {
        val newPath = ui.current.absolutePath
        if (lastPath != newPath) {
            lastPath = newPath
            topAppBarState.heightOffset = 0f
            topAppBarState.contentOffset = 0f
            listState.scrollToItem(0)
            gridState.scrollToItem(0)
        }
    }
    LaunchedEffect(selecting) {
        if (selecting) {
            topAppBarState.heightOffset = 0f
            resumeExpanded = false
        }
    }
    LaunchedEffect(locale) {
        vm.refreshIfLocaleChanged(locale)
    }
    LaunchedEffect(resumeSummary == null) {
        if (resumeSummary == null) resumeExpanded = false
    }
    LaunchedEffect(Unit) {
        vm.snack.collect { s ->
            val text = if (s.msg.isPlural) {
                resources.getQuantityString(s.msg.textRes, s.count, s.count)
            } else {
                resources.getString(s.msg.textRes)
            }
            val action = if (s.undo != null) resources.getString(R.string.undo) else null
            val result = snackbar.showSnackbar(
                message = text,
                actionLabel = action,
                withDismissAction = action != null,
                duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) s.undo?.invoke()
        }
    }

    BackHandler(enabled = !drawerState.isOpen && activeSheet == BrowserSheetType.NONE && (selecting || resumeExpanded || !atVolumeRoot)) {
        when {
            selecting -> vm.clearSelection()
            resumeExpanded -> resumeExpanded = false
            else -> vm.goUp()
        }
    }

    val onItemClick: (FileItem) -> Unit = { item ->
        when {
            selecting -> vm.toggleSelect(item)
            item.isDir -> vm.load(item.file)
            ArchiveRegistry.isSupportedOnTap(item.name) -> onOpenFileInArchive(item.file, false)
            TextFileRepository.isKnownTextFile(item.name) -> onOpenFileInEditor(item.file)
            else -> scope.launch { openWithSystem(context, item.file) }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            BrowserDrawerContent(
                drawerState = drawerState,
                volumes = ui.volumes,
                activeVolume = activeVolume,
                primaryRoot = primaryRoot,
                trash = trash,
                atVolumeRoot = atVolumeRoot,
                atTrash = atTrash,
                editorTabs = editorTabs,
                activeEditorTabIndex = activeEditorTabIndex,
                onOpenRoot = { vm.load(primaryRoot) },
                onOpenVolume = vm::openVolume,
                onOpenSearch = { onOpenSearch(ui.current) },
                onOpenEditorTab = onOpenEditorTab,
                onOpenTrash = { vm.load(trash) },
                onOpenSettings = onOpenSettings,
                onRequestExit = onRequestExit,
            )
        },
    ) {
        val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        val showFloatingFab = !opActive && !selecting && ui.clipboard == null && resumeSummary == null
        val hasClipboardBar = !opActive && !selecting && ui.clipboard != null
        val showBottomBar = opActive || hasClipboardBar || selecting || (!opActive && resumeSummary != null)
        val systemBottomAndHorizontalInsets = WindowInsets.navigationBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
        Scaffold(
            modifier = if (selecting) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = systemBottomAndHorizontalInsets,
            floatingActionButton = {
                if (showFloatingFab) {
                    CreateNewFab(
                        onClick = { activeSheet = BrowserSheetType.CREATE_NEW },
                    )
                }
            },
            topBar = {
                AnimatedContent(
                    targetState = selecting,
                    transitionSpec = { fadeIn(effectsSpec) togetherWith fadeOut(effectsSpec) },
                    label = "browserTopBar",
                ) { isSelecting ->
                    if (isSelecting) {
                        TopAppBar(
                            title = {
                                Text(
                                    pluralStringResource(
                                        R.plurals.selected_count,
                                        ui.selected.size,
                                        ui.selected.size,
                                    ),
                                )
                            },
                            navigationIcon = {
                                IconButton(onClick = vm::clearSelection) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.top_clear),
                                    )
                                }
                            },
                            actions = {
                                IconButton(onClick = vm::selectAll) {
                                    Icon(
                                        Icons.Filled.SelectAll,
                                        contentDescription = stringResource(R.string.top_select_all),
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                        )
                    } else {
                        TopAppBar(
                            title = {
                                Text(
                                    text = when {
                                        atVolumeRoot -> activeRootLabel
                                        atTrash -> stringResource(R.string.trash_title)
                                        else -> ui.current.name
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            navigationIcon = {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(
                                        Icons.Filled.Menu,
                                        contentDescription = stringResource(R.string.top_menu),
                                    )
                                }
                            },
                            actions = {
                                IconButton(onClick = { onOpenSearch(ui.current) }) {
                                    Icon(
                                        Icons.Filled.Search,
                                        contentDescription = stringResource(R.string.search_title),
                                    )
                                }
                                IconButton(onClick = { activeSheet = BrowserSheetType.VIEW_SORT }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Sort,
                                        contentDescription = stringResource(R.string.view_sheet_title),
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background,
                                scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                            scrollBehavior = scrollBehavior,
                        )
                    }
                }
            },
            bottomBar = {
                if (showBottomBar) {
                    val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                    val horizontalInsets = bottomInsets.only(WindowInsetsSides.Horizontal)
                    val bottomAndHorizontalInsets = systemBottomAndHorizontalInsets
                    Column {
                    if (opActive) {
                        OperationBarSlot(
                            vm = vm,
                            contentInsets = if (!hasClipboardBar && !selecting) bottomAndHorizontalInsets else horizontalInsets,
                        )
                    }
                    if (hasClipboardBar) {
                        ui.clipboard?.let { cb ->
                            ClipboardBar(
                                count = cb.files.size,
                                move = cb.move,
                                onCancel = vm::clearClipboard,
                                onPaste = vm::paste,
                                contentInsets = bottomAndHorizontalInsets,
                            )
                        }
                    } else if (selecting) {
                        SelectionBar(
                            count = ui.selected.size,
                            hasSelectedFiles = hasSelectedFiles,
                            showSingleFileActions = selectedSingleFileItem != null,
                            showOpenAsArchive = canOpenSingleAsArchive,
                            onCopy = { vm.copySelection(move = false) },
                            onMove = { vm.copySelection(move = true) },
                            onRename = {
                                ui.selected.firstOrNull()?.let { path ->
                                    vm.setDialog(DialogType.RENAME, File(path))
                                }
                            },
                            onDelete = { vm.setDialog(DialogType.DELETE) },
                            onShare = {
                                val filesToShare = ui.items
                                    .filter { it.path in ui.selected && !it.isDir }
                                    .map { it.file }
                                vm.clearSelection()
                                scope.launch { shareFilesWithSystem(context, filesToShare) }
                            },
                            onEditAsText = {
                                selectedSingleFileItem?.let { item ->
                                    vm.clearSelection()
                                    onOpenFileInEditor(item.file)
                                }
                            },
                            onOpenHex = {
                                selectedSingleFileItem?.let { item ->
                                    vm.clearSelection()
                                    onOpenFileInHex(item.file)
                                }
                            },
                            onOpenAsArchive = {
                                selectedSingleFileItem?.let { item ->
                                    vm.clearSelection()
                                    onOpenFileInArchive(item.file, true)
                                }
                            },
                            onExtractArchive = {
                                selectedSingleFileItem?.let { item ->
                                    vm.clearSelection()
                                    onExtractArchive(item.file, true)
                                }
                            },
                            onOpenWithOther = {
                                selectedSingleFileItem?.let { item ->
                                    vm.clearSelection()
                                    scope.launch { openWithSystem(context, item.file) }
                                }
                            },
                            contentInsets = bottomAndHorizontalInsets,
                        )
                    } else if (!opActive && resumeSummary != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(bottomAndHorizontalInsets)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ResumeEditorBar(
                                summary = resumeSummary,
                                expanded = resumeExpanded,
                                onToggleExpanded = { resumeExpanded = !resumeExpanded },
                                onContinueEditing = {
                                    resumeExpanded = false
                                    onOpenEditor()
                                },
                                modifier = Modifier.weight(1f),
                            )
                            CreateNewFab(onClick = { activeSheet = BrowserSheetType.CREATE_NEW })
                        }
                    }
                }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Column(
                modifier = Modifier
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .fillMaxSize(),
            ) {
                if (!atVolumeRoot) {
                    BreadcrumbChips(
                        current = ui.current,
                        root = activeRoot,
                        rootLabel = if (activeVolume == null || activeVolume.kind == StorageKind.INTERNAL) {
                            stringResource(R.string.breadcrumb_root_internal)
                        } else {
                            activeRootLabel
                        },
                        onNavigate = { vm.load(it) },
                    )
                }
                QuickFilterRow(
                    filter = ui.filter,
                    onSelectCategory = vm::toggleQuickCategory,
                    onOpenFilterSheet = { activeSheet = BrowserSheetType.FILTER },
                )
                if (ui.loading && ui.items.isNotEmpty()) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                when {
                    ui.readError -> AppEmptyState(
                        icon = AppIcons.Folder,
                        title = stringResource(R.string.read_error),
                        actionLabel = stringResource(R.string.hex_retry),
                        onAction = { vm.load() },
                    )
                    ui.loading && ui.items.isEmpty() -> AppListSkeleton()
                    !ui.loading && ui.items.isEmpty() -> {
                        if (!ui.filter.isDefault) {
                            AppEmptyState(
                                icon = Icons.Filled.FilterList,
                                title = stringResource(R.string.filter_empty_title),
                                description = stringResource(R.string.filter_empty_desc),
                                actionLabel = stringResource(R.string.filter_reset),
                                onAction = vm::resetFilter,
                            )
                        } else {
                            AppEmptyState(
                                icon = AppIcons.Folder,
                                title = stringResource(R.string.folder_empty),
                                description = stringResource(R.string.folder_empty_desc),
                                actionLabel = stringResource(R.string.action_create_new),
                                onAction = { activeSheet = BrowserSheetType.CREATE_NEW },
                            )
                        }
                    }
                    viewMode == BrowserViewMode.GRID -> BrowserItemsGrid(
                        vm = vm,
                        folders = ui.folders,
                        files = ui.files,
                        selectedPaths = ui.selected,
                        selecting = selecting,
                        gridState = gridState,
                        onItemClick = onItemClick,
                        onItemLongClick = vm::toggleSelect,
                        bottomContentPadding = if (showFloatingFab) 72.dp else 16.dp,
                    )
                    else -> BrowserItemsList(
                        vm = vm,
                        folders = ui.folders,
                        files = ui.files,
                        selectedPaths = ui.selected,
                        selecting = selecting,
                        listState = listState,
                        onItemClick = onItemClick,
                        onItemLongClick = vm::toggleSelect,
                        bottomContentPadding = if (showFloatingFab) 72.dp else 16.dp,
                    )
                }
            }
        }
    }

    when (activeSheet) {
        BrowserSheetType.VIEW_SORT -> ViewSortSheet(
            currentSort = sortMode,
            currentViewMode = viewMode,
            showHidden = showHidden,
            onSelectSort = vm::setSortMode,
            onToggleViewMode = {
                val next = if (viewMode == BrowserViewMode.LIST) {
                    BrowserViewMode.GRID
                } else {
                    BrowserViewMode.LIST
                }
                vm.setViewMode(next)
            },
            onToggleShowHidden = prefs::setShowHidden,
            onRefresh = { vm.load() },
            onDismiss = { activeSheet = BrowserSheetType.NONE },
        )
        BrowserSheetType.CREATE_NEW -> CreateNewSheet(
            folderName = if (atVolumeRoot) activeRootLabel else ui.current.name,
            onCreateFolder = { vm.setDialog(DialogType.NEW_FOLDER) },
            onCreateFile = { vm.setDialog(DialogType.NEW_FILE) },
            onDismiss = { activeSheet = BrowserSheetType.NONE },
        )
        BrowserSheetType.FILTER -> FilterSheet(
            filter = ui.filter,
            matchingCount = ui.items.size,
            onUpdateFilter = vm::updateFilter,
            onResetFilter = vm::resetFilter,
            onDismiss = { activeSheet = BrowserSheetType.NONE },
        )
        BrowserSheetType.NONE -> Unit
    }

    when (ui.dialog) {
        DialogType.DELETE -> DeleteDialog(
            count = ui.selected.size,
            allowTrash = !insideTrash,
            onTrash = { vm.deleteSelected(permanent = false) },
            onForever = { vm.deleteSelected(permanent = true) },
            onDismiss = { vm.setDialog(DialogType.NONE) },
        )
        DialogType.RENAME -> ui.dialogTarget?.let { target ->
            InputDialog(
                title = stringResource(R.string.rename_title),
                initial = target.name,
                placeholder = null,
                onConfirm = { vm.rename(target, it) },
                onDismiss = { vm.setDialog(DialogType.NONE) },
            )
        }
        DialogType.NEW_FOLDER -> InputDialog(
            title = stringResource(R.string.new_folder_title),
            initial = "",
            placeholder = null,
            onConfirm = vm::createFolder,
            onDismiss = { vm.setDialog(DialogType.NONE) },
        )
        DialogType.NEW_FILE -> InputDialog(
            title = stringResource(R.string.new_file_title),
            initial = "",
            placeholder = stringResource(R.string.new_file_hint),
            onConfirm = { name ->
                vm.createTextFile(name) { created -> onOpenFileInEditor(created) }
            },
            onDismiss = { vm.setDialog(DialogType.NONE) },
        )
        DialogType.NONE -> Unit
    }
}

@Composable
private fun BrowserDrawerContent(
    drawerState: androidx.compose.material3.DrawerState,
    volumes: List<StorageVolumeInfo>,
    activeVolume: StorageVolumeInfo?,
    primaryRoot: File,
    trash: File,
    atVolumeRoot: Boolean,
    atTrash: Boolean,
    editorTabs: List<EditorTab>,
    activeEditorTabIndex: Int,
    onOpenRoot: () -> Unit,
    onOpenVolume: (StorageVolumeInfo) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenEditorTab: (Int) -> Unit,
    onOpenTrash: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestExit: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var editorExpanded by remember { mutableStateOf(false) }
    val hasDirtyEditorTabs = remember(editorTabs) { editorTabs.any { it.isDirty } }

    LaunchedEffect(drawerState.isClosed) {
        if (drawerState.isClosed) {
            editorExpanded = false
        }
    }

    ModalDrawerSheet(
        drawerState = drawerState,
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = AppIcons.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                DrawerSectionLabel(stringResource(R.string.drawer_storage))
                if (volumes.isEmpty()) {
                    NavigationDrawerItem(
                        label = { Text(stringResource(R.string.storage_internal)) },
                        icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                        selected = atVolumeRoot && !atTrash,
                        onClick = {
                            onOpenRoot()
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                    )
                } else {
                    volumes.forEach { vol ->
                        val volLabel = volumeDisplayLabel(vol)
                        val volSub = when {
                            !vol.accessible -> stringResource(R.string.storage_inaccessible)
                            vol.totalText.isNotEmpty() ->
                                stringResource(R.string.storage_space_free, vol.freeText, vol.totalText)
                            else -> ""
                        }
                        NavigationDrawerItem(
                            label = {
                                Column {
                                    Text(
                                        text = volLabel,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (volSub.isNotEmpty()) {
                                        Text(
                                            text = volSub,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (!vol.accessible) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            },
                            icon = { Icon(volumeIcon(vol.kind), contentDescription = null) },
                            selected = !atTrash && activeVolume?.id == vol.id,
                            onClick = {
                                onOpenVolume(vol)
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                        )
                    }
                }
                DrawerSectionLabel(stringResource(R.string.drawer_tools))
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.search_title)) },
                    icon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenSearch()
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.editor_title)) },
                    icon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    badge = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (editorTabs.isNotEmpty()) {
                                Badge(
                                    containerColor = if (hasDirtyEditorTabs) {
                                        MaterialTheme.colorScheme.tertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    contentColor = if (hasDirtyEditorTabs) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                ) {
                                    Text(editorTabs.size.toString())
                                }
                            }
                            Icon(
                                imageVector = if (editorExpanded) {
                                    Icons.Filled.KeyboardArrowUp
                                } else {
                                    Icons.Filled.KeyboardArrowDown
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                    selected = editorExpanded,
                    onClick = { editorExpanded = !editorExpanded },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
                AnimatedVisibility(
                    visible = editorExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 28.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (editorTabs.isEmpty()) {
                            Text(
                                text = stringResource(R.string.editor_drawer_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        } else {
                            editorTabs.forEachIndexed { index, tab ->
                                val isActive = index == activeEditorTabIndex
                                Surface(
                                    onClick = {
                                        scope.launch { drawerState.close() }
                                        onOpenEditorTab(index)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        Color.Transparent
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 42.dp)
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (tab.isDirty) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.outline,
                                                ),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = tab.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (isActive) {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(R.string.resume_line, tab.cursorLine + 1),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.trash_title)) },
                    icon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                    selected = atTrash,
                    onClick = {
                        onOpenTrash()
                        scope.launch { drawerState.close() }
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.settings_title)) },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenSettings()
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
            }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            NavigationDrawerItem(
                label = {
                    Text(
                        text = stringResource(R.string.action_exit),
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                icon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                selected = false,
                onClick = {
                    scope.launch { drawerState.close() }
                    onRequestExit()
                },
                modifier = Modifier
                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                    .padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun BrowserItemsList(
    vm: BrowserViewModel,
    folders: List<FileItem>,
    files: List<FileItem>,
    selectedPaths: Set<String>,
    selecting: Boolean,
    listState: LazyListState,
    onItemClick: (FileItem) -> Unit,
    onItemLongClick: (FileItem) -> Unit,
    bottomContentPadding: Dp,
) {
    val folderCounts by vm.folderCounts.collectAsStateWithLifecycle()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = bottomContentPadding),
    ) {
        if (folders.isNotEmpty()) {
            item(key = "hdr_folders", contentType = "header") {
                AppSectionLabel(stringResource(R.string.section_folders))
            }
            items(
                items = folders,
                key = { it.path },
                contentType = { "dir" },
            ) { item ->
                val count = folderCounts[item.path]
                LaunchedEffect(item.path, count == null) {
                    if (count == null) vm.requestFolderCount(item.path)
                }
                val subtitle = formatFolderSubtitle(count = count, dateText = item.dateText)
                AppFileRow(
                    title = item.name,
                    subtitle = subtitle,
                    icon = AppIcons.Folder,
                    selected = item.path in selectedPaths,
                    selecting = selecting,
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                )
            }
        }
        if (files.isNotEmpty()) {
            item(key = "hdr_files", contentType = "header") {
                AppSectionLabel(stringResource(R.string.section_files))
            }
            items(
                items = files,
                key = { it.path },
                contentType = { "file" },
            ) { item ->
                AppFileRow(
                    title = item.name,
                    subtitle = "${item.dateText} • ${item.sizeText}",
                    icon = iconForBrowserItem(item),
                    selected = item.path in selectedPaths,
                    selecting = selecting,
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserItemsGrid(
    vm: BrowserViewModel,
    folders: List<FileItem>,
    files: List<FileItem>,
    selectedPaths: Set<String>,
    selecting: Boolean,
    gridState: LazyGridState,
    onItemClick: (FileItem) -> Unit,
    onItemLongClick: (FileItem) -> Unit,
    bottomContentPadding: Dp,
) {
    val folderCounts by vm.folderCounts.collectAsStateWithLifecycle()
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = bottomContentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (folders.isNotEmpty()) {
            item(
                key = "hdr_folders",
                span = { GridItemSpan(maxLineSpan) },
                contentType = "header",
            ) {
                AppSectionLabel(
                    text = stringResource(R.string.section_folders),
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            gridItems(
                items = folders,
                key = { it.path },
                contentType = { "dir" },
            ) { item ->
                val count = folderCounts[item.path]
                LaunchedEffect(item.path, count == null) {
                    if (count == null) vm.requestFolderCount(item.path)
                }
                val meta = formatGridFolderMeta(count = count, dateText = item.dateText)
                FileGridCard(
                    title = item.name,
                    subtitle = meta,
                    icon = AppIcons.Folder,
                    selected = item.path in selectedPaths,
                    selecting = selecting,
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                )
            }
        }
        if (files.isNotEmpty()) {
            item(
                key = "hdr_files",
                span = { GridItemSpan(maxLineSpan) },
                contentType = "header",
            ) {
                AppSectionLabel(
                    text = stringResource(R.string.section_files),
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            gridItems(
                items = files,
                key = { it.path },
                contentType = { "file" },
            ) { item ->
                FileGridCard(
                    title = item.name,
                    subtitle = item.sizeText,
                    icon = iconForBrowserItem(item),
                    selected = item.path in selectedPaths,
                    selecting = selecting,
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shape = MaterialTheme.shapes.largeIncreased
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val border = if (selected) {
        null
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (selecting) Modifier.semantics { this.selected = selected }
                else Modifier
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = shape,
        color = bg,
        border = border,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (selecting) {
                AppSelectMark(
                    selected = selected,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(32.dp),
                )
                MiddleEllipsisText(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CreateNewFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SmallFloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
        Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = stringResource(R.string.action_create_new),
            modifier = Modifier.size(FloatingActionButtonDefaults.MediumIconSize),
        )
    }
}

@Composable
private fun QuickFilterRow(
    filter: BrowserFilterState,
    onSelectCategory: (BrowserCategory?) -> Unit,
    onOpenFilterSheet: () -> Unit,
) {
    val activeCount = filter.activeFilterCount
    val quickChips = remember {
        listOf(
            null to R.string.filter_all,
            BrowserCategory.DOC to R.string.filter_doc,
            BrowserCategory.CODE to R.string.filter_code,
            BrowserCategory.MEDIA to R.string.filter_media,
            BrowserCategory.APP to R.string.filter_apk,
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        quickChips.forEach { (cat, labelRes) ->
            val selected = if (cat == null) filter.isDefault else cat in filter.categories
            FilterChip(
                selected = selected,
                onClick = { onSelectCategory(cat) },
                shape = RoundedCornerShape(50),
                label = { Text(stringResource(labelRes), maxLines = 1) },
            )
        }
        FilterChip(
            selected = activeCount > 0,
            onClick = onOpenFilterSheet,
            shape = RoundedCornerShape(50),
            label = {
                if (activeCount > 0) {
                    BadgedBox(
                        badge = {
                            Badge(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ) {
                                Text(activeCount.toString())
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FilterList,
                            contentDescription = stringResource(R.string.filter_sheet_title),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.Filled.FilterList,
                        contentDescription = stringResource(R.string.filter_sheet_title),
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        )
    }
}

@Composable
private fun BreadcrumbChips(
    current: File,
    root: File,
    rootLabel: String,
    onNavigate: (File) -> Unit,
) {
    val segments = remember(current.absolutePath, root.absolutePath, rootLabel) {
        val relative = if (current.absolutePath.startsWith(root.absolutePath)) {
            current.absolutePath.removePrefix(root.absolutePath)
                .split('/').filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        buildList(relative.size + 1) {
            add(root to rootLabel)
            var acc = root
            relative.forEach { seg ->
                acc = File(acc, seg)
                add(acc to seg)
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        segments.forEachIndexed { i, (file, label) ->
            if (i > 0) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier
                        .size(16.dp)
                        .semantics { hideFromAccessibility() },
                )
            }
            val isLast = i == segments.lastIndex
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isLast) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = if (isLast) {
                    null
                } else {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                },
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(enabled = !isLast) { onNavigate(file) },
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isLast) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun formatFolderSubtitle(count: Int?, dateText: String): String = when {
    count == null || count < 0 -> dateText
    count > FileRepository.FOLDER_COUNT_CAP ->
        "${stringResource(R.string.folder_item_count_capped)} • $dateText"
    else -> "${pluralStringResource(R.plurals.folder_item_count, count, count)} • $dateText"
}

@Composable
private fun formatGridFolderMeta(count: Int?, dateText: String): String = when {
    count == null || count < 0 -> dateText
    count > FileRepository.FOLDER_COUNT_CAP -> stringResource(R.string.folder_item_count_capped)
    else -> pluralStringResource(R.plurals.folder_item_count, count, count)
}

@Composable
private fun volumeDisplayLabel(volume: StorageVolumeInfo?): String = when {
    volume == null || volume.kind == StorageKind.INTERNAL -> stringResource(R.string.storage_internal)
    volume.label.isNotBlank() -> volume.label
    volume.kind == StorageKind.USB -> stringResource(R.string.storage_usb)
    else -> stringResource(R.string.storage_sd_card)
}

private fun volumeIcon(kind: StorageKind): ImageVector = when (kind) {
    StorageKind.INTERNAL -> Icons.Filled.Home
    StorageKind.SD_CARD -> Icons.Filled.SdStorage
    StorageKind.USB -> Icons.Filled.Usb
}

@Composable
private fun OperationBarSlot(vm: BrowserViewModel, contentInsets: WindowInsets) {
    val op by vm.op.collectAsStateWithLifecycle()
    op?.let { progress ->
        OperationBar(progress, onCancel = vm::cancelOperation, contentInsets = contentInsets)
    }
}

@Composable
private fun DrawerSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(start = 28.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun OperationBar(op: OpProgress, onCancel: () -> Unit, contentInsets: WindowInsets) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 2.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(contentInsets)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(op.title),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
            }
            LinearProgressIndicator(
                progress = { if (op.total == 0L) 0f else (op.done.toFloat() / op.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ClipboardBar(
    count: Int,
    move: Boolean,
    onCancel: () -> Unit,
    onPaste: () -> Unit,
    contentInsets: WindowInsets,
) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(contentInsets)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = pluralStringResource(
                    if (move) R.plurals.clip_move else R.plurals.clip_copy,
                    count,
                    count,
                ),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
            TextButton(onClick = onPaste) { Text(stringResource(R.string.action_paste)) }
        }
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    hasSelectedFiles: Boolean,
    showSingleFileActions: Boolean,
    showOpenAsArchive: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    onEditAsText: () -> Unit,
    onOpenHex: () -> Unit,
    onOpenAsArchive: () -> Unit,
    onExtractArchive: () -> Unit,
    onOpenWithOther: () -> Unit,
    contentInsets: WindowInsets,
) {
    var moreExpanded by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(contentInsets)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SelectionActionButton(
                    icon = Icons.Filled.ContentCopy,
                    label = stringResource(R.string.action_copy),
                    onClick = onCopy,
                    modifier = Modifier.weight(1f),
                )
                SelectionActionButton(
                    icon = Icons.AutoMirrored.Filled.DriveFileMove,
                    label = stringResource(R.string.action_move),
                    onClick = onMove,
                    modifier = Modifier.weight(1f),
                )
                SelectionActionButton(
                    icon = Icons.Filled.Edit,
                    label = stringResource(R.string.action_rename),
                    enabled = count == 1,
                    onClick = onRename,
                    modifier = Modifier.weight(1f),
                )
                SelectionActionButton(
                    icon = Icons.Filled.Delete,
                    label = stringResource(R.string.action_delete),
                    tint = MaterialTheme.colorScheme.error,
                    onClick = onDelete,
                    modifier = Modifier.weight(1f),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    SelectionActionButton(
                        icon = Icons.Filled.MoreVert,
                        label = stringResource(R.string.action_more),
                        enabled = hasSelectedFiles,
                        onClick = { moreExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DropdownMenu(
                        expanded = moreExpanded,
                        onDismissRequest = { moreExpanded = false },
                    ) {
                        if (hasSelectedFiles) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_share)) },
                                leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                onClick = {
                                    moreExpanded = false
                                    onShare()
                                },
                            )
                        }
                        if (showSingleFileActions) {
                            if (showOpenAsArchive) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_open_archive)) },
                                    leadingIcon = { Icon(AppIcons.FileArchive, contentDescription = null) },
                                    onClick = {
                                        moreExpanded = false
                                        onOpenAsArchive()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.archive_extract_selected)) },
                                    leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                    onClick = {
                                        moreExpanded = false
                                        onExtractArchive()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_edit_as_text)) },
                                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                onClick = {
                                    moreExpanded = false
                                    onEditAsText()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_open_hex)) },
                                leadingIcon = { Icon(Icons.Filled.Code, contentDescription = null) },
                                onClick = {
                                    moreExpanded = false
                                    onOpenHex()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_open_with)) },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                                },
                                onClick = {
                                    moreExpanded = false
                                    onOpenWithOther()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val activeTint = if (enabled) tint else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = activeTint,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = activeTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DeleteDialog(
    count: Int,
    allowTrash: Boolean,
    onTrash: () -> Unit,
    onForever: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.delete_title, count, count)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.delete_text))
                Spacer(Modifier.height(4.dp))
                if (allowTrash) {
                    TextButton(
                        onClick = { onDismiss(); onTrash() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.delete_trash),
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start,
                        )
                    }
                }
                TextButton(
                    onClick = { onDismiss(); onForever() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.delete_forever),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun InputDialog(
    title: String,
    initial: String,
    placeholder: String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberTextFieldState(initialText = initial)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                state = state,
                label = { Text(stringResource(R.string.input_name)) },
                placeholder = placeholder?.let { p -> { Text(p) } },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = {
                    val value = state.text.toString()
                    if (value.isNotBlank()) onConfirm(value)
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(state.text.toString()) },
                enabled = state.text.isNotBlank(),
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private fun iconForBrowserItem(item: FileItem): ImageVector = when {
    item.isDir -> AppIcons.Folder
    ArchiveFormat.detect(item.name, allowApk = false) != null -> AppIcons.FileArchive
    FileRepository.extensionLower(item.name) in IMAGE_EXTENSIONS -> AppIcons.FileImage
    else -> AppIcons.File
}

private suspend fun openWithSystem(context: Context, file: File) {
    try {
        val appContext = context.applicationContext
        val (uri, mime) = withContext(Dispatchers.IO) {
            val resolvedUri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                file,
            )
            val resolvedMime = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT)) ?: "*/*"
            resolvedUri to resolvedMime
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, null))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.open_error, Toast.LENGTH_SHORT).show()
    } catch (_: IllegalArgumentException) {
        Toast.makeText(context, R.string.open_error, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.open_error, Toast.LENGTH_SHORT).show()
    }
}
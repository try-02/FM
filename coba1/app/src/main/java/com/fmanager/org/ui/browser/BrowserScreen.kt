package com.fmanager.org.ui.browser

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmanager.org.R
import com.fmanager.org.data.FileItem
import com.fmanager.org.data.FileRepository
import com.fmanager.org.data.StorageKind
import com.fmanager.org.data.StorageVolumeInfo
import com.fmanager.org.data.StorageVolumeLogic
import com.fmanager.org.data.TextFileRepository
import com.fmanager.org.data.archive.ArchiveFormat
import com.fmanager.org.data.archive.ArchiveRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(
    vm: BrowserViewModel,
    openEditorTabCount: Int,
    onOpenSearch: (File) -> Unit,
    onOpenEditor: () -> Unit,
    onOpenFileInEditor: (File) -> Unit,
    onOpenFileInHex: (File) -> Unit,
    onOpenFileInArchive: (File, Boolean) -> Unit,
    onExtractArchive: (File, Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val opActive by vm.opActive.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val locale = LocalLocale.current.platformLocale
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val listState = rememberLazyListState()
    // Material 3 1.5.0: enterAlwaysScrollBehavior menerima ScrollableState.
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(scrollableState = listState)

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
    val selectedSingleFileItem = remember(ui.selected, ui.items) {
        if (ui.selected.size == 1) {
            val selectedPath = ui.selected.first()
            ui.items.firstOrNull { it.path == selectedPath }?.takeIf { !it.isDir }
        } else {
            null
        }
    }
    val canOpenSingleAsArchive = remember(selectedSingleFileItem) {
        selectedSingleFileItem?.let { item ->
            val fmt = ArchiveFormat.detect(item.name, allowApk = true)
            fmt != null && ArchiveRegistry.engineFor(fmt) != null
        } == true
    }

    var lastPath by rememberSaveable { mutableStateOf(ui.current.absolutePath) }
    LaunchedEffect(ui.current.absolutePath) {
        val newPath = ui.current.absolutePath
        if (lastPath != newPath) {
            lastPath = newPath
            scrollBehavior.state.heightOffset = 0f
            scrollBehavior.state.contentOffset = 0f
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(selecting) {
        if (selecting) {
            scrollBehavior.state.heightOffset = 0f
        }
    }

    LaunchedEffect(locale) {
        vm.refreshIfLocaleChanged(locale)
    }

    // Pesan dari ViewModel. Tombol Undo menjalankan aksi pemulihan (otomatis hilang setelah 10 detik).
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

    // Tombol Back: tutup drawer, lalu batalkan pilihan, lalu naik folder di dalam volume aktif.
    BackHandler(enabled = drawerState.isOpen || selecting || !atVolumeRoot) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            selecting -> vm.clearSelection()
            else -> vm.goUp()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 20.dp),
                )
                SectionLabel(stringResource(R.string.drawer_storage))
                if (ui.volumes.isEmpty()) {
                    NavigationDrawerItem(
                        label = { Text(stringResource(R.string.storage_internal)) },
                        icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                        selected = atVolumeRoot && !atTrash,
                        onClick = {
                            vm.load(primaryRoot)
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                    )
                } else {
                    ui.volumes.forEach { vol ->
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
                                vm.openVolume(vol)
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                        )
                    }
                }
                SectionLabel(stringResource(R.string.drawer_tools))
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.search_title)) },
                    icon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenSearch(ui.current)
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.editor_title)) },
                    icon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    badge = {
                        if (openEditorTabCount > 0) {
                            Text(openEditorTabCount.toString())
                        }
                    },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onOpenEditor()
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.trash_title)) },
                    icon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                    selected = atTrash,
                    onClick = {
                        vm.load(trash)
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
        },
    ) {
        Scaffold(
            modifier = if (selecting) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            topBar = {
                if (selecting) {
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
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.top_clear))
                            }
                        },
                        actions = {
                            IconButton(onClick = vm::selectAll) {
                                Icon(Icons.Filled.SelectAll, contentDescription = stringResource(R.string.top_select_all))
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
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
                                Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.top_menu))
                            }
                        },
                        actions = {
                            IconButton(onClick = { onOpenSearch(ui.current) }) {
                                Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search_title))
                            }
                            IconButton(onClick = { vm.load() }) {
                                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.top_refresh))
                            }
                        },
                        scrollBehavior = scrollBehavior,
                    )
                }
            },
            bottomBar = {
                val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                val horizontalInsets = bottomInsets.only(WindowInsetsSides.Horizontal)
                val bottomAndHorizontalInsets =
                    bottomInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                val hasClipboardBar = !opActive && !selecting && ui.clipboard != null
                if (opActive || hasClipboardBar || selecting) {
                    Column {
                        OperationBarSlot(
                            vm = vm,
                            contentInsets = if (!hasClipboardBar && !selecting) bottomAndHorizontalInsets else horizontalInsets,
                        )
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
                        }
                        if (selecting) {
                            SelectionBar(
                                count = ui.selected.size,
                                showFileMoreActions = selectedSingleFileItem != null,
                                showOpenAsArchive = canOpenSingleAsArchive,
                                onCopy = { vm.copySelection(move = false) },
                                onMove = { vm.copySelection(move = true) },
                                onRename = {
                                    vm.setDialog(DialogType.RENAME, File(ui.selected.first()))
                                },
                                onDelete = { vm.setDialog(DialogType.DELETE) },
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
                        }
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                if (!selecting && !opActive && ui.clipboard == null) {
                    FloatingActionButton(onClick = { vm.setDialog(DialogType.NEW_FOLDER) }) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.action_new_folder))
                    }
                }
            },
        ) { padding ->
            Column(modifier = Modifier.padding(padding).fillMaxSize()) {
                Breadcrumb(
                    current = ui.current,
                    root = activeRoot,
                    rootLabel = activeRootLabel,
                    onNavigate = { vm.load(it) },
                )
                if (ui.loading && ui.items.isNotEmpty()) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                when {
                    ui.readError -> CenteredMessage(stringResource(R.string.read_error))
                    ui.loading && ui.items.isEmpty() -> CenteredLoading()
                    !ui.loading && ui.items.isEmpty() -> CenteredMessage(stringResource(R.string.folder_empty))
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 88.dp),
                    ) {
                        items(
                            items = ui.items,
                            key = { it.path },
                            contentType = { it.isDir },
                        ) { item ->
                            FileRow(
                                item = item,
                                selected = item.path in ui.selected,
                                selecting = selecting,
                                onClick = {
                                    when {
                                        selecting -> vm.toggleSelect(item)
                                        item.isDir -> vm.load(item.file)
                                        ArchiveRegistry.isSupportedOnTap(item.name) ->
                                            onOpenFileInArchive(item.file, false)
                                        TextFileRepository.isKnownTextFile(item.name) ->
                                            onOpenFileInEditor(item.file)
                                        else -> scope.launch { openWithSystem(context, item.file) }
                                    }
                                },
                                onLongClick = { vm.toggleSelect(item) },
                            )
                        }
                    }
                }
            }
        }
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
                onConfirm = { vm.rename(target, it) },
                onDismiss = { vm.setDialog(DialogType.NONE) },
            )
        }
        DialogType.NEW_FOLDER -> InputDialog(
            title = stringResource(R.string.new_folder_title),
            initial = "",
            onConfirm = vm::createFolder,
            onDismiss = { vm.setDialog(DialogType.NONE) },
        )
        DialogType.NONE -> Unit
    }
}

// ---------- Komponen kecil ----------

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
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 28.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Breadcrumb(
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
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        segments.forEachIndexed { i, (file, label) ->
            if (i > 0) {
                Text(
                    text = "›",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { hideFromAccessibility() },
                )
            }
            val isLast = i == segments.lastIndex
            if (isLast) {
                Text(
                    text = label,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            } else {
                TextButton(onClick = { onNavigate(file) }) {
                    Text(
                        text = label,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    item: FileItem,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val rowBg = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .then(
                if (selecting) Modifier.semantics { this.selected = selected }
                else Modifier
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        supportingContent = {
            Text(
                text = if (item.isDir) item.dateText
                else "${item.sizeText} • ${item.dateText}",
                style = MaterialTheme.typography.bodySmall,
            )
        },
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = iconFor(item),
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingContent = { if (selecting) SelectMark(selected) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SelectMark(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .then(
                if (selected) Modifier
                else Modifier.border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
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
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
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
                modifier = Modifier.weight(1f).padding(start = 4.dp),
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
    showFileMoreActions: Boolean,
    showOpenAsArchive: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onEditAsText: () -> Unit,
    onOpenHex: () -> Unit,
    onOpenAsArchive: () -> Unit,
    onExtractArchive: () -> Unit,
    onOpenWithOther: () -> Unit,
    contentInsets: WindowInsets,
) {
    var moreExpanded by remember { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(contentInsets)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            ActionButton(Icons.Filled.ContentCopy, stringResource(R.string.action_copy), onCopy)
            ActionButton(Icons.Filled.Folder, stringResource(R.string.action_move), onMove)
            if (count == 1) {
                ActionButton(Icons.Filled.Edit, stringResource(R.string.action_rename), onRename)
            }
            ActionButton(
                icon = Icons.Filled.Delete,
                label = stringResource(R.string.action_delete),
                onClick = onDelete,
                tint = MaterialTheme.colorScheme.error,
            )
            if (showFileMoreActions) {
                Box {
                    ActionButton(
                        icon = Icons.Filled.MoreVert,
                        label = stringResource(R.string.action_more),
                        onClick = { moreExpanded = true },
                    )
                    DropdownMenu(
                        expanded = moreExpanded,
                        onDismissRequest = { moreExpanded = false },
                    ) {
                        if (showOpenAsArchive) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_open_archive)) },
                                leadingIcon = { Icon(Icons.Filled.FolderZip, contentDescription = null) },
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

@Composable
private fun ActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    TextButton(onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = tint)
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by rememberSaveable(title, initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(stringResource(R.string.input_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun CenteredLoading() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

private fun iconFor(item: FileItem): ImageVector = when {
    item.isDir -> Icons.Filled.Folder
    ArchiveFormat.detect(item.name, allowApk = false) != null -> Icons.Filled.FolderZip
    item.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in IMAGE_EXTENSIONS -> Icons.Filled.Image
    else -> Icons.AutoMirrored.Filled.InsertDriveFile
}

/** Membuka file dengan app lain lewat FileProvider. Resolusi URI & MIME dijalankan di thread IO. */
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
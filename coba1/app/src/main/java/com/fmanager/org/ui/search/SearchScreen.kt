package com.fmanager.org.ui.search

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmanager.org.R
import com.fmanager.org.data.FileRepository
import com.fmanager.org.data.FileSearchRepository
import com.fmanager.org.data.NameMatchMode
import com.fmanager.org.data.SearchResultItem
import com.fmanager.org.data.SearchTypeFilter
import com.fmanager.org.data.TextFileRepository
import com.fmanager.org.data.archive.ArchiveFormat
import com.fmanager.org.data.archive.ArchiveRegistry
import com.fmanager.org.ui.components.AppDimens
import com.fmanager.org.ui.components.AppEmptyState
import com.fmanager.org.ui.components.AppIcons
import com.fmanager.org.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val SEARCH_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif")

@Composable
fun SearchScreen(
    vm: SearchViewModel,
    onOpenFolder: (File) -> Unit,
    onOpenFileInEditor: (File) -> Unit,
    onOpenFileInHex: (File) -> Unit,
    onOpenFileInArchive: (File, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val locale = LocalLocale.current.platformLocale
    val scope = rememberCoroutineScope()

    val nameState = rememberTextFieldState(initialText = ui.nameQuery)
    val contentState = rememberTextFieldState(initialText = ui.contentQuery)
    val minKbState = rememberTextFieldState(initialText = ui.minSizeKbInput)
    val maxKbState = rememberTextFieldState(initialText = ui.maxSizeKbInput)

    val latestName by rememberUpdatedState(ui.nameQuery)
    val latestContent by rememberUpdatedState(ui.contentQuery)
    val latestMin by rememberUpdatedState(ui.minSizeKbInput)
    val latestMax by rememberUpdatedState(ui.maxSizeKbInput)

    LaunchedEffect(Unit) {
        snapshotFlow { nameState.text.toString() }
            .distinctUntilChanged()
            .collect { q -> if (q != latestName) vm.updateNameQuery(q) }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { contentState.text.toString() }
            .distinctUntilChanged()
            .collect { q -> if (q != latestContent) vm.updateContentQuery(q) }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { minKbState.text.toString() }
            .distinctUntilChanged()
            .collect { v -> if (v != latestMin) vm.updateMinSizeKb(v) }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { maxKbState.text.toString() }
            .distinctUntilChanged()
            .collect { v -> if (v != latestMax) vm.updateMaxSizeKb(v) }
    }

    val runSearch = {
        focusManager.clearFocus()
        vm.startSearch(locale)
    }

    BackHandler {
        if (ui.searching) {
            vm.stopSearch()
        } else {
            onBack()
        }
    }

    val topInsets = WindowInsets.statusBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val bottomInsets = WindowInsets.navigationBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(topInsets),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                        BasicTextField(
                            state = nameState,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            lineLimits = TextFieldLineLimits.SingleLine,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            onKeyboardAction = { runSearch() },
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            decorator = { innerTextField ->
                                Box(
                                    contentAlignment = Alignment.CenterStart,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                ) {
                                    if (nameState.text.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.search_name_hint),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    innerTextField()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (nameState.text.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    nameState.clearText()
                                    vm.updateNameQuery("")
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.search_clear_query),
                                )
                            }
                        }
                        if (ui.searching) {
                            IconButton(onClick = vm::stopSearch) {
                                Icon(
                                    imageVector = Icons.Filled.Stop,
                                    contentDescription = stringResource(R.string.search_stop),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            IconButton(onClick = runSearch) {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = stringResource(R.string.search_start),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val atRootScope = ui.scopeDir.absolutePath == FileRepository.storageRoot.absolutePath
                        if (!atRootScope) {
                            FilterChip(
                                selected = !ui.useInternalRoot,
                                onClick = { vm.setUseInternalRoot(false) },
                                shape = RoundedCornerShape(50),
                                label = { Text(stringResource(R.string.search_scope_current)) },
                            )
                        }
                        FilterChip(
                            selected = atRootScope || ui.useInternalRoot,
                            onClick = { vm.setUseInternalRoot(true) },
                            shape = RoundedCornerShape(50),
                            label = { Text(stringResource(R.string.search_scope_internal)) },
                        )
                        FilterChip(
                            selected = ui.filtersExpanded || ui.hasActiveExtraFilters,
                            onClick = vm::toggleFiltersExpanded,
                            shape = RoundedCornerShape(50),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.FilterList,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(stringResource(R.string.search_filters)) },
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .padding(padding)
                .imePadding()
                .fillMaxSize(),
        ) {
            val filterAreaMaxHeight = (maxHeight - 80.dp)
                .coerceIn(48.dp, 380.dp)
                .coerceAtMost(maxHeight * 0.55f)

            Column(modifier = Modifier.fillMaxSize()) {
                if (ui.filtersExpanded) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = filterAreaMaxHeight)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                state = contentState,
                                placeholder = { Text(stringResource(R.string.search_content_hint)) },
                                lineLimits = TextFieldLineLimits.SingleLine,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                onKeyboardAction = { runSearch() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilterChip(
                                    selected = ui.nameMode == NameMatchMode.CONTAINS,
                                    onClick = { vm.setNameMode(NameMatchMode.CONTAINS) },
                                    shape = RoundedCornerShape(50),
                                    label = { Text(stringResource(R.string.search_mode_contains)) },
                                )
                                FilterChip(
                                    selected = ui.nameMode == NameMatchMode.GLOB,
                                    onClick = { vm.setNameMode(NameMatchMode.GLOB) },
                                    shape = RoundedCornerShape(50),
                                    label = { Text(stringResource(R.string.search_mode_glob)) },
                                )
                                FilterChip(
                                    selected = ui.nameMode == NameMatchMode.REGEX,
                                    onClick = { vm.setNameMode(NameMatchMode.REGEX) },
                                    shape = RoundedCornerShape(50),
                                    label = { Text(stringResource(R.string.search_mode_regex)) },
                                )
                                FilterChip(
                                    selected = ui.caseSensitive,
                                    onClick = vm::toggleCaseSensitive,
                                    shape = RoundedCornerShape(50),
                                    label = { Text(stringResource(R.string.search_case_sensitive)) },
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilterChip(
                                    selected = ui.typeFilter == SearchTypeFilter.ALL,
                                    onClick = { vm.setTypeFilter(SearchTypeFilter.ALL) },
                                    shape = RoundedCornerShape(50),
                                    label = { Text(stringResource(R.string.search_type_all)) },
                                )
                                FilterChip(
                                    selected = ui.typeFilter == SearchTypeFilter.FILES_ONLY,
                                    onClick = { vm.setTypeFilter(SearchTypeFilter.FILES_ONLY) },
                                    shape = RoundedCornerShape(50),
                                    label = { Text(stringResource(R.string.search_type_files)) },
                                )
                                FilterChip(
                                    selected = ui.typeFilter == SearchTypeFilter.DIRS_ONLY,
                                    onClick = { vm.setTypeFilter(SearchTypeFilter.DIRS_ONLY) },
                                    shape = RoundedCornerShape(50),
                                    label = { Text(stringResource(R.string.search_type_dirs)) },
                                )
                                FilterChip(
                                    selected = ui.includeHidden,
                                    onClick = vm::toggleIncludeHidden,
                                    shape = RoundedCornerShape(50),
                                    label = { Text(stringResource(R.string.search_include_hidden)) },
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    state = minKbState,
                                    label = { Text(stringResource(R.string.search_min_size_kb)) },
                                    lineLimits = TextFieldLineLimits.SingleLine,
                                    isError = ui.invalidSize,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Next,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    state = maxKbState,
                                    label = { Text(stringResource(R.string.search_max_size_kb)) },
                                    lineLimits = TextFieldLineLimits.SingleLine,
                                    isError = ui.invalidSize,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Search,
                                    ),
                                    onKeyboardAction = { runSearch() },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            TextButton(
                                onClick = {
                                    contentState.clearText()
                                    minKbState.clearText()
                                    maxKbState.clearText()
                                    vm.clearFilters()
                                },
                            ) {
                                Text(stringResource(R.string.search_clear_filters))
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }

                if (ui.searching) {
                    SearchProgressSlot(vm = vm, onStop = vm::stopSearch)
                } else if (ui.hasSearched && !ui.invalidRegex && !ui.invalidSize) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.search_result_count,
                                ui.resultCount,
                                ui.resultCount,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (ui.capped) {
                            Text(
                                text = pluralStringResource(
                                    R.plurals.search_result_capped,
                                    FileSearchRepository.MAX_RESULTS,
                                    FileSearchRepository.MAX_RESULTS,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                when {
                    ui.invalidRegex -> AppEmptyState(
                        icon = Icons.Filled.Search,
                        title = stringResource(R.string.search_invalid_regex),
                    )
                    ui.invalidSize -> AppEmptyState(
                        icon = Icons.Filled.FilterList,
                        title = stringResource(R.string.search_invalid_size),
                    )
                    !ui.hasSearched -> AppEmptyState(
                        icon = Icons.Filled.Search,
                        title = stringResource(R.string.search_title),
                        description = stringResource(R.string.search_idle),
                    )
                    !ui.searching && ui.resultCount == 0 -> AppEmptyState(
                        icon = Icons.Filled.Search,
                        title = stringResource(R.string.search_empty),
                    )
                    else -> SearchResultsList(
                        vm = vm,
                        bottomInsets = bottomInsets,
                        onOpenFolder = onOpenFolder,
                        onOpenFileInEditor = onOpenFileInEditor,
                        onOpenFileInHex = onOpenFileInHex,
                        onOpenFileInArchive = onOpenFileInArchive,
                        onOpenExternal = { file ->
                            scope.launch { openSearchItemWithSystem(context, file) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchProgressSlot(
    vm: SearchViewModel,
    onStop: () -> Unit,
) {
    val progress by vm.progress.collectAsStateWithLifecycle()
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = pluralStringResource(
                    R.plurals.search_scanning,
                    progress.scannedCount,
                    progress.scannedCount,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (progress.currentDirLabel.isNotEmpty()) {
                Text(
                    text = progress.currentDirLabel,
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        TextButton(onClick = onStop) {
            Text(stringResource(R.string.search_stop))
        }
    }
}

@Composable
private fun SearchResultsList(
    vm: SearchViewModel,
    bottomInsets: WindowInsets,
    onOpenFolder: (File) -> Unit,
    onOpenFileInEditor: (File) -> Unit,
    onOpenFileInHex: (File) -> Unit,
    onOpenFileInArchive: (File, Boolean) -> Unit,
    onOpenExternal: (File) -> Unit,
) {
    val results by vm.results.collectAsStateWithLifecycle()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(bottomInsets),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
    ) {
        items(
            items = results,
            key = { it.path },
            contentType = { it.isDir },
        ) { item ->
            SearchResultRow(
                item = item,
                onClick = {
                    when {
                        item.isDir -> onOpenFolder(item.file)
                        ArchiveRegistry.isSupportedOnTap(item.name) ->
                            onOpenFileInArchive(item.file, false)
                        TextFileRepository.isKnownTextFile(item.name) ->
                            onOpenFileInEditor(item.file)
                        else -> onOpenExternal(item.file)
                    }
                },
                onShowInFolder = {
                    val targetDir = if (item.isDir) item.file else item.file.parentFile
                    if (targetDir != null) onOpenFolder(targetDir)
                },
                onEditText = { onOpenFileInEditor(item.file) },
                onOpenHex = { onOpenFileInHex(item.file) },
                onOpenArchive = { onOpenFileInArchive(item.file, true) },
                onOpenExternal = { onOpenExternal(item.file) },
            )
        }
    }
}

@Composable
private fun SearchResultRow(
    item: SearchResultItem,
    onClick: () -> Unit,
    onShowInFolder: () -> Unit,
    onEditText: () -> Unit,
    onOpenHex: () -> Unit,
    onOpenArchive: () -> Unit,
    onOpenExternal: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val canOpenArchive = remember(item.name) {
        val fmt = ArchiveFormat.detect(item.name, allowApk = true)
        fmt != null && ArchiveRegistry.engineFor(fmt) != null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AppDimens.RowOuterInset)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .heightIn(min = AppDimens.RowMinHeight)
            .padding(start = AppDimens.RowInnerPadding, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.width(AppDimens.RowIconSlotWidth),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = searchIconFor(item),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(AppDimens.RowIconSize),
            )
        }
        Spacer(Modifier.width(AppDimens.RowGap))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.relativePath,
                fontFamily = JetBrainsMonoFamily,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = if (item.isDir) item.dateText else "${item.sizeText} • ${item.dateText}"
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!item.snippet.isNullOrEmpty()) {
                Text(
                    text = item.snippet,
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.action_more),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.search_show_in_folder)) },
                    leadingIcon = { Icon(AppIcons.Folder, contentDescription = null) },
                    onClick = { menuOpen = false; onShowInFolder() },
                )
                if (!item.isDir) {
                    if (canOpenArchive) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_open_archive)) },
                            leadingIcon = { Icon(AppIcons.FileArchive, contentDescription = null) },
                            onClick = { menuOpen = false; onOpenArchive() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_edit_as_text)) },
                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                        onClick = { menuOpen = false; onEditText() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_open_hex)) },
                        leadingIcon = { Icon(Icons.Filled.Code, contentDescription = null) },
                        onClick = { menuOpen = false; onOpenHex() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_open_with)) },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                        },
                        onClick = { menuOpen = false; onOpenExternal() },
                    )
                }
            }
        }
    }
}

private fun searchIconFor(item: SearchResultItem): ImageVector = when {
    item.isDir -> AppIcons.Folder
    ArchiveFormat.detect(item.name, allowApk = false) != null -> AppIcons.FileArchive
    FileRepository.extensionLower(item.name) in SEARCH_IMAGE_EXTS -> AppIcons.FileImage
    else -> AppIcons.File
}

private suspend fun openSearchItemWithSystem(context: Context, file: File) {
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
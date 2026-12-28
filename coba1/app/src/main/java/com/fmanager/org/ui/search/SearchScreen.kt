package com.fmanager.org.ui.search
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
private val SEARCH_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "gif", "webp")
@OptIn(ExperimentalMaterial3Api::class)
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
    val bottomInsets = WindowInsets.navigationBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.search_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = vm::toggleFiltersExpanded) {
                        Icon(
                            imageVector = Icons.Filled.FilterList,
                            contentDescription = stringResource(R.string.search_filters),
                            tint = if (ui.filtersExpanded || ui.hasActiveExtraFilters) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            val filterAreaMaxHeight = (maxHeight - 80.dp)
                .coerceIn(48.dp, 420.dp)
                .coerceAtMost(maxHeight * 0.6f)
            Column(modifier = Modifier.fillMaxSize()) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = ui.nameQuery,
                                onValueChange = vm::updateNameQuery,
                                placeholder = { Text(stringResource(R.string.search_name_hint)) },
                                singleLine = true,
                                isError = ui.invalidRegex,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            if (ui.searching) {
                                FilledTonalIconButton(
                                    onClick = vm::stopSearch,
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Stop,
                                        contentDescription = stringResource(R.string.search_stop),
                                    )
                                }
                            } else {
                                Button(
                                    onClick = runSearch,
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier.height(48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = stringResource(R.string.search_start),
                                    )
                                }
                            }
                        }
                        val scopeChipsContent = @Composable {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val atRootScope = ui.scopeDir.absolutePath == FileRepository.storageRoot.absolutePath
                                if (!atRootScope) {
                                    FilterChip(
                                        selected = !ui.useInternalRoot,
                                        onClick = { vm.setUseInternalRoot(false) },
                                        label = { Text(stringResource(R.string.search_scope_current)) },
                                    )
                                }
                                FilterChip(
                                    selected = atRootScope || ui.useInternalRoot,
                                    onClick = { vm.setUseInternalRoot(true) },
                                    label = { Text(stringResource(R.string.search_scope_internal)) },
                                )
                                FilterChip(
                                    selected = ui.filtersExpanded || ui.hasActiveExtraFilters,
                                    onClick = vm::toggleFiltersExpanded,
                                    label = { Text(stringResource(R.string.search_filters)) },
                                )
                            }
                        }
                        if (ui.filtersExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = filterAreaMaxHeight)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                scopeChipsContent()
                                SearchFilterPanel(
                                    ui = ui,
                                    onContentQueryChange = vm::updateContentQuery,
                                    onNameModeChange = vm::setNameMode,
                                    onToggleCase = vm::toggleCaseSensitive,
                                    onTypeChange = vm::setTypeFilter,
                                    onToggleHidden = vm::toggleIncludeHidden,
                                    onMinSizeChange = vm::updateMinSizeKb,
                                    onMaxSizeChange = vm::updateMaxSizeKb,
                                    onClearFilters = vm::clearFilters,
                                    onSubmit = runSearch,
                                )
                            }
                        } else {
                            scopeChipsContent()
                        }
                    }
                }
                HorizontalDivider()
                if (ui.searching) {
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
                                    ui.scannedCount,
                                    ui.scannedCount,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                            )
                            if (ui.currentDirLabel.isNotEmpty()) {
                                Text(
                                    text = ui.currentDirLabel,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        TextButton(onClick = vm::stopSearch) {
                            Text(stringResource(R.string.search_stop))
                        }
                    }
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
                                ui.results.size,
                                ui.results.size,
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
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                when {
                    ui.invalidRegex -> SearchCenteredMessage(
                        text = stringResource(R.string.search_invalid_regex),
                        isError = true,
                    )
                    ui.invalidSize -> SearchCenteredMessage(
                        text = stringResource(R.string.search_invalid_size),
                        isError = true,
                    )
                    !ui.hasSearched -> SearchCenteredMessage(stringResource(R.string.search_idle))
                    !ui.searching && ui.results.isEmpty() -> SearchCenteredMessage(stringResource(R.string.search_empty))
                    else -> LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(bottomInsets),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(
                            items = ui.results,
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
                                        else -> scope.launch { openSearchItemWithSystem(context, item.file) }
                                    }
                                },
                                onShowInFolder = {
                                    val targetDir = if (item.isDir) item.file else item.file.parentFile
                                    if (targetDir != null) onOpenFolder(targetDir)
                                },
                                onEditText = { onOpenFileInEditor(item.file) },
                                onOpenHex = { onOpenFileInHex(item.file) },
                                onOpenArchive = { onOpenFileInArchive(item.file, true) },
                                onOpenExternal = {
                                    scope.launch { openSearchItemWithSystem(context, item.file) }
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
private fun SearchFilterPanel(
    ui: SearchUi,
    onContentQueryChange: (String) -> Unit,
    onNameModeChange: (NameMatchMode) -> Unit,
    onToggleCase: () -> Unit,
    onTypeChange: (SearchTypeFilter) -> Unit,
    onToggleHidden: () -> Unit,
    onMinSizeChange: (String) -> Unit,
    onMaxSizeChange: (String) -> Unit,
    onClearFilters: () -> Unit,
    onSubmit: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = ui.contentQuery,
            onValueChange = onContentQueryChange,
            placeholder = { Text(stringResource(R.string.search_content_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = ui.nameMode == NameMatchMode.CONTAINS,
                onClick = { onNameModeChange(NameMatchMode.CONTAINS) },
                label = { Text(stringResource(R.string.search_mode_contains)) },
            )
            FilterChip(
                selected = ui.nameMode == NameMatchMode.GLOB,
                onClick = { onNameModeChange(NameMatchMode.GLOB) },
                label = { Text(stringResource(R.string.search_mode_glob)) },
            )
            FilterChip(
                selected = ui.nameMode == NameMatchMode.REGEX,
                onClick = { onNameModeChange(NameMatchMode.REGEX) },
                label = { Text(stringResource(R.string.search_mode_regex)) },
            )
            FilterChip(
                selected = ui.caseSensitive,
                onClick = onToggleCase,
                label = { Text(stringResource(R.string.search_case_sensitive)) },
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = ui.typeFilter == SearchTypeFilter.ALL,
                onClick = { onTypeChange(SearchTypeFilter.ALL) },
                label = { Text(stringResource(R.string.search_type_all)) },
            )
            FilterChip(
                selected = ui.typeFilter == SearchTypeFilter.FILES_ONLY,
                onClick = { onTypeChange(SearchTypeFilter.FILES_ONLY) },
                label = { Text(stringResource(R.string.search_type_files)) },
            )
            FilterChip(
                selected = ui.typeFilter == SearchTypeFilter.DIRS_ONLY,
                onClick = { onTypeChange(SearchTypeFilter.DIRS_ONLY) },
                label = { Text(stringResource(R.string.search_type_dirs)) },
            )
            FilterChip(
                selected = ui.includeHidden,
                onClick = onToggleHidden,
                label = { Text(stringResource(R.string.search_include_hidden)) },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = ui.minSizeKbInput,
                onValueChange = onMinSizeChange,
                label = { Text(stringResource(R.string.search_min_size_kb)) },
                singleLine = true,
                isError = ui.invalidSize,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = ui.maxSizeKbInput,
                onValueChange = onMaxSizeChange,
                label = { Text(stringResource(R.string.search_max_size_kb)) },
                singleLine = true,
                isError = ui.invalidSize,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.weight(1f),
            )
        }
        TextButton(onClick = onClearFilters) {
            Text(stringResource(R.string.search_clear_filters))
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
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = searchIconFor(item),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        supportingContent = {
            Column {
                Text(
                    text = item.relativePath,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = if (item.isDir) item.dateText else "${item.sizeText} • ${item.dateText}"
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!item.snippet.isNullOrEmpty()) {
                    Text(
                        text = item.snippet,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.action_more),
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.search_show_in_folder)) },
                        leadingIcon = { Icon(Icons.Filled.Folder, contentDescription = null) },
                        onClick = { menuOpen = false; onShowInFolder() },
                    )
                    if (!item.isDir) {
                        if (canOpenArchive) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_open_archive)) },
                                leadingIcon = { Icon(Icons.Filled.FolderZip, contentDescription = null) },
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
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                            onClick = { menuOpen = false; onOpenExternal() },
                        )
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
@Composable
private fun SearchCenteredMessage(text: String, isError: Boolean = false) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
private fun searchIconFor(item: SearchResultItem): ImageVector = when {
    item.isDir -> Icons.Filled.Folder
    ArchiveFormat.detect(item.name, allowApk = false) != null -> Icons.Filled.FolderZip
    item.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in SEARCH_IMAGE_EXTS -> Icons.Filled.Image
    else -> Icons.AutoMirrored.Filled.InsertDriveFile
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
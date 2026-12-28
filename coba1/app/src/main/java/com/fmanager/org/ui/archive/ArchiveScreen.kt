package com.fmanager.org.ui.archive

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import com.fmanager.org.data.archive.ArchiveEditOrigin
import com.fmanager.org.data.archive.ConflictAction
import com.fmanager.org.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val PREVIEW_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "gif", "webp")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    vm: ArchiveViewModel,
    onOpenPreviewText: (File, ArchiveEditOrigin?) -> Unit,
    onOpenPreviewHex: (File) -> Unit,
    onExtractionCompleted: () -> Unit,
    onBack: () -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val opActive by vm.opActive.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val locale = LocalLocale.current.platformLocale
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    val selecting = ui.selected.isNotEmpty()
    val selectedSingleFile = remember(ui.selected, ui.items) {
        if (ui.selected.size == 1) {
            val path = ui.selected.first()
            ui.items.firstOrNull { it.path == path }?.takeIf { !it.isDir }
        } else {
            null
        }
    }

    LaunchedEffect(locale) {
        vm.refreshIfLocaleChanged(locale)
    }

    LaunchedEffect(ui.currentFolder) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is ArchiveEvent.Snack -> {
                    val base = when {
                        event.arg1 != null && event.arg2 != null ->
                            resources.getString(event.textRes, event.arg1, event.arg2)
                        event.arg1 != null ->
                            resources.getString(event.textRes, event.arg1)
                        else ->
                            resources.getString(event.textRes)
                    }
                    val msg = if (!event.detail.isNullOrBlank()) "$base\n${event.detail}" else base
                    snackbar.showSnackbar(
                        message = msg,
                        duration = if (!event.detail.isNullOrBlank()) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                }
                is ArchiveEvent.Extracted -> {
                    onExtractionCompleted()
                    val msg = resources.getQuantityString(
                        R.plurals.archive_extracted_count,
                        event.count,
                        event.count,
                    )
                    snackbar.showSnackbar(message = msg, duration = SnackbarDuration.Short)
                }
                is ArchiveEvent.PreviewReady -> {
                    when (event.target) {
                        PreviewTarget.EDIT_TEXT -> onOpenPreviewText(event.file, event.origin)
                        PreviewTarget.HEX -> onOpenPreviewHex(event.file)
                        PreviewTarget.AUTO_OPEN, PreviewTarget.EXTERNAL_APP ->
                            scope.launch { openCachedWithSystem(context, event.file) }
                    }
                }
            }
        }
    }

    BackHandler {
        when {
            selecting -> vm.clearSelection()
            vm.goUp() -> Unit
            else -> onBack()
        }
    }

    Scaffold(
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
                )
            } else {
                TopAppBar(
                    title = {
                        Text(
                            text = ui.archiveFile?.name ?: stringResource(R.string.archive_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (!vm.goUp()) onBack()
                            },
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    },
                    actions = {
                        if (!ui.loading && !ui.readError) {
                            IconButton(
                                onClick = vm::requestExtractAll,
                                enabled = !opActive,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Download,
                                    contentDescription = stringResource(R.string.archive_extract_all),
                                )
                            }
                        }
                        IconButton(onClick = vm::retry) {
                            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.top_refresh))
                        }
                    },
                )
            }
        },
        bottomBar = {
            val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
            val horizontalInsets = bottomInsets.only(WindowInsetsSides.Horizontal)
            val bottomAndHorizontalInsets =
                bottomInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
            if (opActive || selecting) {
                Column {
                    ArchiveProgressSlot(
                        vm = vm,
                        contentInsets = if (!selecting) bottomAndHorizontalInsets else horizontalInsets,
                    )
                    if (selecting) {
                        ArchiveSelectionBar(
                            singleFile = selectedSingleFile,
                            enabled = !opActive,
                            onExtract = vm::requestExtractSelected,
                            onEditText = {
                                selectedSingleFile?.let { item ->
                                    vm.clearSelection()
                                    vm.previewItem(item, PreviewTarget.EDIT_TEXT)
                                }
                            },
                            onOpenHex = {
                                selectedSingleFile?.let { item ->
                                    vm.clearSelection()
                                    vm.previewItem(item, PreviewTarget.HEX)
                                }
                            },
                            onOpenExternal = {
                                selectedSingleFile?.let { item ->
                                    vm.clearSelection()
                                    vm.previewItem(item, PreviewTarget.EXTERNAL_APP)
                                }
                            },
                            contentInsets = bottomAndHorizontalInsets,
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            ArchiveBreadcrumb(
                rootName = ui.archiveFile?.name ?: stringResource(R.string.archive_root),
                currentFolder = ui.currentFolder,
                onNavigate = vm::enterFolder,
            )
            if (ui.previewLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.archive_preview_preparing),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            when {
                ui.loading -> Column(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.archive_loading_entries, ui.loadingEntriesCount),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }

                ui.readError -> Column(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(ui.errorTextRes ?: R.string.archive_error_corrupt),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    val errorDetail = ui.errorDetail
                    if (!errorDetail.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = errorDetail,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = vm::retry) {
                        Text(stringResource(R.string.hex_retry))
                    }
                }

                ui.items.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.archive_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }

                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(
                        items = ui.items,
                        key = { it.path },
                        contentType = { it.isDir },
                    ) { item ->
                        ArchiveRow(
                            item = item,
                            selected = item.path in ui.selected,
                            selecting = selecting,
                            onClick = {
                                when {
                                    selecting -> vm.toggleSelect(item)
                                    item.isDir -> vm.enterFolder(item.path)
                                    else -> vm.previewItem(item, PreviewTarget.AUTO_OPEN)
                                }
                            },
                            onLongClick = { vm.toggleSelect(item) },
                        )
                    }
                }
            }
        }
    }

    when (val prompt = ui.prompt) {
        is ArchivePrompt.ExtractDestination -> ExtractDestinationDialog(
            archiveName = prompt.archiveName,
            parentDir = prompt.parentDir,
            subfolderName = prompt.subfolderName,
            onConfirm = { dest -> vm.confirmExtract(dest, prompt.selectedPaths) },
            onDismiss = vm::dismissPrompt,
        )
        is ArchivePrompt.PasswordPrompt -> ArchivePasswordDialog(
            wrongPassword = prompt.wrongPassword,
            mayBeCorrupt = prompt.mayBeCorrupt,
            onConfirm = vm::submitPassword,
            onDismiss = vm::dismissPrompt,
        )
        is ArchivePrompt.ConflictPrompt -> ArchiveConflictDialog(
            incomingPath = prompt.conflict.incomingPath,
            existingName = prompt.conflict.existingName,
            isDirConflict = prompt.conflict.isDirectoryConflict,
            onResolve = vm::resolveConflict,
            onCancel = vm::cancelOperation,
        )
        null -> Unit
    }
}

@Composable
private fun ArchiveProgressSlot(vm: ArchiveViewModel, contentInsets: WindowInsets) {
    val progress by vm.opProgress.collectAsStateWithLifecycle()
    val locale = LocalLocale.current.platformLocale
    progress?.let { p ->
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 2.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(contentInsets)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.archive_extracting, p.entryName.substringAfterLast('/')),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val detail = buildString {
                            if (p.totalEntries > 0) {
                                append("${p.doneEntries}/${p.totalEntries}")
                            } else if (p.doneEntries > 0) {
                                append("${p.doneEntries}")
                            }
                            if (p.totalBytes > 0L) {
                                if (isNotEmpty()) append(" • ")
                                append("${formatSize(p.doneBytes, locale)} / ${formatSize(p.totalBytes, locale)}")
                            } else if (p.doneBytes > 0L) {
                                if (isNotEmpty()) append(" • ")
                                append(formatSize(p.doneBytes, locale))
                            }
                        }
                        if (detail.isNotEmpty()) {
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    TextButton(onClick = vm::cancelOperation) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
                if (p.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { (p.doneBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun ArchiveBreadcrumb(
    rootName: String,
    currentFolder: String,
    onNavigate: (String) -> Unit,
) {
    val segments = remember(rootName, currentFolder) {
        val parts = if (currentFolder.isEmpty()) emptyList() else currentFolder.split('/')
        buildList(parts.size + 1) {
            add("" to rootName)
            var acc = ""
            for (part in parts) {
                acc = if (acc.isEmpty()) part else "$acc/$part"
                add(acc to part)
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
        segments.forEachIndexed { idx, (path, label) ->
            if (idx > 0) {
                Text(
                    text = "›",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { hideFromAccessibility() },
                )
            }
            val isLast = idx == segments.lastIndex
            if (isLast) {
                Text(
                    text = label,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            } else {
                TextButton(onClick = { onNavigate(path) }) {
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
private fun ArchiveRow(
    item: ArchiveUiItem,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val rowBg = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val meta = buildString {
        if (item.sizeText.isNotEmpty()) append(item.sizeText)
        if (item.dateText.isNotEmpty()) {
            if (isNotEmpty()) append(" • ")
            append(item.dateText)
        }
    }
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .then(
                if (selecting) Modifier.semantics { this.selected = selected }
                else Modifier
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        supportingContent = if (meta.isNotEmpty()) {
            { Text(text = meta, style = MaterialTheme.typography.bodySmall) }
        } else {
            null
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
                    imageVector = archiveIconFor(item),
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.isEncrypted) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    if (selecting) Spacer(Modifier.width(8.dp))
                }
                if (selecting) {
                    ArchiveSelectMark(selected)
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ArchiveSelectMark(selected: Boolean) {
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
private fun ArchiveSelectionBar(
    singleFile: ArchiveUiItem?,
    enabled: Boolean,
    onExtract: () -> Unit,
    onEditText: () -> Unit,
    onOpenHex: () -> Unit,
    onOpenExternal: () -> Unit,
    contentInsets: WindowInsets,
) {
    var moreExpanded by remember { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(contentInsets)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TextButton(onClick = onExtract, enabled = enabled) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Download, contentDescription = null)
                    Text(stringResource(R.string.archive_extract_selected), style = MaterialTheme.typography.labelSmall)
                }
            }
            if (singleFile != null) {
                Box {
                    TextButton(onClick = { moreExpanded = true }, enabled = enabled) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.MoreVert, contentDescription = null)
                            Text(stringResource(R.string.action_more), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    DropdownMenu(
                        expanded = moreExpanded,
                        onDismissRequest = { moreExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_edit_as_text)) },
                            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                            onClick = { moreExpanded = false; onEditText() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_open_hex)) },
                            leadingIcon = { Icon(Icons.Filled.Code, contentDescription = null) },
                            onClick = { moreExpanded = false; onOpenHex() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_open_with)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                            onClick = { moreExpanded = false; onOpenExternal() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtractDestinationDialog(
    archiveName: String,
    parentDir: String,
    subfolderName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val subPath = remember(parentDir, subfolderName) { File(parentDir, subfolderName).absolutePath }
    var dest by rememberSaveable(archiveName, subPath) { mutableStateOf(subPath) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.archive_extract_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { dest = subPath },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.archive_extract_subfolder, subfolderName),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                    )
                }
                TextButton(
                    onClick = { dest = parentDir },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.archive_extract_here),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                    )
                }
                OutlinedTextField(
                    value = dest,
                    onValueChange = { dest = it },
                    label = { Text(stringResource(R.string.archive_extract_dest_hint)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(dest) },
                enabled = dest.isNotBlank(),
            ) {
                Text(stringResource(R.string.archive_extract_selected))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun ArchivePasswordDialog(
    wrongPassword: Boolean,
    mayBeCorrupt: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val passwordState = rememberTextFieldState()
    var show by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.archive_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (wrongPassword) {
                    Text(
                        text = stringResource(
                            if (mayBeCorrupt) R.string.archive_password_wrong_or_corrupt
                            else R.string.archive_password_wrong,
                        ),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedSecureTextField(
                    state = passwordState,
                    label = { Text(stringResource(R.string.archive_password_hint)) },
                    textObfuscationMode = if (show) {
                        TextObfuscationMode.Visible
                    } else {
                        TextObfuscationMode.Hidden
                    },
                    trailingIcon = {
                        IconButton(onClick = { show = !show }) {
                            Icon(
                                imageVector = if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(R.string.archive_password_show),
                            )
                        }
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(passwordState.text.toString()) },
                enabled = passwordState.text.isNotEmpty(),
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun ArchiveConflictDialog(
    incomingPath: String,
    existingName: String,
    isDirConflict: Boolean,
    onResolve: (ConflictAction, Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var applyAll by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.archive_conflict_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.archive_conflict_text, incomingPath, existingName))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(checked = applyAll, onCheckedChange = { applyAll = it })
                    Text(
                        text = stringResource(R.string.archive_conflict_apply_all),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                TextButton(
                    onClick = { onResolve(ConflictAction.SKIP, applyAll) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.archive_conflict_skip),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                    )
                }
                TextButton(
                    onClick = { onResolve(ConflictAction.RENAME, applyAll) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.archive_conflict_rename),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                    )
                }
                if (!isDirConflict) {
                    TextButton(
                        onClick = { onResolve(ConflictAction.OVERWRITE, applyAll) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.archive_conflict_overwrite),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private fun archiveIconFor(item: ArchiveUiItem): ImageVector = when {
    item.isDir -> Icons.Filled.Folder
    item.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in PREVIEW_IMAGE_EXTS -> Icons.Filled.Image
    else -> Icons.AutoMirrored.Filled.InsertDriveFile
}

private suspend fun openCachedWithSystem(context: Context, file: File) {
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
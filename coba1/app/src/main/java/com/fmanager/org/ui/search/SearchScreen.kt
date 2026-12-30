package com.fmanager.org.ui.search

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
private val SheetTopShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

private enum class SearchSizePreset(val minKb: String, val maxKb: String) {
    ANY("", ""),
    LT_100KB("", "100"),
    GT_1MB("1024", ""),
    GT_10MB("10240", ""),
    GT_100MB("102400", ""),
}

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
    val keyboardController = LocalSoftwareKeyboardController.current
    val locale = LocalLocale.current.platformLocale
    val scope = rememberCoroutineScope()

    val nameState = rememberTextFieldState(initialText = ui.nameQuery)
    val contentState = rememberTextFieldState(initialText = ui.contentQuery)
    val latestName by rememberUpdatedState(ui.nameQuery)
    val latestContent by rememberUpdatedState(ui.contentQuery)

    var filterSheetOpen by rememberSaveable { mutableStateOf(false) }
    var scopeMenuOpen by remember { mutableStateOf(false) }
    var contentFocusToken by remember { mutableIntStateOf(0) }
    val contentFocusRequester = remember { FocusRequester() }

    val showContentBar = ui.contentBarVisible || ui.contentQuery.isNotEmpty()
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var nameBarBounds by remember { mutableStateOf<Rect?>(null) }
    var contentBarBounds by remember { mutableStateOf<Rect?>(null) }
    var nameFocused by remember { mutableStateOf(false) }
    var contentFocused by remember { mutableStateOf(false) }
    val latestAnySearchFocused by rememberUpdatedState(nameFocused || contentFocused)
    val latestShowContentBar by rememberUpdatedState(showContentBar)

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

    val clearSearchFocus: () -> Unit = {
        focusManager.clearFocus()
        if (keyboardController != null) {
            keyboardController.hide()
        }
    }

    val runSearch: () -> Unit = {
        clearSearchFocus()
        vm.startSearch(locale)
    }

    val openContentBar: () -> Unit = {
        vm.setContentBarVisible(true)
        contentFocusToken += 1
    }

    BackHandler {
        when {
            filterSheetOpen -> filterSheetOpen = false
            ui.searching -> vm.stopSearch()
            else -> onBack()
        }
    }

    val topInsets = WindowInsets.statusBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val bottomAndHorizontalInsets = WindowInsets.navigationBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

    val atRootScope = ui.scopeDir.absolutePath == FileRepository.storageRoot.absolutePath
    val activeFilters = ui.activeFilterCount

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
                    if (!latestAnySearchFocused) return@awaitEachGesture

                    val downRootPos = rootCoords?.localToRoot(down.position) ?: down.position
                    val insideName = nameBarBounds?.contains(downRootPos) == true
                    val insideContent = latestShowContentBar &&
                        (contentBarBounds?.contains(downRootPos) == true)
                    if (insideName || insideContent) return@awaitEachGesture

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
                        clearSearchFocus()
                    }
                }
            },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = bottomAndHorizontalInsets,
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
                                .padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.back),
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(28.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 46.dp)
                                    .onGloballyPositioned { nameBarBounds = it.boundsInRoot() },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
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
                                                    .heightIn(min = 44.dp),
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
                                        modifier = Modifier
                                            .weight(1f)
                                            .onFocusChanged { nameFocused = it.hasFocus },
                                    )
                                    if (nameState.text.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                nameState.clearText()
                                                vm.updateNameQuery("")
                                                vm.refreshOrClearAfterChipChange(locale)
                                            },
                                            modifier = Modifier.size(40.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.search_clear_query),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            if (ui.searching) {
                                FilledTonalIconButton(
                                    onClick = vm::stopSearch,
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    ),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Stop,
                                        contentDescription = stringResource(R.string.search_stop),
                                    )
                                }
                            } else if (ui.canSearch) {
                                FilledIconButton(onClick = runSearch) {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = stringResource(R.string.search_start),
                                    )
                                }
                            } else {
                                FilledTonalIconButton(
                                    onClick = runSearch,
                                    enabled = false,
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Search,
                                        contentDescription = stringResource(R.string.search_start),
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = showContentBar,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            DisposableEffect(Unit) {
                                onDispose {
                                    contentFocused = false
                                    contentBarBounds = null
                                }
                            }
                            LaunchedEffect(contentFocusToken) {
                                if (contentFocusToken > 0) {
                                    contentFocusRequester.requestFocus()
                                    keyboardController?.show()
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .heightIn(min = 42.dp)
                                    .onGloballyPositioned { contentBarBounds = it.boundsInRoot() },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            start = 12.dp,
                                            end = if (contentState.text.isNotEmpty()) 4.dp else 12.dp,
                                            top = 2.dp,
                                            bottom = 2.dp,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    BasicTextField(
                                        state = contentState,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                        ),
                                        lineLimits = TextFieldLineLimits.MultiLine(
                                            minHeightInLines = 1,
                                            maxHeightInLines = 4,
                                        ),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        decorator = { innerTextField ->
                                            Box(
                                                contentAlignment = Alignment.CenterStart,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 40.dp)
                                                    .padding(vertical = 8.dp),
                                            ) {
                                                if (contentState.text.isEmpty()) {
                                                    Text(
                                                        text = stringResource(R.string.search_content_hint),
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
                                            .focusRequester(contentFocusRequester)
                                            .onFocusChanged { contentFocused = it.hasFocus },
                                    )
                                    if (contentState.text.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                contentState.clearText()
                                                vm.updateContentQuery("")
                                                vm.refreshOrClearAfterChipChange(locale)
                                            },
                                            modifier = Modifier.size(38.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.search_clear_query),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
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
                            Box {
                                val usingCurrentFolder = !atRootScope && !ui.useInternalRoot
                                FilterChip(
                                    selected = usingCurrentFolder,
                                    onClick = { if (!atRootScope) scopeMenuOpen = true },
                                    shape = RoundedCornerShape(50),
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (usingCurrentFolder) AppIcons.Folder else Icons.Filled.Home,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = if (usingCurrentFolder) {
                                                ui.scopeDir.name.ifEmpty {
                                                    stringResource(R.string.search_scope_current)
                                                }
                                            } else {
                                                stringResource(R.string.search_scope_internal)
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 148.dp),
                                        )
                                    },
                                    trailingIcon = if (!atRootScope) {
                                        {
                                            Icon(
                                                imageVector = Icons.Filled.ArrowDropDown,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                )
                                if (!atRootScope) {
                                    DropdownMenu(
                                        expanded = scopeMenuOpen,
                                        onDismissRequest = { scopeMenuOpen = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(stringResource(R.string.search_scope_current))
                                                    Text(
                                                        text = ui.scopeDir.name,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            },
                                            leadingIcon = { Icon(AppIcons.Folder, contentDescription = null) },
                                            trailingIcon = if (!ui.useInternalRoot) {
                                                { Icon(Icons.Filled.Check, contentDescription = null) }
                                            } else {
                                                null
                                            },
                                            onClick = {
                                                scopeMenuOpen = false
                                                vm.setUseInternalRoot(false)
                                                vm.refreshOrClearAfterChipChange(locale)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.search_scope_internal)) },
                                            leadingIcon = { Icon(Icons.Filled.Home, contentDescription = null) },
                                            trailingIcon = if (ui.useInternalRoot) {
                                                { Icon(Icons.Filled.Check, contentDescription = null) }
                                            } else {
                                                null
                                            },
                                            onClick = {
                                                scopeMenuOpen = false
                                                vm.setUseInternalRoot(true)
                                                vm.refreshOrClearAfterChipChange(locale)
                                            },
                                        )
                                    }
                                }
                            }

                            FilterChip(
                                selected = showContentBar,
                                onClick = {
                                    if (showContentBar) {
                                        clearSearchFocus()
                                        contentState.clearText()
                                        vm.updateContentQuery("")
                                        vm.setContentBarVisible(false)
                                        vm.refreshOrClearAfterChipChange(locale)
                                    } else {
                                        openContentBar()
                                    }
                                },
                                shape = RoundedCornerShape(50),
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (ui.contentQuery.isNotEmpty()) {
                                            Icons.Filled.Check
                                        } else {
                                            Icons.Filled.Description
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(R.string.search_content_chip),
                                        maxLines = 1,
                                    )
                                },
                            )

                            FilterChip(
                                selected = activeFilters > 0,
                                onClick = {
                                    clearSearchFocus()
                                    filterSheetOpen = true
                                },
                                shape = RoundedCornerShape(50),
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.FilterList,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.search_filters),
                                            maxLines = 1,
                                        )
                                        if (activeFilters > 0) {
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primary,
                                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                            ) {
                                                Text(
                                                    text = activeFilters.toString(),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                },
                            )

                            if (ui.nameMode != NameMatchMode.CONTAINS) {
                                ActiveRemovableChip(
                                    label = stringResource(
                                        if (ui.nameMode == NameMatchMode.GLOB) {
                                            R.string.search_mode_glob_short
                                        } else {
                                            R.string.search_mode_regex
                                        },
                                    ),
                                    onRemove = {
                                        vm.setNameMode(NameMatchMode.CONTAINS)
                                        vm.refreshOrClearAfterChipChange(locale)
                                    },
                                )
                            }

                            if (ui.caseSensitive) {
                                ActiveRemovableChip(
                                    label = stringResource(R.string.search_case_chip),
                                    onRemove = {
                                        vm.toggleCaseSensitive()
                                        vm.refreshOrClearAfterChipChange(locale)
                                    },
                                )
                            }

                            if (ui.typeFilter != SearchTypeFilter.ALL) {
                                ActiveRemovableChip(
                                    label = stringResource(
                                        if (ui.typeFilter == SearchTypeFilter.FILES_ONLY) {
                                            R.string.search_type_files
                                        } else {
                                            R.string.search_type_dirs
                                        },
                                    ),
                                    onRemove = {
                                        vm.setTypeFilter(SearchTypeFilter.ALL)
                                        vm.refreshOrClearAfterChipChange(locale)
                                    },
                                )
                            }

                            if (ui.minSizeKbInput.isNotBlank() || ui.maxSizeKbInput.isNotBlank()) {
                                ActiveRemovableChip(
                                    label = formatSizeChipLabel(ui.minSizeKbInput, ui.maxSizeKbInput),
                                    onRemove = {
                                        vm.clearSizeFilter()
                                        vm.refreshOrClearAfterChipChange(locale)
                                    },
                                )
                            }

                            if (ui.includeHidden != ui.defaultIncludeHidden) {
                                ActiveRemovableChip(
                                    label = stringResource(R.string.search_hidden_chip),
                                    onRemove = {
                                        vm.resetIncludeHiddenToDefault()
                                        vm.refreshOrClearAfterChipChange(locale)
                                    },
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding()
                    .fillMaxSize(),
            ) {
                if (ui.searching) {
                    SearchProgressSlot(vm = vm, onStop = vm::stopSearch)
                } else if (ui.hasSearched && !ui.invalidRegex && !ui.invalidSize) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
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
                        actionLabel = stringResource(R.string.search_filters),
                        onAction = { filterSheetOpen = true },
                    )
                    ui.invalidSize -> AppEmptyState(
                        icon = Icons.Filled.FilterList,
                        title = stringResource(R.string.search_invalid_size),
                        actionLabel = stringResource(R.string.search_filters),
                        onAction = { filterSheetOpen = true },
                    )
                    !ui.hasSearched -> AppEmptyState(
                        icon = Icons.Filled.Search,
                        title = stringResource(R.string.search_title),
                        description = stringResource(R.string.search_idle),
                        actionLabel = if (!showContentBar) {
                            stringResource(R.string.search_action_search_content)
                        } else {
                            null
                        },
                        onAction = if (!showContentBar) openContentBar else null,
                    )
                    !ui.searching && ui.resultCount == 0 -> {
                        val canExpandToInternal = !atRootScope && !ui.useInternalRoot
                        AppEmptyState(
                            icon = Icons.Filled.Search,
                            title = stringResource(R.string.search_empty),
                            actionLabel = when {
                                canExpandToInternal -> stringResource(R.string.search_empty_expand_root)
                                activeFilters > 0 -> stringResource(R.string.search_clear_filters)
                                else -> null
                            },
                            onAction = when {
                                canExpandToInternal -> {
                                    {
                                        vm.setUseInternalRoot(true)
                                        vm.startSearch(locale)
                                    }
                                }
                                activeFilters > 0 -> {
                                    {
                                        vm.clearSheetFilters()
                                        vm.refreshOrClearAfterChipChange(locale)
                                    }
                                }
                                else -> null
                            },
                        )
                    }
                    else -> SearchResultsList(
                        vm = vm,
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

    if (filterSheetOpen) {
        SearchFilterSheet(
            ui = ui,
            onApply = { mode, caseSensitive, type, includeHidden, minKb, maxKb, triggerSearch ->
                vm.applySheetFilters(
                    nameMode = mode,
                    caseSensitive = caseSensitive,
                    typeFilter = type,
                    includeHidden = includeHidden,
                    minSizeKbInput = minKb,
                    maxSizeKbInput = maxKb,
                )
                if (triggerSearch) {
                    vm.startSearch(locale)
                } else {
                    vm.refreshOrClearAfterChipChange(locale)
                }
            },
            onDismiss = { filterSheetOpen = false },
        )
    }
}

@Composable
private fun ActiveRemovableChip(
    label: String,
    onRemove: () -> Unit,
) {
    FilterChip(
        selected = true,
        onClick = onRemove,
        shape = RoundedCornerShape(50),
        label = { Text(label, maxLines = 1) },
        trailingIcon = {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = stringResource(R.string.search_clear_filters),
                modifier = Modifier.size(15.dp),
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchFilterSheet(
    ui: SearchUi,
    onApply: (
        mode: NameMatchMode,
        caseSensitive: Boolean,
        typeFilter: SearchTypeFilter,
        includeHidden: Boolean,
        minKb: String,
        maxKb: String,
        triggerSearch: Boolean,
    ) -> Unit,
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

    var draftMode by remember { mutableStateOf(ui.nameMode) }
    var draftCaseSensitive by remember { mutableStateOf(ui.caseSensitive) }
    var draftType by remember { mutableStateOf(ui.typeFilter) }
    var draftIncludeHidden by remember { mutableStateOf(ui.includeHidden) }
    val minKbState = rememberTextFieldState(initialText = ui.minSizeKbInput)
    val maxKbState = rememberTextFieldState(initialText = ui.maxSizeKbInput)

    val minRaw = minKbState.text.toString().trim()
    val maxRaw = maxKbState.text.toString().trim()
    val minBytes = SearchViewModel.parseSizeKb(minRaw)
    val maxBytes = SearchViewModel.parseSizeKb(maxRaw)
    val badMin = minRaw.isNotEmpty() && minBytes == null
    val badMax = maxRaw.isNotEmpty() && maxBytes == null
    val reversed = minBytes != null && maxBytes != null && minBytes > maxBytes
    val sizeError = badMin || badMax || reversed

    val willSearch = ui.nameQuery.isNotBlank() ||
        ui.contentQuery.isNotBlank() ||
        minRaw.isNotEmpty() ||
        maxRaw.isNotEmpty()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = SheetTopShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .windowInsetsPadding(bottomInsets)
                .padding(horizontal = 16.dp)
                .padding(bottom = 12.dp),
        ) {
            Text(
                text = stringResource(R.string.search_filter_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Text(
                text = stringResource(R.string.search_filter_sheet_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SheetSectionHeader(stringResource(R.string.search_section_name_mode))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    NameMatchMode.entries.forEach { mode ->
                        val selected = draftMode == mode
                        FilterChip(
                            selected = selected,
                            onClick = { draftMode = mode },
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = { Text(nameModeLabel(mode)) },
                        )
                    }
                }
                if (draftMode == NameMatchMode.GLOB || draftMode == NameMatchMode.REGEX) {
                    Text(
                        text = stringResource(
                            if (draftMode == NameMatchMode.GLOB) {
                                R.string.search_mode_glob_hint
                            } else {
                                R.string.search_mode_regex_hint
                            },
                        ),
                        fontFamily = JetBrainsMonoFamily,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                SheetSectionHeader(stringResource(R.string.search_section_type))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SearchTypeFilter.entries.forEach { type ->
                        val selected = draftType == type
                        FilterChip(
                            selected = selected,
                            onClick = { draftType = type },
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = { Text(searchTypeLabel(type)) },
                        )
                    }
                }

                SheetSectionHeader(stringResource(R.string.search_section_options))
                Column {
                    SheetSwitchRow(
                        title = stringResource(R.string.search_case_sensitive),
                        checked = draftCaseSensitive,
                        onToggle = { draftCaseSensitive = !draftCaseSensitive },
                    )
                    SheetSwitchRow(
                        title = stringResource(R.string.search_include_hidden),
                        checked = draftIncludeHidden,
                        onToggle = { draftIncludeHidden = !draftIncludeHidden },
                    )
                }

                SheetSectionHeader(stringResource(R.string.search_section_size))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SearchSizePreset.entries.forEach { preset ->
                        val selected = minRaw == preset.minKb && maxRaw == preset.maxKb
                        FilterChip(
                            selected = selected,
                            onClick = {
                                minKbState.edit { replace(0, length, preset.minKb) }
                                maxKbState.edit { replace(0, length, preset.maxKb) }
                            },
                            label = { Text(sizePresetLabel(preset)) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    OutlinedTextField(
                        state = minKbState,
                        label = { Text(stringResource(R.string.search_min_size_kb)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        isError = sizeError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        state = maxKbState,
                        label = { Text(stringResource(R.string.search_max_size_kb)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        isError = sizeError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (sizeError) {
                    Text(
                        text = stringResource(R.string.search_invalid_size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    onClick = {
                        draftMode = NameMatchMode.CONTAINS
                        draftCaseSensitive = false
                        draftType = SearchTypeFilter.ALL
                        draftIncludeHidden = ui.defaultIncludeHidden
                        minKbState.clearText()
                        maxKbState.clearText()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.search_clear_filters))
                }
                Button(
                    enabled = !sizeError,
                    onClick = {
                        hideThen {
                            onApply(
                                draftMode,
                                draftCaseSensitive,
                                draftType,
                                draftIncludeHidden,
                                minRaw,
                                maxRaw,
                                willSearch,
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        stringResource(
                            if (willSearch) {
                                R.string.search_apply_and_search
                            } else {
                                R.string.search_apply
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetSectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier
            .padding(horizontal = 4.dp)
            .semantics { heading() },
    )
}

@Composable
private fun SheetSwitchRow(
    title: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Switch, onClick = onToggle)
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun nameModeLabel(mode: NameMatchMode): String = stringResource(
    when (mode) {
        NameMatchMode.CONTAINS -> R.string.search_mode_contains
        NameMatchMode.GLOB -> R.string.search_mode_glob
        NameMatchMode.REGEX -> R.string.search_mode_regex
    },
)

@Composable
private fun searchTypeLabel(type: SearchTypeFilter): String = stringResource(
    when (type) {
        SearchTypeFilter.ALL -> R.string.search_type_all
        SearchTypeFilter.FILES_ONLY -> R.string.search_type_files
        SearchTypeFilter.DIRS_ONLY -> R.string.search_type_dirs
    },
)

@Composable
private fun sizePresetLabel(preset: SearchSizePreset): String = stringResource(
    when (preset) {
        SearchSizePreset.ANY -> R.string.search_size_any
        SearchSizePreset.LT_100KB -> R.string.search_size_lt_100kb
        SearchSizePreset.GT_1MB -> R.string.search_size_gt_1mb
        SearchSizePreset.GT_10MB -> R.string.search_size_gt_10mb
        SearchSizePreset.GT_100MB -> R.string.search_size_gt_100mb
    },
)

private fun formatSizeChipLabel(minKbRaw: String, maxKbRaw: String): String {
    val minKb = minKbRaw.trim().toLongOrNull()
    val maxKb = maxKbRaw.trim().toLongOrNull()
    fun fmt(kb: Long): String = if (kb >= 1024L && kb % 1024L == 0L) "${kb / 1024L} MB" else "$kb KB"
    return when {
        minKb != null && maxKb != null -> "${fmt(minKb)} – ${fmt(maxKb)}"
        minKb != null -> "≥ ${fmt(minKb)}"
        maxKb != null -> "≤ ${fmt(maxKb)}"
        else -> "$minKbRaw – $maxKbRaw"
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
    onOpenFolder: (File) -> Unit,
    onOpenFileInEditor: (File) -> Unit,
    onOpenFileInHex: (File) -> Unit,
    onOpenFileInArchive: (File, Boolean) -> Unit,
    onOpenExternal: (File) -> Unit,
) {
    val results by vm.results.collectAsStateWithLifecycle()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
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
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = item.snippet,
                        fontFamily = JetBrainsMonoFamily,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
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
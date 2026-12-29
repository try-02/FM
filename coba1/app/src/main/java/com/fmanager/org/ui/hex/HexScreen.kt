package com.fmanager.org.ui.hex

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmanager.org.R
import com.fmanager.org.data.ByteInspection
import com.fmanager.org.data.HexBytesMode
import com.fmanager.org.data.HexFormatter
import com.fmanager.org.data.OffsetParseResult
import com.fmanager.org.data.Prefs
import com.fmanager.org.ui.components.AppDimens
import com.fmanager.org.ui.components.AppEmptyState
import com.fmanager.org.ui.components.AppIcons
import com.fmanager.org.ui.theme.JetBrainsMonoFamily
import com.fmanager.org.util.formatSize
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HexScreen(
    vm: HexViewModel,
    onBack: () -> Unit,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val fontSp by vm.hexFontSp.collectAsStateWithLifecycle()
    val bytesMode by vm.bytesMode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val locale = LocalLocale.current.platformLocale
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    var menuExpanded by remember { mutableStateOf(false) }
    var goToOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.snack.collect { msg ->
            val text = if (msg.arg != null) {
                resources.getString(msg.textRes, msg.arg)
            } else {
                resources.getString(msg.textRes)
            }
            snackbar.showSnackbar(message = text, duration = SnackbarDuration.Short)
        }
    }
    BackHandler(enabled = ui.searchOpen || ui.selectedOffset != null) {
        when {
            ui.searchOpen -> vm.closeSearch()
            ui.selectedOffset != null -> vm.clearSelection()
        }
    }

    val rowStyle = remember(fontSp) {
        TextStyle(fontFamily = JetBrainsMonoFamily, fontSize = fontSp.sp)
    }
    val charWidthDp = remember(rowStyle, density) {
        val px = textMeasurer.measure("W", rowStyle).size.width.coerceAtLeast(1)
        with(density) { px.toDp() }
    }
    val sample16WidthPx = remember(ui.offsetDigits, rowStyle) {
        textMeasurer.measure(HexFormatter.sampleLine(16, ui.offsetDigits), rowStyle).size.width
    }
    val sample8WidthPx = remember(ui.offsetDigits, rowStyle) {
        textMeasurer.measure(HexFormatter.sampleLine(8, ui.offsetDigits), rowStyle).size.width
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                    title = {
                        Column {
                            Text(
                                text = ui.file?.name ?: stringResource(R.string.hex_title),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!ui.loading && !ui.readError && ui.file != null) {
                                val sizeText = remember(ui.fileSize, locale) {
                                    formatSize(ui.fileSize, locale)
                                }
                                Text(
                                    text = stringResource(
                                        R.string.hex_subtitle_info,
                                        sizeText,
                                        ui.bytesPerRow,
                                        fontSp.roundToInt(),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    },
                    actions = {
                        if (!ui.loading && !ui.readError && ui.fileSize > 0L) {
                            val gotoDesc = stringResource(R.string.hex_goto_offset)
                            TextButton(
                                onClick = { goToOpen = true },
                                modifier = Modifier.semantics { contentDescription = gotoDesc },
                            ) {
                                Text("0x", fontFamily = JetBrainsMonoFamily)
                            }
                            IconButton(onClick = vm::toggleSearch) {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = stringResource(R.string.hex_search),
                                    tint = if (ui.searchOpen) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(
                                    imageVector = Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.hex_options),
                                )
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.hex_cols_auto, ui.bytesPerRow)) },
                                    trailingIcon = {
                                        if (bytesMode == HexBytesMode.AUTO) {
                                            Icon(Icons.Filled.Check, contentDescription = null)
                                        }
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        vm.setBytesMode(HexBytesMode.AUTO)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.hex_cols_8)) },
                                    trailingIcon = {
                                        if (bytesMode == HexBytesMode.EIGHT) {
                                            Icon(Icons.Filled.Check, contentDescription = null)
                                        }
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        vm.setBytesMode(HexBytesMode.EIGHT)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.hex_cols_16)) },
                                    trailingIcon = {
                                        if (bytesMode == HexBytesMode.SIXTEEN) {
                                            Icon(Icons.Filled.Check, contentDescription = null)
                                        }
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        vm.setBytesMode(HexBytesMode.SIXTEEN)
                                    },
                                )
                                HorizontalDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = stringResource(R.string.hex_font_size, fontSp.roundToInt()),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { vm.setHexFontSp(fontSp - 1f) },
                                            enabled = fontSp > Prefs.MIN_HEX_FONT_SP,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Remove,
                                                contentDescription = stringResource(R.string.editor_zoom_out),
                                            )
                                        }
                                        IconButton(
                                            onClick = { vm.setHexFontSp(fontSp + 1f) },
                                            enabled = fontSp < Prefs.MAX_HEX_FONT_SP,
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
                    },
                )
                HexSearchBarSlot(vm = vm)
            }
        },
        bottomBar = {
            if (ui.selectedOffset != null && ui.inspection != null && !ui.readError && ui.fileSize > 0L) {
                ByteInspectorPanel(
                    inspection = ui.inspection!!,
                    offsetDigits = ui.offsetDigits,
                    littleEndian = ui.littleEndian,
                    canStepPrev = ui.selectedOffset!! > 0L,
                    canStepNext = ui.selectedOffset!! < ui.fileSize - 1L,
                    onStepPrev = { vm.stepSelectedByte(-1L) },
                    onStepNext = { vm.stepSelectedByte(1L) },
                    onToggleEndian = vm::toggleEndian,
                    onCopy = { value -> copyToClipboard(context, value) },
                    onClose = vm::clearSelection,
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            ui.loading -> Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            ui.readError -> AppEmptyState(
                icon = AppIcons.File,
                title = stringResource(R.string.hex_read_error),
                actionLabel = stringResource(R.string.hex_retry),
                onAction = vm::retry,
                modifier = Modifier.padding(padding),
            )
            ui.fileSize == 0L -> AppEmptyState(
                icon = AppIcons.File,
                title = stringResource(R.string.hex_empty),
                modifier = Modifier.padding(padding),
            )
            else -> BoxWithConstraints(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
            ) {
                val scrollbarReservePx = with(density) { 28.dp.roundToPx() }
                val horizontalPadPx = with(density) { 16.dp.roundToPx() }
                val availablePx = (constraints.maxWidth - scrollbarReservePx - horizontalPadPx).coerceAtLeast(1)
                val autoFits16 = sample16WidthPx <= availablePx
                val effectiveBytesPerRow = when (bytesMode) {
                    HexBytesMode.AUTO -> if (autoFits16) 16 else 8
                    HexBytesMode.EIGHT -> 8
                    HexBytesMode.SIXTEEN -> 16
                }
                val neededWidthPx = if (effectiveBytesPerRow == 16) sample16WidthPx else sample8WidthPx
                val needsHorizontalScroll = neededWidthPx > availablePx
                LaunchedEffect(effectiveBytesPerRow) {
                    vm.onBytesPerRowChanged(effectiveBytesPerRow)
                }
                LaunchedEffect(Unit) {
                    vm.restoreScrollToAnchorIfReset(listState.firstVisibleItemIndex, effectiveBytesPerRow)
                }
                val scrollReq = ui.pendingScrollRequest
                LaunchedEffect(scrollReq, ui.windowRowCount) {
                    if (scrollReq != null && ui.windowRowCount > 0) {
                        val safeIdx = scrollReq.localRow.coerceIn(0, ui.windowRowCount - 1)
                        listState.scrollToItem(safeIdx)
                        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: safeIdx
                        vm.consumeScrollRequest(scrollReq.token, safeIdx, lastVisible, effectiveBytesPerRow)
                    }
                }
                LaunchedEffect(listState, ui.windowStartRow, ui.fileSize, effectiveBytesPerRow) {
                    snapshotFlow {
                        val first = listState.firstVisibleItemIndex
                        val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: first
                        first to last
                    }
                        .distinctUntilChanged()
                        .collect { (first, last) ->
                            vm.onViewportChanged(first, last, effectiveBytesPerRow)
                        }
                }
                val contentBottomPad = if (ui.selectedOffset != null) 16.dp else 48.dp
                val hScroll = rememberScrollState()
                val listModifier = if (needsHorizontalScroll) {
                    Modifier
                        .fillMaxHeight()
                        .padding(end = 24.dp)
                        .horizontalScroll(hScroll)
                        .width(with(density) { (neededWidthPx + horizontalPadPx).toDp() })
                } else {
                    Modifier
                        .fillMaxSize()
                        .padding(end = 24.dp)
                }
                val selectedOffset = ui.selectedOffset
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = listModifier,
                        contentPadding = PaddingValues(
                            start = 8.dp,
                            end = 8.dp,
                            top = 4.dp,
                            bottom = contentBottomPad,
                        ),
                    ) {
                        items(
                            count = ui.windowRowCount,
                            key = { localIdx -> ui.windowStartRow + localIdx },
                            contentType = { 0 },
                        ) { localIdx ->
                            val globalRow = ui.windowStartRow + localIdx
                            val rowData = vm.peekRow(
                                globalRow = globalRow,
                                bytesPerRow = effectiveBytesPerRow,
                                offsetDigits = ui.offsetDigits,
                                blockEpoch = ui.blockEpoch,
                            )
                            val rowOffset = globalRow * effectiveBytesPerRow
                            val selectedColInRow = if (selectedOffset != null &&
                                selectedOffset >= rowOffset &&
                                selectedOffset < rowOffset + effectiveBytesPerRow
                            ) {
                                (selectedOffset - rowOffset).toInt()
                            } else {
                                -1
                            }
                            HexRowItem(
                                rowOffset = rowOffset,
                                bytesPerRow = effectiveBytesPerRow,
                                offsetDigits = ui.offsetDigits,
                                rowData = rowData,
                                selectedColInRow = selectedColInRow,
                                rowStyle = rowStyle,
                                charWidthDp = charWidthDp,
                                onSelectByte = vm::selectByte,
                            )
                        }
                    }
                    HexFastScrollbar(
                        listState = listState,
                        windowStartRow = ui.windowStartRow,
                        totalRows = ui.totalRows,
                        bytesPerRow = effectiveBytesPerRow,
                        offsetDigits = ui.offsetDigits,
                        fileSize = ui.fileSize,
                        onScrubFraction = vm::jumpToFraction,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }

    if (goToOpen) {
        GoToOffsetDialog(
            fileSize = ui.fileSize,
            offsetDigits = ui.offsetDigits,
            onValidateAndJump = { input, defaultHex ->
                vm.parseAndJumpOffset(input, defaultHex)
            },
            onDismiss = { goToOpen = false },
        )
    }
}

@Composable
private fun HexSearchBarSlot(vm: HexViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val progressPct by vm.searchProgressPct.collectAsStateWithLifecycle()
    if (ui.searchOpen && !ui.loading && !ui.readError && ui.fileSize > 0L) {
        HexSearchBar(
            hexMode = ui.searchHexMode,
            query = ui.searchQuery,
            searching = ui.searching,
            progressPct = progressPct,
            invalidInput = ui.searchInvalidInput,
            hasLastMatch = ui.lastFoundOffset != null,
            onModeChange = vm::setSearchMode,
            onQueryChange = vm::updateSearchQuery,
            onFind = { vm.find(next = false) },
            onFindNext = { vm.find(next = true) },
            onCancel = vm::cancelSearch,
            onClose = vm::closeSearch,
        )
    }
}

@Composable
private fun HexRowItem(
    rowOffset: Long,
    bytesPerRow: Int,
    offsetDigits: Int,
    rowData: com.fmanager.org.data.HexRow?,
    selectedColInRow: Int,
    rowStyle: TextStyle,
    charWidthDp: Dp,
    onSelectByte: (Long) -> Unit,
) {
    val selectedBg = MaterialTheme.colorScheme.primaryContainer
    val selectedFg = MaterialTheme.colorScheme.onPrimaryContainer
    val offsetColor = MaterialTheme.colorScheme.primary
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val offsetText = rowData?.offsetText ?: HexFormatter.formatOffset(rowOffset, offsetDigits)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = offsetText,
            style = rowStyle,
            color = offsetColor,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(charWidthDp * 2))
        if (rowData == null) {
            Text(
                text = "··",
                style = rowStyle,
                color = mutedColor,
                maxLines = 1,
            )
        } else {
            val bytesCount = rowData.byteHexes.size
            for (i in 0 until bytesPerRow) {
                if (i > 0) {
                    Spacer(Modifier.width(if (bytesPerRow == 16 && i == 8) charWidthDp * 2 else charWidthDp))
                }
                if (i < bytesCount) {
                    val isSel = i == selectedColInRow
                    Text(
                        text = rowData.byteHexes[i],
                        style = rowStyle,
                        color = if (isSel) selectedFg else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (isSel) selectedBg else Color.Transparent)
                            .clickable { onSelectByte(rowOffset + i) }
                            .padding(vertical = 2.dp),
                    )
                } else {
                    Spacer(Modifier.width(charWidthDp * 2))
                }
            }
            Spacer(Modifier.width(charWidthDp * 2))
            val asciiAnnotated: AnnotatedString = remember(
                rowData.asciiText,
                selectedColInRow,
                selectedBg,
                selectedFg,
            ) {
                if (selectedColInRow !in rowData.asciiText.indices) {
                    AnnotatedString(rowData.asciiText)
                } else {
                    buildAnnotatedString {
                        append(rowData.asciiText)
                        addStyle(
                            style = SpanStyle(
                                background = selectedBg,
                                color = selectedFg,
                            ),
                            start = selectedColInRow,
                            end = selectedColInRow + 1,
                        )
                    }
                }
            }
            Text(
                text = asciiAnnotated,
                style = rowStyle,
                color = mutedColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun HexFastScrollbar(
    listState: LazyListState,
    windowStartRow: Long,
    totalRows: Long,
    bytesPerRow: Int,
    offsetDigits: Int,
    fileSize: Long,
    onScrubFraction: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (totalRows <= 1L) return
    var trackHeightPx by remember { mutableIntStateOf(1) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val listFraction by remember(listState, windowStartRow, totalRows) {
        computedStateOf {
            val globalRow = windowStartRow + listState.firstVisibleItemIndex
            (globalRow.toDouble() / (totalRows - 1L).coerceAtLeast(1L).toDouble())
                .toFloat()
                .coerceIn(0f, 1f)
        }
    }
    val activeFraction = if (dragging) dragFraction else listFraction
    val thumbHeightDp = 44.dp
    val density = LocalDensity.current
    val thumbHeightPx = with(density) { thumbHeightDp.roundToPx() }
    val usableRangePx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1)
    val thumbTopPx = (activeFraction * usableRangePx).roundToInt()

    Box(
        modifier = modifier
            .width(48.dp)
            .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1) }
            .pointerInput(totalRows) {
                detectTapGestures { pos ->
                    val frac = ((pos.y - thumbHeightPx / 2f) / usableRangePx.toFloat()).coerceIn(0f, 1f)
                    onScrubFraction(frac.toDouble())
                }
            }
            .pointerInput(totalRows) {
                detectVerticalDragGestures(
                    onDragStart = { pos ->
                        dragging = true
                        dragFraction = ((pos.y - thumbHeightPx / 2f) / usableRangePx.toFloat()).coerceIn(0f, 1f)
                        onScrubFraction(dragFraction.toDouble())
                    },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        dragFraction = ((change.position.y - thumbHeightPx / 2f) / usableRangePx.toFloat())
                            .coerceIn(0f, 1f)
                        onScrubFraction(dragFraction.toDouble())
                    },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                )
            },
    ) {
        if (dragging) {
            val previewRow = ((totalRows - 1L).toDouble() * dragFraction).roundToLong()
            val previewOffset = (previewRow * bytesPerRow).coerceIn(0L, (fileSize - 1L).coerceAtLeast(0L))
            val pct = (dragFraction * 100f).roundToInt()
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = -with(density) { 40.dp.roundToPx() }, y = thumbTopPx) },
            ) {
                Text(
                    text = "0x${HexFormatter.formatOffset(previewOffset, offsetDigits)} ($pct%)",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = JetBrainsMonoFamily,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 4.dp)
                .offset { IntOffset(x = 0, y = thumbTopPx) }
                .width(if (dragging) 8.dp else 5.dp)
                .height(thumbHeightDp)
                .clip(RoundedCornerShape(4.dp))
                .background(
                    if (dragging) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
                ),
        )
    }
}

@Composable
private fun HexSearchBar(
    hexMode: Boolean,
    query: String,
    searching: Boolean,
    progressPct: Int,
    invalidInput: Boolean,
    hasLastMatch: Boolean,
    onModeChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onFind: () -> Unit,
    onFindNext: () -> Unit,
    onCancel: () -> Unit,
    onClose: () -> Unit,
) {
    val queryState = rememberTextFieldState(initialText = query)
    val latestQuery by rememberUpdatedState(query)

    LaunchedEffect(Unit) {
        snapshotFlow { queryState.text.toString() }
            .distinctUntilChanged()
            .collect { q ->
                if (q != latestQuery) onQueryChange(q)
            }
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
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
                    state = queryState,
                    placeholder = {
                        Text(
                            stringResource(
                                if (hexMode) R.string.hex_search_hex_hint else R.string.hex_search_ascii_hint,
                            ),
                        )
                    },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    isError = invalidInput,
                    supportingText = if (invalidInput) {
                        { Text(stringResource(R.string.hex_search_invalid_hex)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { if (!searching && queryState.text.isNotBlank()) onFind() },
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_close),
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
                FilterChip(
                    selected = hexMode,
                    onClick = { onModeChange(true) },
                    shape = RoundedCornerShape(50),
                    label = { Text(stringResource(R.string.hex_search_mode_hex)) },
                )
                FilterChip(
                    selected = !hexMode,
                    onClick = { onModeChange(false) },
                    shape = RoundedCornerShape(50),
                    label = { Text(stringResource(R.string.hex_search_mode_text)) },
                )
                Spacer(Modifier.weight(1f))
                if (searching) {
                    Text(
                        text = stringResource(R.string.hex_search_progress, progressPct),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    TextButton(onClick = onCancel) {
                        Text(stringResource(R.string.action_cancel))
                    }
                } else {
                    TextButton(
                        onClick = onFind,
                        enabled = queryState.text.isNotBlank(),
                    ) {
                        Text(stringResource(R.string.hex_search_find))
                    }
                    TextButton(
                        onClick = onFindNext,
                        enabled = queryState.text.isNotBlank() || hasLastMatch,
                    ) {
                        Text(stringResource(R.string.hex_search_next))
                    }
                }
            }
            if (searching) {
                LinearProgressIndicator(
                    progress = { (progressPct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun ByteInspectorPanel(
    inspection: ByteInspection,
    offsetDigits: Int,
    littleEndian: Boolean,
    canStepPrev: Boolean,
    canStepNext: Boolean,
    onStepPrev: () -> Unit,
    onStepNext: () -> Unit,
    onToggleEndian: () -> Unit,
    onCopy: (String) -> Unit,
    onClose: () -> Unit,
) {
    val bottomInsets = WindowInsets.navigationBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    val offsetHex = HexFormatter.formatOffset(inspection.offset, offsetDigits)
    val offsetTitle = stringResource(R.string.hex_inspect_offset, offsetHex, inspection.offset)

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(bottomInsets),
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onStepPrev, enabled = canStepPrev) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.hex_prev_byte),
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = AppDimens.MinTouchTarget)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onCopy("0x$offsetHex") }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = offsetTitle,
                        fontFamily = JetBrainsMonoFamily,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onStepNext, enabled = canStepNext) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.hex_next_byte),
                    )
                }
                FilterChip(
                    selected = littleEndian,
                    onClick = onToggleEndian,
                    shape = RoundedCornerShape(50),
                    label = {
                        Text(
                            stringResource(if (littleEndian) R.string.hex_endian_le else R.string.hex_endian_be),
                        )
                    },
                )
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.hex_close_inspector),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 176.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                InspectorPairRow("Int8", inspection.int8, "UInt8", inspection.uint8, onCopy)
                InspectorPairRow("Int16", inspection.int16, "UInt16", inspection.uint16, onCopy)
                InspectorPairRow("Int32", inspection.int32, "UInt32", inspection.uint32, onCopy)
                InspectorPairRow("Int64", inspection.int64, "UInt64", inspection.uint64, onCopy)
                InspectorPairRow("Float", inspection.float32, "Double", inspection.float64, onCopy)
                InspectorCell(
                    label = "UTF-8",
                    value = inspection.utf8,
                    onCopy = onCopy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun InspectorPairRow(
    leftLabel: String,
    leftValue: String,
    rightLabel: String,
    rightValue: String,
    onCopy: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        InspectorCell(leftLabel, leftValue, onCopy, Modifier.weight(1f))
        InspectorCell(rightLabel, rightValue, onCopy, Modifier.weight(1f))
    }
}

@Composable
private fun InspectorCell(
    label: String,
    value: String,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val missing = stringResource(R.string.hex_missing_value)
    Row(
        modifier = modifier
            .heightIn(min = AppDimens.MinTouchTarget)
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = value != missing) { onCopy(value) }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(56.dp),
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFamily,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GoToOffsetDialog(
    fileSize: Long,
    offsetDigits: Int,
    onValidateAndJump: (input: String, defaultHex: Boolean) -> OffsetParseResult,
    onDismiss: () -> Unit,
) {
    val inputState = rememberTextFieldState()
    var hexMode by rememberSaveable { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val maxOffset = (fileSize - 1L).coerceAtLeast(0L)
    val maxHex = remember(maxOffset, offsetDigits) {
        HexFormatter.formatOffset(maxOffset, 1)
    }
    val errInvalid = stringResource(R.string.hex_offset_invalid)
    val errOutOfRange = stringResource(R.string.hex_offset_out_of_range, maxHex)

    LaunchedEffect(Unit) {
        snapshotFlow { inputState.text.toString() }
            .distinctUntilChanged()
            .collect { errorMsg = null }
    }

    val submit: () -> Unit = {
        when (onValidateAndJump(inputState.text.toString(), hexMode)) {
            is OffsetParseResult.Valid -> onDismiss()
            OffsetParseResult.Empty, OffsetParseResult.InvalidFormat -> errorMsg = errInvalid
            is OffsetParseResult.OutOfRange -> errorMsg = errOutOfRange
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hex_goto_offset)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.hex_goto_range, maxHex),
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = hexMode,
                        onClick = { hexMode = true; errorMsg = null },
                        shape = RoundedCornerShape(50),
                        label = { Text(stringResource(R.string.hex_mode_hex)) },
                    )
                    FilterChip(
                        selected = !hexMode,
                        onClick = { hexMode = false; errorMsg = null },
                        shape = RoundedCornerShape(50),
                        label = { Text(stringResource(R.string.hex_mode_dec)) },
                    )
                }
                OutlinedTextField(
                    state = inputState,
                    label = {
                        Text(
                            stringResource(
                                if (hexMode) R.string.hex_goto_hint else R.string.hex_goto_hint_dec,
                            ),
                        )
                    },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    isError = errorMsg != null,
                    supportingText = errorMsg?.let { msg -> { Text(msg) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    onKeyboardAction = { submit() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = submit) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText("hex", text))
    Toast.makeText(context, R.string.hex_copy_value, Toast.LENGTH_SHORT).show()
}
package com.fmanager.org.ui.browser

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDateRangePickerState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.fmanager.org.R
import com.fmanager.org.data.BrowserCategory
import com.fmanager.org.data.BrowserDatePreset
import com.fmanager.org.data.BrowserFilterState
import com.fmanager.org.data.BrowserSizePreset
import com.fmanager.org.data.BrowserSort
import com.fmanager.org.data.BrowserTypeFilter
import com.fmanager.org.data.BrowserViewMode
import com.fmanager.org.ui.components.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private val SheetTopShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewSortSheet(
    currentSort: BrowserSort,
    currentViewMode: BrowserViewMode,
    showHidden: Boolean,
    onSelectSort: (BrowserSort) -> Unit,
    onToggleViewMode: () -> Unit,
    onToggleShowHidden: (Boolean) -> Unit,
    onRefresh: () -> Unit,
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = SheetTopShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(bottomInsets)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.view_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
            BrowserSort.entries.forEach { sort ->
                val selected = sort == currentSort
                SheetActionRow(
                    icon = if (selected) Icons.Filled.Check else Icons.AutoMirrored.Filled.Sort,
                    label = sortLabel(sort),
                    highlighted = selected,
                    onClick = { hideThen { onSelectSort(sort) } },
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            SheetActionRow(
                icon = if (currentViewMode == BrowserViewMode.LIST) {
                    Icons.Filled.GridView
                } else {
                    Icons.AutoMirrored.Filled.ViewList
                },
                label = stringResource(
                    if (currentViewMode == BrowserViewMode.LIST) R.string.view_grid else R.string.view_list,
                ),
                onClick = { hideThen(onToggleViewMode) },
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable(role = Role.Switch) { onToggleShowHidden(!showHidden) }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (showHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = stringResource(R.string.settings_hidden),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = showHidden, onCheckedChange = null)
            }
            SheetActionRow(
                icon = Icons.Filled.Refresh,
                label = stringResource(R.string.top_refresh),
                onClick = { hideThen(onRefresh) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateNewSheet(
    folderName: String,
    onCreateFolder: () -> Unit,
    onCreateFile: () -> Unit,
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = SheetTopShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(bottomInsets)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.create_new_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Text(
                text = stringResource(R.string.create_new_desc, folderName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
            SheetActionRow(
                icon = AppIcons.Folder,
                label = stringResource(R.string.action_new_folder),
                onClick = { hideThen(onCreateFolder) },
            )
            SheetActionRow(
                icon = Icons.AutoMirrored.Filled.NoteAdd,
                label = stringResource(R.string.action_new_file),
                onClick = { hideThen(onCreateFile) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(
    filter: BrowserFilterState,
    matchingCount: Int,
    onUpdateFilter: (BrowserFilterState) -> Unit,
    onResetFilter: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val latestFilter by rememberUpdatedState(filter)
    val minKbState = rememberTextFieldState(
        initialText = filter.minSizeBytes?.let { (it / 1024L).toString() }.orEmpty(),
    )
    val maxKbState = rememberTextFieldState(
        initialText = filter.maxSizeBytes?.let { (it / 1024L).toString() }.orEmpty(),
    )
    var sizeError by remember { mutableStateOf(false) }
    var datePickerOpen by remember { mutableStateOf(false) }
    val locale = LocalLocale.current.platformLocale
    val dateFormatter = remember(locale) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    }
    val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)

    LaunchedEffect(Unit) {
        snapshotFlow {
            minKbState.text.toString().trim() to maxKbState.text.toString().trim()
        }
            .distinctUntilChanged()
            .collect { (minRaw, maxRaw) ->
                val minBytes = parseSizeKb(minRaw)
                val maxBytes = parseSizeKb(maxRaw)
                val badMin = minRaw.isNotEmpty() && minBytes == null
                val badMax = maxRaw.isNotEmpty() && maxBytes == null
                val reversed = minBytes != null && maxBytes != null && minBytes > maxBytes
                sizeError = badMin || badMax || reversed
                if (!badMin && !badMax) {
                    val cur = latestFilter
                    if (cur.minSizeBytes != minBytes || cur.maxSizeBytes != maxBytes) {
                        onUpdateFilter(
                            cur.copy(
                                minSizeBytes = minBytes,
                                maxSizeBytes = maxBytes,
                            ),
                        )
                    }
                }
            }
    }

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
                text = stringResource(R.string.filter_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Text(
                text = stringResource(R.string.filter_sheet_desc),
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
                FilterSectionHeader(stringResource(R.string.filter_type))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BrowserTypeFilter.entries.forEach { type ->
                        FilterChip(
                            selected = filter.typeFilter == type,
                            onClick = { onUpdateFilter(filter.copy(typeFilter = type)) },
                            label = { Text(typeLabel(type)) },
                        )
                    }
                }

                FilterSectionHeader(stringResource(R.string.filter_category))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BrowserCategory.entries.forEach { cat ->
                        val selected = cat in filter.categories
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val next = if (selected) filter.categories - cat else filter.categories + cat
                                onUpdateFilter(filter.copy(categories = next))
                            },
                            label = { Text(categoryLabel(cat)) },
                        )
                    }
                }

                FilterSectionHeader(stringResource(R.string.filter_size))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val noCustomSize = minKbState.text.isEmpty() && maxKbState.text.isEmpty()
                    BrowserSizePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = noCustomSize && filter.sizePreset == preset,
                            onClick = {
                                minKbState.clearText()
                                maxKbState.clearText()
                                sizeError = false
                                onUpdateFilter(
                                    filter.copy(
                                        sizePreset = preset,
                                        minSizeBytes = null,
                                        maxSizeBytes = null,
                                    ),
                                )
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
                        text = stringResource(R.string.filter_size_invalid),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                FilterSectionHeader(stringResource(R.string.filter_date))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val noCustomDate = filter.fromEpochDay == null && filter.toEpochDay == null
                    BrowserDatePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = noCustomDate && filter.datePreset == preset,
                            onClick = {
                                onUpdateFilter(
                                    filter.copy(
                                        datePreset = preset,
                                        fromEpochDay = null,
                                        toEpochDay = null,
                                    ),
                                )
                            },
                            label = { Text(datePresetLabel(preset)) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val customDateLabel = formatDateRangeLabel(
                        fromDay = filter.fromEpochDay,
                        toDay = filter.toEpochDay,
                        formatter = dateFormatter,
                    )
                    OutlinedButton(
                        onClick = { datePickerOpen = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DateRange,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = customDateLabel ?: stringResource(R.string.filter_date_pick),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (customDateLabel != null) {
                        IconButton(
                            onClick = {
                                onUpdateFilter(
                                    filter.copy(fromEpochDay = null, toEpochDay = null),
                                )
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.filter_date_clear),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Text(
                text = pluralStringResource(
                    R.plurals.filter_matches_count,
                    matchingCount,
                    matchingCount,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    onClick = {
                        minKbState.clearText()
                        maxKbState.clearText()
                        sizeError = false
                        onResetFilter()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.filter_reset))
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.filter_done))
                }
            }
        }
    }

    if (datePickerOpen) {
        val initStartMillis = filter.fromEpochDay?.let {
            LocalDate.ofEpochDay(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val initEndMillis = filter.toEpochDay?.let {
            LocalDate.ofEpochDay(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val rangeState = rememberDateRangePickerState(
            initialSelectedStartDateMillis = initStartMillis,
            initialSelectedEndDateMillis = initEndMillis,
        )
        DatePickerDialog(
            onDismissRequest = { datePickerOpen = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val startDay = rangeState.selectedStartDateMillis?.let {
                            Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                        }
                        val endDay = rangeState.selectedEndDateMillis?.let {
                            Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                        }
                        onUpdateFilter(
                            filter.copy(
                                datePreset = BrowserDatePreset.ALL,
                                fromEpochDay = startDay,
                                toEpochDay = endDay ?: startDay,
                            ),
                        )
                        datePickerOpen = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { datePickerOpen = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        ) {
            DateRangePicker(
                state = rangeState,
                showModeToggle = true,
                modifier = Modifier.heightIn(max = 480.dp),
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (highlighted) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FilterSectionHeader(text: String) {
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
private fun sortLabel(sort: BrowserSort): String = stringResource(
    when (sort) {
        BrowserSort.NAME -> R.string.sort_name
        BrowserSort.DATE -> R.string.sort_date
        BrowserSort.SIZE -> R.string.sort_size
        BrowserSort.TYPE -> R.string.sort_type
    },
)

@Composable
private fun typeLabel(type: BrowserTypeFilter): String = stringResource(
    when (type) {
        BrowserTypeFilter.ALL -> R.string.search_type_all
        BrowserTypeFilter.DIRS_ONLY -> R.string.search_type_dirs
        BrowserTypeFilter.FILES_ONLY -> R.string.search_type_files
    },
)

@Composable
private fun categoryLabel(category: BrowserCategory): String = stringResource(
    when (category) {
        BrowserCategory.DOC -> R.string.filter_doc
        BrowserCategory.DATA -> R.string.filter_data
        BrowserCategory.CODE -> R.string.filter_code
        BrowserCategory.MEDIA -> R.string.filter_media
        BrowserCategory.ARCHIVE -> R.string.filter_archive
        BrowserCategory.APP -> R.string.filter_apk
    },
)

@Composable
private fun sizePresetLabel(preset: BrowserSizePreset): String = stringResource(
    when (preset) {
        BrowserSizePreset.ALL -> R.string.filter_all
        BrowserSizePreset.SMALL -> R.string.filter_size_small
        BrowserSizePreset.MEDIUM -> R.string.filter_size_medium
        BrowserSizePreset.LARGE -> R.string.filter_size_large
        BrowserSizePreset.XLARGE -> R.string.filter_size_xlarge
    },
)

@Composable
private fun datePresetLabel(preset: BrowserDatePreset): String = stringResource(
    when (preset) {
        BrowserDatePreset.ALL -> R.string.filter_all
        BrowserDatePreset.TODAY -> R.string.filter_date_today
        BrowserDatePreset.LAST_7_DAYS -> R.string.filter_date_7d
        BrowserDatePreset.LAST_30_DAYS -> R.string.filter_date_30d
    },
)

private fun parseSizeKb(raw: String): Long? {
    if (raw.isEmpty()) return null
    val kb = raw.toLongOrNull() ?: return null
    if (kb < 0L || kb > Long.MAX_VALUE / 1024L) return null
    return kb * 1024L
}

private fun formatDateRangeLabel(
    fromDay: Long?,
    toDay: Long?,
    formatter: DateTimeFormatter,
): String? {
    if (fromDay == null && toDay == null) return null
    val from = fromDay?.let { LocalDate.ofEpochDay(it).format(formatter) }
    val to = toDay?.let { LocalDate.ofEpochDay(it).format(formatter) }
    return when {
        from != null && to != null && from != to -> "$from – $to"
        from != null -> from
        else -> to
    }
}

suspend fun shareFilesWithSystem(context: Context, files: List<File>) {
    val appContext = context.applicationContext
    val payload = withContext(Dispatchers.IO) {
        val regularFiles = files.filter { it.isFile }
        if (regularFiles.isEmpty()) return@withContext null
        val authority = "${appContext.packageName}.fileprovider"
        val mimeMap = MimeTypeMap.getSingleton()
        val uris = ArrayList<Uri>(regularFiles.size)
        val mimes = ArrayList<String>(regularFiles.size)
        for (file in regularFiles) {
            try {
                uris.add(FileProvider.getUriForFile(appContext, authority, file))
                val mime = mimeMap.getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT)) ?: "*/*"
                mimes.add(mime)
            } catch (_: IllegalArgumentException) {
            }
        }
        if (uris.isEmpty()) null else uris to mimes
    }
    if (payload == null) {
        Toast.makeText(context, R.string.open_error, Toast.LENGTH_SHORT).show()
        return
    }
    val (uris, mimes) = payload
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND)
            .setType(mimes[0])
            .putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        val commonMime = if (mimes.distinct().size == 1) mimes[0] else "*/*"
        Intent(Intent.ACTION_SEND_MULTIPLE)
            .setType(commonMime)
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    try {
        context.startActivity(Intent.createChooser(intent, null))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.open_error, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.open_error, Toast.LENGTH_SHORT).show()
    }
}
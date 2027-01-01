package app.kestrel.browser.ui.library

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kestrel.browser.R
import app.kestrel.browser.core.url.UrlClassifier
import app.kestrel.browser.data.db.BookmarkEntity
import app.kestrel.browser.data.db.HistoryEntity

enum class LibrarySegment {
    BOOKMARKS,
    HISTORY,
}

@Composable
fun LibrarySheet(
    selectedSegment: LibrarySegment,
    bookmarks: List<BookmarkEntity>,
    historyEntries: List<HistoryEntity>,
    isPrivateSession: Boolean,
    onSelectSegment: (LibrarySegment) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onDeleteHistoryEntry: (Long) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdropInteraction = remember { MutableInteractionSource() }
    val searchState = rememberTextFieldState()
    val query = searchState.text.toString().trim()
    val privateIme by rememberUpdatedState(isPrivateSession)

    val filteredBookmarks = remember(bookmarks, query) {
        if (query.isEmpty()) {
            bookmarks
        } else {
            bookmarks.filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.url.contains(query, ignoreCase = true)
            }
        }
    }

    val filteredHistory = remember(historyEntries, query) {
        if (query.isEmpty()) {
            historyEntries
        } else {
            historyEntries.filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.url.contains(query, ignoreCase = true) ||
                    it.displayHost.contains(query, ignoreCase = true)
            }
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = backdropInteraction,
                indication = null,
                onClick = {},
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.library_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.library_cd_close),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxSize(),
                ) {
                    val segments = listOf(
                        LibrarySegment.BOOKMARKS to stringResource(R.string.library_tab_bookmarks, bookmarks.size),
                        LibrarySegment.HISTORY to stringResource(R.string.library_tab_history, historyEntries.size),
                    )

                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        segments.forEachIndexed { index, (segment, label) ->
                            SegmentedButton(
                                selected = selectedSegment == segment,
                                onClick = { onSelectSegment(segment) },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = segments.size,
                                ),
                                icon = {
                                    Icon(
                                        painter = painterResource(
                                            if (segment == LibrarySegment.BOOKMARKS) {
                                                R.drawable.ic_bookmark
                                            } else {
                                                R.drawable.ic_history
                                            },
                                        ),
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(
                                    text = label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Kotak pencarian lokal in-memory (tanpa network request)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )

                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (searchState.text.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.library_search_hint),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                InterceptPlatformTextInput(
                                    interceptor = { request, nextHandler ->
                                        val wrapped = if (privateIme) {
                                            PlatformTextInputMethodRequest { outAttributes ->
                                                request.createInputConnection(outAttributes).also {
                                                    outAttributes.imeOptions =
                                                        outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                                                }
                                            }
                                        } else {
                                            request
                                        }
                                        nextHandler.startInputMethod(wrapped)
                                    },
                                ) {
                                    BasicTextField(
                                        state = searchState,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        keyboardOptions = KeyboardOptions(
                                            imeAction = ImeAction.Search,
                                            autoCorrectEnabled = false,
                                        ),
                                        lineLimits = TextFieldLineLimits.SingleLine,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }

                            if (searchState.text.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchState.clearText() },
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_close),
                                        contentDescription = stringResource(R.string.library_search_cd_clear),
                                    )
                                }
                            }
                        }
                    }

                    if (selectedSegment == LibrarySegment.HISTORY) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_shield),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.library_private_history_notice),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )

                    when (selectedSegment) {
                        LibrarySegment.BOOKMARKS -> {
                            if (filteredBookmarks.isEmpty()) {
                                LibraryEmptyState(
                                    message = stringResource(
                                        if (query.isEmpty()) {
                                            R.string.library_empty_bookmarks
                                        } else {
                                            R.string.library_empty_search
                                        },
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                LazyColumn(
                                    contentPadding = PaddingValues(vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                ) {
                                    items(
                                        items = filteredBookmarks,
                                        key = { "bm_${it.id}" },
                                    ) { bookmark ->
                                        val displayHost = remember(bookmark.url) {
                                            UrlClassifier.parseUrlInfo(bookmark.url)?.displayHost
                                                ?: bookmark.url
                                        }
                                        LibraryEntryRow(
                                            title = bookmark.title,
                                            subtitle = displayHost,
                                            onClick = { onOpenUrl(bookmark.url) },
                                            onDelete = { onDeleteBookmark(bookmark.id) },
                                        )
                                    }
                                }
                            }
                        }
                        LibrarySegment.HISTORY -> {
                            if (filteredHistory.isEmpty()) {
                                LibraryEmptyState(
                                    message = stringResource(
                                        if (query.isEmpty()) {
                                            R.string.library_empty_history
                                        } else {
                                            R.string.library_empty_search
                                        },
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                LazyColumn(
                                    contentPadding = PaddingValues(vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                ) {
                                    items(
                                        items = filteredHistory,
                                        key = { "hi_${it.id}" },
                                    ) { entry ->
                                        LibraryEntryRow(
                                            title = entry.title,
                                            subtitle = stringResource(
                                                R.string.library_visit_count_format,
                                                entry.displayHost,
                                                entry.visitCount,
                                            ),
                                            onClick = { onOpenUrl(entry.url) },
                                            onDelete = { onDeleteHistoryEntry(entry.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryEntryRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        IconButton(
            onClick = onDelete,
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_delete),
                contentDescription = stringResource(R.string.library_cd_delete_item, title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LibraryEmptyState(
    message: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
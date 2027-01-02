package app.kestrel.browser.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kestrel.browser.R
import app.kestrel.browser.core.model.ReaderArticle
import app.kestrel.browser.core.model.ReaderBlock
import app.kestrel.browser.core.model.ReaderBlockType

private const val MIN_READER_FONT_SP = 14
private const val MAX_READER_FONT_SP = 26
private const val DEFAULT_READER_FONT_SP = 18
private const val READER_FONT_STEP_SP = 2

/**
 * Layar baca native Compose untuk Reader Mode.
 *
 * Invarian:
 * - Nol WebView kedua, nol HTML/innerHTML: seluruh blok dirender sebagai [Text] biasa.
 * - Artikel 100% RAM per-tab; preferensi font/ukuran di sini juga RAM-only (state composable).
 * - Menghormati tema aktif (Light/Dark/AMOLED/Private) lewat MaterialTheme; FLAG_SECURE
 *   untuk tab privat tetap dikelola MainActivity dan sengaja tidak disentuh di sini.
 * - Tanpa @OptIn(ExperimentalMaterial3Api::class) dan tanpa mengunci orientasi layar.
 */
@Composable
fun ReaderModeOverlay(
    article: ReaderArticle,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdropInteraction = remember { MutableInteractionSource() }
    var useSerif by remember(article.sourceUrl) { mutableStateOf(false) }
    var fontSizeSp by remember(article.sourceUrl) { mutableStateOf(DEFAULT_READER_FONT_SP) }
    val fontFamily = if (useSerif) FontFamily.Serif else FontFamily.SansSerif
    val bodyStyle = TextStyle(
        fontFamily = fontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * 1.6f).sp,
        letterSpacing = 0.sp,
    )
    val readerToggleFontDescription = stringResource(R.string.reader_cd_toggle_font)
    val readerDecreaseFontDescription = stringResource(R.string.reader_cd_decrease_font)
    val readerIncreaseFontDescription = stringResource(R.string.reader_cd_increase_font)
    val metaLine = listOfNotNull(article.byline, article.siteName).joinToString(" • ")
    val readingInfo = stringResource(
        R.string.reader_read_time_format,
        article.estimatedReadMinutes,
    ) + " • " + stringResource(R.string.reader_word_count_format, article.wordCount)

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
            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.reader_cd_close),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.reader_title),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = article.host,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(
                        onClick = { useSerif = !useSerif },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (useSerif) R.string.reader_font_serif else R.string.reader_font_sans,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            modifier = Modifier.semantics {
                                contentDescription = readerToggleFontDescription
                            },
                        )
                    }
                    TextButton(
                        onClick = {
                            fontSizeSp = (fontSizeSp - READER_FONT_STEP_SP)
                                .coerceAtLeast(MIN_READER_FONT_SP)
                        },
                        enabled = fontSizeSp > MIN_READER_FONT_SP,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Text(
                            text = "A-",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.semantics {
                                contentDescription = readerDecreaseFontDescription
                            },
                        )
                    }
                    TextButton(
                        onClick = {
                            fontSizeSp = (fontSizeSp + READER_FONT_STEP_SP)
                                .coerceAtMost(MAX_READER_FONT_SP)
                        },
                        enabled = fontSizeSp < MAX_READER_FONT_SP,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Text(
                            text = "A+",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.semantics {
                                contentDescription = readerIncreaseFontDescription
                            },
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                SelectionContainer {
                    LazyColumn(
                        modifier = Modifier
                            .widthIn(max = 680.dp)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = 16.dp,
                            bottom = 32.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "reader_header") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = article.title,
                                    style = TextStyle(
                                        fontFamily = fontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = (fontSizeSp + 8).sp,
                                        lineHeight = (fontSizeSp + 14).sp,
                                        letterSpacing = 0.sp,
                                    ),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.semantics { heading() },
                                )
                                if (metaLine.isNotEmpty()) {
                                    Text(
                                        text = metaLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    text = readingInfo,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                        itemsIndexed(
                            items = article.blocks,
                            key = { index, _ -> "reader_block_$index" },
                        ) { _, block ->
                            ReaderBlockContent(block = block, bodyStyle = bodyStyle)
                        }
                    }
                }
            }
        }
    }
}

/** Indikator halus saat ekstraksi artikel berlangsung (di atas area konten browser). */
@Composable
fun ReaderModeLoadingIndicator(modifier: Modifier = Modifier) {
    val description = stringResource(R.string.reader_loading)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 3.dp,
        modifier = modifier.semantics { contentDescription = description },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ReaderBlockContent(
    block: ReaderBlock,
    bodyStyle: TextStyle,
) {
    when (block.type) {
        ReaderBlockType.HEADING_2 -> Text(
            text = block.text,
            style = bodyStyle.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = bodyStyle.fontSize * 1.35f,
                lineHeight = bodyStyle.lineHeight * 1.3f,
            ),
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { heading() },
        )
        ReaderBlockType.HEADING_3 -> Text(
            text = block.text,
            style = bodyStyle.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = bodyStyle.fontSize * 1.15f,
                lineHeight = bodyStyle.lineHeight * 1.15f,
            ),
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { heading() },
        )
        ReaderBlockType.PARAGRAPH -> Text(
            text = block.text,
            style = bodyStyle,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.fillMaxWidth(),
        )
        ReaderBlockType.LIST_ITEM -> Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "•",
                style = bodyStyle,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = block.text,
                style = bodyStyle,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
        }
        ReaderBlockType.QUOTE -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = block.text,
                style = bodyStyle.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
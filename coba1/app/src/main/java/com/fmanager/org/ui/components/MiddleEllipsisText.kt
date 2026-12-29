package com.fmanager.org.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints

@Composable
fun MiddleEllipsisText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val widthPx = if (constraints.hasBoundedWidth) {
            with(LocalDensity.current) { maxWidth.toPx() }.toInt()
        } else 0

        val display = remember(text, widthPx, style, maxLines) {
            if (widthPx <= 0) text
            else middleEllipsize(text, measurer, style, widthPx, maxLines)
        }
        Text(
            text = display,
            style = style,
            color = color,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = TextOverflow.Clip,
            softWrap = maxLines > 1,
        )
    }
}

private fun middleEllipsize(
    text: String,
    measurer: TextMeasurer,
    style: TextStyle,
    maxWidthPx: Int,
    maxLines: Int,
): String {
    val constraints = Constraints(maxWidth = maxWidthPx)
    fun fits(candidate: String): Boolean = !measurer.measure(
        text = candidate,
        style = style,
        overflow = TextOverflow.Clip,
        softWrap = maxLines > 1,
        maxLines = maxLines,
        constraints = constraints,
    ).hasVisualOverflow

    if (fits(text)) return text

    // Binary search: ambil N karakter dari awal + N dari akhir
    var low = 0
    var high = text.length / 2
    var best = "…"
    while (low <= high) {
        val mid = (low + high) / 2
        val candidate = text.take(mid) + "…" + text.takeLast(mid)
        if (fits(candidate)) {
            best = candidate
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}
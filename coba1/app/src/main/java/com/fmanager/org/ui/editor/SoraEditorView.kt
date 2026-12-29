package com.fmanager.org.ui.editor

import android.os.Build
import android.util.TypedValue
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.ColorUtils
import com.fmanager.org.data.SessionStore
import com.fmanager.org.ui.theme.AppFonts
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.TextSizeChangeEvent
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import io.github.rosemoe.sora.widget.schemes.SchemeDarcula
import kotlin.math.abs

class SoraEditorController {
    internal var holder: SoraEditorHolder? = null

    fun undo() {
        holder?.undo()
    }

    fun redo() {
        holder?.redo()
    }

    fun insertSymbol(symbol: String) {
        holder?.insertSymbol(symbol)
    }

    fun replaceRange(startIndex: Int, endIndex: Int, replacement: String): Boolean =
        holder?.replaceRange(startIndex, endIndex, replacement) == true

    fun replaceAllTextIfUnchanged(expectedText: String, newText: String): Boolean =
        holder?.replaceAllTextIfUnchanged(expectedText, newText) == true

    fun flush() {
        holder?.flushToCallback()
    }

    fun hideKeyboard() {
        holder?.hideKeyboard()
    }
}

internal data class EditorPalette(
    val isDark: Boolean,
    val background: Int,
    val gutterBackground: Int,
    val currentLine: Int,
    val text: Int,
    val muted: Int,
    val primary: Int,
    val selection: Int,
    val divider: Int,
    val panel: Int,
)

internal class SoraEditorHolder(
    val editor: CodeEditor,
) {
    @Volatile
    var released: Boolean = false
    var currentTabId: String? = null
    var lastLoadToken: String? = null
    var isSettingProgrammatically: Boolean = false
    private var dirtySinceLastFlush: Boolean = false
    var appliedWordWrap: Boolean? = null
    var appliedReadOnly: Boolean? = null
    var appliedFontSp: Float = Float.NaN
    var appliedPalette: EditorPalette? = null
    var appliedScope: String? = null
    var appliedSyntaxEnabled: Boolean = false
    var appliedTextMateScheme: Boolean = false
    var lastSearchJumpVersion: Int = 0
    private var onContentMutated: ((canUndo: Boolean, canRedo: Boolean) -> Unit)? = null
    private var onUndoRedoChanged: ((canUndo: Boolean, canRedo: Boolean) -> Unit)? = null
    private var onFontSizeChanged: ((Float) -> Unit)? = null
    private var onFocusChanged: ((Boolean) -> Unit)? = null
    private var onFlushBuffer: ((tabId: String, text: String?, line: Int, column: Int, canUndo: Boolean, canRedo: Boolean) -> Unit)? = null

    init {
        editor.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        val monoTypeface = AppFonts.monoTypeface(editor.context)
        editor.typefaceText = monoTypeface
        editor.typefaceLineNumber = monoTypeface
        editor.isLineNumberEnabled = true
        editor.setPinLineNumber(true)
        editor.getComponent(EditorAutoCompletion::class.java).isEnabled = false
        isSettingProgrammatically = true
        try {
            editor.setText("")
        } finally {
            isSettingProgrammatically = false
        }
        editor.setOnFocusChangeListener { _, hasFocus ->
            if (!released) {
                onFocusChanged?.invoke(hasFocus)
            }
        }
        editor.subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
            if (released || isSettingProgrammatically) return@subscribeEvent
            dirtySinceLastFlush = true
            onContentMutated?.invoke(editor.canUndo(), editor.canRedo())
        }
        editor.subscribeEvent(TextSizeChangeEvent::class.java) { event, _ ->
            if (released) return@subscribeEvent
            val rawSp = pxToSp(editor, event.newTextSize)
            val clamped = rawSp.coerceIn(SessionStore.MIN_FONT_SP, SessionStore.MAX_FONT_SP)
            if (rawSp < SessionStore.MIN_FONT_SP - 0.1f || rawSp > SessionStore.MAX_FONT_SP + 0.1f) {
                editor.post {
                    if (!released) {
                        appliedFontSp = clamped
                        editor.setTextSize(clamped)
                    }
                }
            }
            appliedFontSp = clamped
            onFontSizeChanged?.invoke(clamped)
        }
    }

    fun bindCallbacks(
        onContentMutated: (canUndo: Boolean, canRedo: Boolean) -> Unit,
        onUndoRedoChanged: (canUndo: Boolean, canRedo: Boolean) -> Unit,
        onFontSizeChanged: (Float) -> Unit,
        onFocusChanged: (Boolean) -> Unit,
        onFlushBuffer: (tabId: String, text: String?, line: Int, column: Int, canUndo: Boolean, canRedo: Boolean) -> Unit,
    ) {
        this.onContentMutated = onContentMutated
        this.onUndoRedoChanged = onUndoRedoChanged
        this.onFontSizeChanged = onFontSizeChanged
        this.onFocusChanged = onFocusChanged
        this.onFlushBuffer = onFlushBuffer
    }

    fun applyContentIfNeeded(
        tabId: String,
        loadToken: String,
        text: String,
        initialLine: Int,
        initialColumn: Int,
    ) {
        if (released) return
        if (lastLoadToken == loadToken && currentTabId == tabId) return
        if (appliedSyntaxEnabled || appliedScope != null) {
            editor.setEditorLanguage(EmptyLanguage())
            appliedSyntaxEnabled = false
            appliedScope = null
        }
        currentTabId = tabId
        lastLoadToken = loadToken
        isSettingProgrammatically = true
        try {
            editor.setText(text)
        } finally {
            isSettingProgrammatically = false
        }
        dirtySinceLastFlush = false
        appliedWordWrap = null
        appliedReadOnly = null
        if (initialLine > 0 || initialColumn > 0) {
            editor.post {
                if (released || currentTabId != tabId) return@post
                val content = editor.text
                val count = content.lineCount
                if (count > 0) {
                    val safeLine = initialLine.coerceIn(0, count - 1)
                    val safeCol = initialColumn.coerceIn(0, content.getColumnCount(safeLine))
                    editor.setSelection(safeLine, safeCol)
                    editor.ensureSelectionVisible()
                }
            }
        }
    }

    fun applyAppearanceAndLanguage(
        palette: EditorPalette,
        scopeName: String?,
        syntaxEnabled: Boolean,
        textMateReady: Boolean,
    ) {
        if (released) return
        val wantTextMate = syntaxEnabled && textMateReady && scopeName != null
        if (wantTextMate) {
            if (!appliedTextMateScheme || appliedPalette != palette) {
                TextMateSetup.setDarkMode(palette.isDark)
                val scheme = try {
                    TextMateColorScheme.create(ThemeRegistry.getInstance())
                } catch (_: Exception) {
                    if (palette.isDark) SchemeDarcula() else EditorColorScheme()
                }
                applyMaterialChrome(scheme, palette)
                editor.colorScheme = scheme
                appliedPalette = palette
                appliedTextMateScheme = scheme is TextMateColorScheme
            }
            if (!appliedSyntaxEnabled || appliedScope != scopeName) {
                val lang = if (GrammarRegistry.getInstance().findGrammar(scopeName) != null) {
                    try {
                        TextMateLanguage.create(scopeName, false)
                    } catch (_: Exception) {
                        EmptyLanguage()
                    }
                } else {
                    EmptyLanguage()
                }
                editor.setEditorLanguage(lang)
                appliedSyntaxEnabled = lang is TextMateLanguage
                appliedScope = if (lang is TextMateLanguage) scopeName else null
            }
        } else {
            if (appliedSyntaxEnabled || appliedScope != null) {
                editor.setEditorLanguage(EmptyLanguage())
                appliedSyntaxEnabled = false
                appliedScope = null
            }
            if (appliedTextMateScheme || appliedPalette != palette) {
                val scheme = if (palette.isDark) SchemeDarcula() else EditorColorScheme()
                applyMaterialChrome(scheme, palette)
                editor.colorScheme = scheme
                appliedPalette = palette
                appliedTextMateScheme = false
            }
        }
    }

    fun applyOptions(wordWrap: Boolean, readOnly: Boolean, fontSizeSp: Float) {
        if (released) return
        if (appliedWordWrap != wordWrap) {
            editor.isWordwrap = wordWrap
            appliedWordWrap = wordWrap
        }
        if (appliedReadOnly != readOnly) {
            editor.isEditable = !readOnly
            appliedReadOnly = readOnly
        }
        val clamped = fontSizeSp.coerceIn(SessionStore.MIN_FONT_SP, SessionStore.MAX_FONT_SP)
        if (appliedFontSp.isNaN() || abs(appliedFontSp - clamped) > 0.05f) {
            appliedFontSp = clamped
            editor.setTextSize(clamped)
        }
    }

    fun applySearchJumpIfNeeded(jumpVersion: Int, match: SearchMatch?) {
        if (released || lastSearchJumpVersion == jumpVersion) return
        lastSearchJumpVersion = jumpVersion
        if (match == null) return
        editor.post {
            if (released) return@post
            val content = editor.text
            val lines = content.lineCount
            if (lines <= 0) return@post
            val sLine = match.startLine.coerceIn(0, lines - 1)
            val eLine = match.endLine.coerceIn(sLine, lines - 1)
            val sCol = match.startColumn.coerceIn(0, content.getColumnCount(sLine))
            val eCol = match.endColumn.coerceIn(0, content.getColumnCount(eLine))
            editor.setSelectionRegion(sLine, sCol, eLine, eCol)
            editor.ensureSelectionVisible()
        }
    }

    fun undo() {
        if (released || !editor.isEditable) return
        if (editor.canUndo()) {
            editor.undo()
            dirtySinceLastFlush = true
            onUndoRedoChanged?.invoke(editor.canUndo(), editor.canRedo())
        }
    }

    fun redo() {
        if (released || !editor.isEditable) return
        if (editor.canRedo()) {
            editor.redo()
            dirtySinceLastFlush = true
            onUndoRedoChanged?.invoke(editor.canUndo(), editor.canRedo())
        }
    }

    fun insertSymbol(symbol: String) {
        if (released || !editor.isEditable) return
        editor.commitText(symbol)
        dirtySinceLastFlush = true
        onContentMutated?.invoke(editor.canUndo(), editor.canRedo())
    }

    fun replaceRange(startIndex: Int, endIndex: Int, replacement: String): Boolean {
        if (released || !editor.isEditable) return false
        val content = editor.text
        if (startIndex < 0 || endIndex > content.length || startIndex > endIndex) return false
        content.replace(startIndex, endIndex, replacement)
        dirtySinceLastFlush = true
        flushToCallback()
        return true
    }

    fun replaceAllTextIfUnchanged(expectedText: String, newText: String): Boolean {
        if (released || !editor.isEditable) return false
        val content = editor.text
        if (content.length != expectedText.length || content.toString() != expectedText) {
            return false
        }
        content.replace(0, content.length, newText)
        dirtySinceLastFlush = true
        flushToCallback()
        return true
    }

    fun hideKeyboard() {
        if (released) return
        val token = editor.windowToken
        val imm = editor.context.getSystemService(InputMethodManager::class.java)
        editor.clearFocus()
        if (token != null) {
            imm?.hideSoftInputFromWindow(token, 0)
        }
    }

    fun flushToCallback() {
        if (released) return
        val tabId = currentTabId ?: return
        val text = if (dirtySinceLastFlush) {
            dirtySinceLastFlush = false
            editor.text.toString()
        } else {
            null
        }
        val cursor = editor.cursor
        val line = cursor.leftLine.coerceAtLeast(0)
        val column = cursor.leftColumn.coerceAtLeast(0)
        onFlushBuffer?.invoke(tabId, text, line, column, editor.canUndo(), editor.canRedo())
    }

    fun release() {
        if (released) return
        flushToCallback()
        hideKeyboard()
        released = true
        editor.onFocusChangeListener = null
        onContentMutated = null
        onUndoRedoChanged = null
        onFontSizeChanged = null
        onFocusChanged = null
        onFlushBuffer = null
        editor.setEditorLanguage(EmptyLanguage())
        editor.release()
    }

    private fun pxToSp(editor: CodeEditor, px: Float): Float {
        val dm = editor.resources.displayMetrics
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, px, dm)
        } else {
            val pxPerSp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, dm).coerceAtLeast(1f)
            px / pxPerSp
        }
    }

    private fun applyMaterialChrome(scheme: EditorColorScheme, p: EditorPalette) {
        val bg = p.background or 0xFF000000.toInt()
        val accent = p.primary or 0xFF000000.toInt()
        val text = p.text or 0xFF000000.toInt()
        val muted = p.muted or 0xFF000000.toInt()
        scheme.setColor(EditorColorScheme.WHOLE_BACKGROUND, bg)
        scheme.setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, p.gutterBackground)
        scheme.setColor(EditorColorScheme.LINE_NUMBER, muted)
        scheme.setColor(EditorColorScheme.LINE_NUMBER_CURRENT, text)
        scheme.setColor(EditorColorScheme.LINE_DIVIDER, p.divider)
        scheme.setColor(EditorColorScheme.CURRENT_LINE, p.currentLine)
        scheme.setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, p.selection)
        scheme.setColor(EditorColorScheme.SELECTION_HANDLE, accent)
        scheme.setColor(EditorColorScheme.SELECTION_INSERT, accent)
        scheme.setColor(
            EditorColorScheme.MATCHED_TEXT_BACKGROUND,
            ColorUtils.setAlphaComponent(accent, 0x4D),
        )
        scheme.setColor(EditorColorScheme.HIGHLIGHTED_DELIMITERS_FOREGROUND, accent)
        scheme.setColor(EditorColorScheme.BLOCK_LINE, p.divider)
        scheme.setColor(
            EditorColorScheme.BLOCK_LINE_CURRENT,
            ColorUtils.setAlphaComponent(muted, 0xAA),
        )
        scheme.setColor(EditorColorScheme.NON_PRINTABLE_CHAR, ColorUtils.setAlphaComponent(muted, 0x80))
        scheme.setColor(EditorColorScheme.SCROLL_BAR_THUMB, ColorUtils.setAlphaComponent(muted, 0x66))
        scheme.setColor(
            EditorColorScheme.SCROLL_BAR_THUMB_PRESSED,
            ColorUtils.setAlphaComponent(muted, 0xAA),
        )
        scheme.setColor(EditorColorScheme.LINE_NUMBER_PANEL, p.panel)
        scheme.setColor(EditorColorScheme.LINE_NUMBER_PANEL_TEXT, text)
        scheme.setColor(EditorColorScheme.TEXT_ACTION_WINDOW_BACKGROUND, p.panel)
        scheme.setColor(EditorColorScheme.TEXT_ACTION_WINDOW_ICON_COLOR, text)
        if (scheme !is TextMateColorScheme) {
            scheme.setColor(EditorColorScheme.TEXT_NORMAL, text)
            scheme.setColor(EditorColorScheme.IDENTIFIER_NAME, text)
            scheme.setColor(EditorColorScheme.IDENTIFIER_VAR, text)
        }
    }
}

@Composable
fun SoraEditorView(
    controller: SoraEditorController,
    tabId: String,
    fileName: String,
    loadToken: String,
    text: String,
    initialLine: Int,
    initialColumn: Int,
    wordWrap: Boolean,
    readOnly: Boolean,
    syntaxHighlighting: Boolean,
    fontSizeSp: Float,
    searchJumpVersion: Int,
    activeSearchMatch: SearchMatch?,
    onContentMutated: (canUndo: Boolean, canRedo: Boolean) -> Unit,
    onUndoRedoChanged: (canUndo: Boolean, canRedo: Boolean) -> Unit,
    onFontSizeChanged: (Float) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onFlushBuffer: (tabId: String, text: String?, line: Int, column: Int, canUndo: Boolean, canRedo: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val scopeName = remember(fileName) { TextMateSetup.scopeForFileName(fileName) }
    var textMateReady by remember { mutableStateOf(TextMateSetup.isInitialized) }
    LaunchedEffect(syntaxHighlighting, scopeName) {
        if (syntaxHighlighting && scopeName != null && !textMateReady) {
            textMateReady = TextMateSetup.ensureInitialized(appContext)
        }
    }
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
    val palette = EditorPalette(
        isDark = isDark,
        background = scheme.background.toArgb(),
        gutterBackground = scheme.surface.toArgb(),
        currentLine = scheme.surfaceContainerLow.toArgb(),
        text = scheme.onBackground.toArgb(),
        muted = scheme.onSurfaceVariant.toArgb(),
        primary = scheme.primary.toArgb(),
        selection = scheme.primaryContainer.copy(alpha = if (isDark) 0.55f else 0.7f).toArgb(),
        divider = scheme.outlineVariant.toArgb(),
        panel = scheme.surfaceContainerHigh.toArgb(),
    )
    val latestOnMutated = rememberUpdatedState(onContentMutated)
    val latestOnUndoRedo = rememberUpdatedState(onUndoRedoChanged)
    val latestOnFontSize = rememberUpdatedState(onFontSizeChanged)
    val latestOnFocusChanged = rememberUpdatedState(onFocusChanged)
    val latestOnFlush = rememberUpdatedState(onFlushBuffer)

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val editor = CodeEditor(ctx)
            val holder = SoraEditorHolder(editor)
            holder.bindCallbacks(
                onContentMutated = { canUndo, canRedo -> latestOnMutated.value(canUndo, canRedo) },
                onUndoRedoChanged = { canUndo, canRedo -> latestOnUndoRedo.value(canUndo, canRedo) },
                onFontSizeChanged = { sp -> latestOnFontSize.value(sp) },
                onFocusChanged = { focused -> latestOnFocusChanged.value(focused) },
                onFlushBuffer = { id, content, line, column, canUndo, canRedo ->
                    latestOnFlush.value(id, content, line, column, canUndo, canRedo)
                },
            )
            editor.tag = holder
            controller.holder = holder
            latestOnFocusChanged.value(editor.hasFocus())
            editor
        },
        update = { editor ->
            val holder = editor.tag as? SoraEditorHolder ?: return@AndroidView
            holder.bindCallbacks(
                onContentMutated = { canUndo, canRedo -> latestOnMutated.value(canUndo, canRedo) },
                onUndoRedoChanged = { canUndo, canRedo -> latestOnUndoRedo.value(canUndo, canRedo) },
                onFontSizeChanged = { sp -> latestOnFontSize.value(sp) },
                onFocusChanged = { focused -> latestOnFocusChanged.value(focused) },
                onFlushBuffer = { id, content, line, column, canUndo, canRedo ->
                    latestOnFlush.value(id, content, line, column, canUndo, canRedo)
                },
            )
            controller.holder = holder
            holder.applyContentIfNeeded(
                tabId = tabId,
                loadToken = loadToken,
                text = text,
                initialLine = initialLine,
                initialColumn = initialColumn,
            )
            holder.applyAppearanceAndLanguage(
                palette = palette,
                scopeName = scopeName,
                syntaxEnabled = syntaxHighlighting,
                textMateReady = textMateReady,
            )
            holder.applyOptions(
                wordWrap = wordWrap,
                readOnly = readOnly,
                fontSizeSp = fontSizeSp,
            )
            holder.applySearchJumpIfNeeded(
                jumpVersion = searchJumpVersion,
                match = activeSearchMatch,
            )
        },
        onRelease = { editor ->
            val holder = editor.tag as? SoraEditorHolder
            if (controller.holder === holder) {
                controller.holder = null
            }
            holder?.release() ?: editor.release()
        },
    )
}
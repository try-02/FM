package com.fmanager.org.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class HexBytesMode { AUTO, EIGHT, SIXTEEN }

class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("fmanager_prefs", Context.MODE_PRIVATE)

    private val _theme = MutableStateFlow(
        runCatching {
            ThemeMode.valueOf(sp.getString(K_THEME, null) ?: ThemeMode.SYSTEM.name)
        }.getOrDefault(ThemeMode.SYSTEM)
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _dynamic = MutableStateFlow(sp.getBoolean(K_DYNAMIC, false))
    val dynamicColor: StateFlow<Boolean> = _dynamic.asStateFlow()

    private val _amoled = MutableStateFlow(sp.getBoolean(K_AMOLED, false))
    val amoled: StateFlow<Boolean> = _amoled.asStateFlow()

    private val _hidden = MutableStateFlow(sp.getBoolean(K_HIDDEN, false))
    val showHidden: StateFlow<Boolean> = _hidden.asStateFlow()

    private val _sortMode = MutableStateFlow(
        runCatching {
            BrowserSort.valueOf(sp.getString(K_BROWSER_SORT, null) ?: BrowserSort.NAME.name)
        }.getOrDefault(BrowserSort.NAME)
    )
    val sortMode: StateFlow<BrowserSort> = _sortMode.asStateFlow()

    private val _viewMode = MutableStateFlow(
        runCatching {
            BrowserViewMode.valueOf(sp.getString(K_BROWSER_VIEW_MODE, null) ?: BrowserViewMode.LIST.name)
        }.getOrDefault(BrowserViewMode.LIST)
    )
    val viewMode: StateFlow<BrowserViewMode> = _viewMode.asStateFlow()

    private val _hexFontSp = MutableStateFlow(
        sanitizeHexFont(sp.getFloat(K_HEX_FONT_SP, DEFAULT_HEX_FONT_SP))
    )
    val hexFontSp: StateFlow<Float> = _hexFontSp.asStateFlow()

    private val _hexBytesMode = MutableStateFlow(
        runCatching {
            HexBytesMode.valueOf(sp.getString(K_HEX_BYTES_MODE, null) ?: HexBytesMode.AUTO.name)
        }.getOrDefault(HexBytesMode.AUTO)
    )
    val hexBytesMode: StateFlow<HexBytesMode> = _hexBytesMode.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        _theme.value = mode
        sp.edit { putString(K_THEME, mode.name) }
    }

    fun setDynamicColor(on: Boolean) {
        _dynamic.value = on
        sp.edit { putBoolean(K_DYNAMIC, on) }
    }

    fun setAmoled(on: Boolean) {
        _amoled.value = on
        sp.edit { putBoolean(K_AMOLED, on) }
    }

    fun setShowHidden(on: Boolean) {
        _hidden.value = on
        sp.edit { putBoolean(K_HIDDEN, on) }
    }

    fun setSortMode(sort: BrowserSort) {
        _sortMode.value = sort
        sp.edit { putString(K_BROWSER_SORT, sort.name) }
    }

    fun setViewMode(mode: BrowserViewMode) {
        _viewMode.value = mode
        sp.edit { putString(K_BROWSER_VIEW_MODE, mode.name) }
    }

    fun setHexFontSp(spValue: Float) {
        val clean = sanitizeHexFont(spValue)
        _hexFontSp.value = clean
        sp.edit { putFloat(K_HEX_FONT_SP, clean) }
    }

    fun setHexBytesMode(mode: HexBytesMode) {
        _hexBytesMode.value = mode
        sp.edit { putString(K_HEX_BYTES_MODE, mode.name) }
    }

    private fun sanitizeHexFont(value: Float): Float =
        if (value.isFinite()) value.coerceIn(MIN_HEX_FONT_SP, MAX_HEX_FONT_SP)
        else DEFAULT_HEX_FONT_SP

    companion object {
        const val MIN_HEX_FONT_SP = 10f
        const val MAX_HEX_FONT_SP = 18f
        const val DEFAULT_HEX_FONT_SP = 12f
        private const val K_THEME = "theme"
        private const val K_DYNAMIC = "dynamic_color"
        private const val K_AMOLED = "amoled"
        private const val K_HIDDEN = "show_hidden"
        private const val K_BROWSER_SORT = "browser_sort"
        private const val K_BROWSER_VIEW_MODE = "browser_view_mode"
        private const val K_HEX_FONT_SP = "hex_font_sp"
        private const val K_HEX_BYTES_MODE = "hex_bytes_mode"
    }
}
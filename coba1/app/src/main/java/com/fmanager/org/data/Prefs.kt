package com.fmanager.org.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Pengaturan app. Menyimpan ApplicationContext saja, bukan Activity. */
class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("fmanager_prefs", Context.MODE_PRIVATE)

    private val _theme = MutableStateFlow(
        runCatching {
            ThemeMode.valueOf(sp.getString(K_THEME, null) ?: ThemeMode.SYSTEM.name)
        }.getOrDefault(ThemeMode.SYSTEM)
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _dynamic = MutableStateFlow(sp.getBoolean(K_DYNAMIC, true))
    val dynamicColor: StateFlow<Boolean> = _dynamic.asStateFlow()

    private val _amoled = MutableStateFlow(sp.getBoolean(K_AMOLED, false))
    val amoled: StateFlow<Boolean> = _amoled.asStateFlow()

    private val _hidden = MutableStateFlow(sp.getBoolean(K_HIDDEN, false))
    val showHidden: StateFlow<Boolean> = _hidden.asStateFlow()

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

    private companion object {
        const val K_THEME = "theme"
        const val K_DYNAMIC = "dynamic_color"
        const val K_AMOLED = "amoled"
        const val K_HIDDEN = "show_hidden"
    }
}
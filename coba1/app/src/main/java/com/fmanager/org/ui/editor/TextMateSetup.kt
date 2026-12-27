package com.fmanager.org.ui.editor

import android.content.Context
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.eclipse.tm4e.core.registry.IThemeSource
import java.util.Locale

/**
 * Pengelola inisialisasi tunggal grammar dan tema TextMate di Dispatchers.IO.
 * Hanya menyimpan ApplicationContext sementara saat mendaftarkan AssetsFileResolver.
 */
object TextMateSetup {
    const val AUTO_HIGHLIGHT_LIMIT_BYTES = 2L * 1024 * 1024
    private const val THEME_DARK = "darcula"
    private const val THEME_LIGHT = "quietlight"
    private const val PATH_DARK = "textmate/themes/darcula.json"
    private const val PATH_LIGHT = "textmate/themes/quietlight.json"
    private const val PATH_LANGUAGES = "textmate/languages.json"

    private val initMutex = Mutex()

    @Volatile
    var isInitialized: Boolean = false
        private set

    private val EXT_TO_SCOPE = mapOf(
        "kt" to "source.kotlin",
        "kts" to "source.kotlin",
        "java" to "source.java",
        "xml" to "text.xml",
        "xsd" to "text.xml",
        "xsl" to "text.xml",
        "svg" to "text.xml",
        "aidl" to "text.xml",
        "plist" to "text.xml",
        "json" to "source.json",
        "json5" to "source.json",
        "md" to "text.html.markdown",
        "markdown" to "text.html.markdown",
        "py" to "source.python",
        "js" to "source.js",
        "mjs" to "source.js",
        "cjs" to "source.js",
        "jsx" to "source.js",
        "ts" to "source.ts",
        "tsx" to "source.ts",
        "html" to "text.html.basic",
        "htm" to "text.html.basic",
        "xhtml" to "text.html.basic",
        "css" to "source.css",
        "scss" to "source.css",
        "less" to "source.css",
        "sh" to "source.shell",
        "bash" to "source.shell",
        "zsh" to "source.shell",
        "rc" to "source.shell",
        "yml" to "source.yaml",
        "yaml" to "source.yaml",
        "ini" to "source.ini",
        "cfg" to "source.ini",
        "conf" to "source.ini",
        "properties" to "source.ini",
        "prop" to "source.ini",
        "toml" to "source.ini",
        "env" to "source.ini",
        "pro" to "source.ini",
        "gradle" to "source.kotlin",
        "sql" to "source.sql",
        "c" to "source.cpp",
        "cc" to "source.cpp",
        "cpp" to "source.cpp",
        "cxx" to "source.cpp",
        "h" to "source.cpp",
        "hpp" to "source.cpp",
        "ino" to "source.cpp",
        "go" to "source.go",
        "rs" to "source.rust",
        "dart" to "source.dart",
        "lua" to "source.lua",
        "smali" to "source.smali",
        "diff" to "source.diff",
        "patch" to "source.diff",
    )

    private val NAME_TO_SCOPE = mapOf(
        "gradlew" to "source.shell",
        ".bashrc" to "source.shell",
        ".zshrc" to "source.shell",
        ".profile" to "source.shell",
        ".gitignore" to "source.ini",
        ".gitattributes" to "source.ini",
        ".editorconfig" to "source.ini",
        "readme" to "text.html.markdown",
        "changelog" to "text.html.markdown",
    )

    fun scopeForFileName(name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        NAME_TO_SCOPE[lower]?.let { return it }
        val dot = lower.lastIndexOf('.')
        if (dot <= 0 || dot == lower.lastIndex) return null
        return EXT_TO_SCOPE[lower.substring(dot + 1)]
    }

    fun shouldAutoHighlight(
        name: String,
        sizeBytes: Long,
        isBinary: Boolean,
        isPagedMode: Boolean,
    ): Boolean =
        !isBinary &&
            !isPagedMode &&
            sizeBytes <= AUTO_HIGHLIGHT_LIMIT_BYTES &&
            scopeForFileName(name) != null

    suspend fun ensureInitialized(context: Context): Boolean {
        if (isInitialized) return true
        val appContext = context.applicationContext
        return initMutex.withLock {
            if (isInitialized) return@withLock true
            withContext(Dispatchers.IO) {
                try {
                    val fileProvider = FileProviderRegistry.getInstance()
                    fileProvider.addFileProvider(AssetsFileResolver(appContext.assets))

                    val themeRegistry = ThemeRegistry.getInstance()
                    loadTheme(themeRegistry, fileProvider, THEME_DARK, PATH_DARK, isDark = true)
                    loadTheme(themeRegistry, fileProvider, THEME_LIGHT, PATH_LIGHT, isDark = false)
                    themeRegistry.setTheme(THEME_DARK)

                    GrammarRegistry.getInstance().loadGrammars(PATH_LANGUAGES)
                    isInitialized = true
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
            }
        }
    }

    fun setDarkMode(dark: Boolean) {
        if (!isInitialized) return
        ThemeRegistry.getInstance().setTheme(if (dark) THEME_DARK else THEME_LIGHT)
    }

    private fun loadTheme(
        themeRegistry: ThemeRegistry,
        fileProvider: FileProviderRegistry,
        name: String,
        assetPath: String,
        isDark: Boolean,
    ) {
        val stream = fileProvider.tryGetInputStream(assetPath)
            ?: throw IllegalStateException("Missing TextMate theme asset: $assetPath")
        stream.use { input ->
            val model = ThemeModel(IThemeSource.fromInputStream(input, assetPath, null), name)
            model.isDark = isDark
            themeRegistry.loadTheme(model)
        }
    }
}
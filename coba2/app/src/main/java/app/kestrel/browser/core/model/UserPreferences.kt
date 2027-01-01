package app.kestrel.browser.core.model

enum class AppThemePreference {
    SYSTEM,
    LIGHT,
    DARK,
    AMOLED;

    companion object {
        fun fromStorageName(raw: String?): AppThemePreference {
            return entries.firstOrNull { it.name == raw } ?: SYSTEM
        }
    }
}

enum class ToolbarPosition {
    BOTTOM,
    TOP;

    companion object {
        fun fromStorageName(raw: String?): ToolbarPosition {
            return entries.firstOrNull { it.name == raw } ?: BOTTOM
        }
    }
}

enum class SearchEnginePreset(
    val id: String,
    val displayName: String,
    val searchTemplate: String,
) {
    DUCKDUCKGO(
        id = "duckduckgo",
        displayName = "DuckDuckGo",
        searchTemplate = "https://duckduckgo.com/?q=%s",
    ),
    BRAVE(
        id = "brave",
        displayName = "Brave Search",
        searchTemplate = "https://search.brave.com/search?q=%s",
    ),
    STARTPAGE(
        id = "startpage",
        displayName = "Startpage",
        searchTemplate = "https://www.startpage.com/sp/search?query=%s",
    ),
    MOJEEK(
        id = "mojeek",
        displayName = "Mojeek",
        searchTemplate = "https://www.mojeek.com/search?q=%s",
    );

    companion object {
        fun fromId(rawId: String?): SearchEnginePreset {
            return entries.firstOrNull { it.id == rawId } ?: DUCKDUCKGO
        }
    }
}

data class UserPreferences(
    val theme: AppThemePreference = AppThemePreference.SYSTEM,
    val dynamicColorEnabled: Boolean = false,
    val toolbarPosition: ToolbarPosition = ToolbarPosition.BOTTOM,
    val searchEngine: SearchEnginePreset = SearchEnginePreset.DUCKDUCKGO,
    val httpsFirstEnabled: Boolean = true,
    val strictLocalHttpConfirm: Boolean = true,
    val shieldEnabledGlobally: Boolean = true,
    val thirdPartyCookiesBlocked: Boolean = true,
    val javaScriptEnabled: Boolean = true,
    val safeBrowsingEnabled: Boolean = true,
    val stripTrackingParamsOnShare: Boolean = true,
)
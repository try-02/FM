package app.kestrel.browser.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.AppThemePreference
import app.kestrel.browser.core.model.SearchEnginePreset
import app.kestrel.browser.core.model.ToolbarPosition
import app.kestrel.browser.core.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private const val DATASTORE_NAME = "kestrel_prefs"

private val Context.kestrelPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = DATASTORE_NAME,
)

class UserPreferencesRepository(
    context: Context,
) {
    private val dataStore: DataStore<Preferences> =
        context.applicationContext.kestrelPreferencesDataStore

    val preferences: Flow<UserPreferences> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                KestrelLog.w(TAG, exception) { "Failed reading DataStore preferences; using defaults" }
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map(::mapPreferences)

    suspend fun setTheme(theme: AppThemePreference) {
        dataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setToolbarPosition(position: ToolbarPosition) {
        dataStore.edit { it[Keys.TOOLBAR_POSITION] = position.name }
    }

    suspend fun setSearchEngine(preset: SearchEnginePreset) {
        dataStore.edit { it[Keys.SEARCH_ENGINE] = preset.id }
    }

    suspend fun setHttpsFirstEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.HTTPS_FIRST] = enabled }
    }

    suspend fun setStrictLocalHttpConfirm(enabled: Boolean) {
        dataStore.edit { it[Keys.STRICT_LOCAL_HTTP] = enabled }
    }

    suspend fun setShieldEnabledGlobally(enabled: Boolean) {
        dataStore.edit { it[Keys.SHIELD_GLOBAL] = enabled }
    }

    suspend fun setThirdPartyCookiesBlocked(blocked: Boolean) {
        dataStore.edit { it[Keys.BLOCK_THIRD_PARTY_COOKIES] = blocked }
    }

    suspend fun setJavaScriptEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.JAVASCRIPT_ENABLED] = enabled }
    }

    suspend fun setSafeBrowsingEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.SAFE_BROWSING_ENABLED] = enabled }
    }

    suspend fun setStripTrackingParamsOnShare(strip: Boolean) {
        dataStore.edit { it[Keys.STRIP_TRACKING_ON_SHARE] = strip }
    }

    suspend fun resetToDefaults() {
        dataStore.edit { it.clear() }
    }

    private fun mapPreferences(prefs: Preferences): UserPreferences {
        return UserPreferences(
            theme = AppThemePreference.fromStorageName(prefs[Keys.THEME]),
            dynamicColorEnabled = prefs[Keys.DYNAMIC_COLOR] ?: false,
            toolbarPosition = ToolbarPosition.fromStorageName(prefs[Keys.TOOLBAR_POSITION]),
            searchEngine = SearchEnginePreset.fromId(prefs[Keys.SEARCH_ENGINE]),
            httpsFirstEnabled = prefs[Keys.HTTPS_FIRST] ?: true,
            strictLocalHttpConfirm = prefs[Keys.STRICT_LOCAL_HTTP] ?: true,
            shieldEnabledGlobally = prefs[Keys.SHIELD_GLOBAL] ?: true,
            thirdPartyCookiesBlocked = prefs[Keys.BLOCK_THIRD_PARTY_COOKIES] ?: true,
            javaScriptEnabled = prefs[Keys.JAVASCRIPT_ENABLED] ?: true,
            safeBrowsingEnabled = prefs[Keys.SAFE_BROWSING_ENABLED] ?: true,
            stripTrackingParamsOnShare = prefs[Keys.STRIP_TRACKING_ON_SHARE] ?: true,
        )
    }

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val TOOLBAR_POSITION = stringPreferencesKey("toolbar_position")
        val SEARCH_ENGINE = stringPreferencesKey("search_engine")
        val HTTPS_FIRST = booleanPreferencesKey("https_first")
        val STRICT_LOCAL_HTTP = booleanPreferencesKey("strict_local_http")
        val SHIELD_GLOBAL = booleanPreferencesKey("shield_global")
        val BLOCK_THIRD_PARTY_COOKIES = booleanPreferencesKey("block_third_party_cookies")
        val JAVASCRIPT_ENABLED = booleanPreferencesKey("javascript_enabled")
        val SAFE_BROWSING_ENABLED = booleanPreferencesKey("safe_browsing_enabled")
        val STRIP_TRACKING_ON_SHARE = booleanPreferencesKey("strip_tracking_on_share")
    }

    private companion object {
        const val TAG = "UserPreferencesRepo"
    }
}
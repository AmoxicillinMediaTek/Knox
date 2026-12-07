package com.knox.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class Appearance { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val appearance: Appearance = Appearance.SYSTEM,
    val fontScale: Float = 1.0f,
    val language: String = "en",
    val systemPrompt: String = "",
    val temperature: Float = 0.7f,
    val maxTokens: Int = 2048,
    val autoCollapseThinking: Boolean = true,
    val sendOnEnter: Boolean = true,
    val thinkEnabled: Boolean = false,
    val activeProviderId: Long = -1L,
    val activeModelId: String = "",
) {
    val hasActiveModel: Boolean get() = activeProviderId > 0L && activeModelId.isNotBlank()
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "knox_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val appearance = stringPreferencesKey("appearance")
        val fontScale = floatPreferencesKey("font_scale")
        val language = stringPreferencesKey("language")
        val systemPrompt = stringPreferencesKey("system_prompt")
        val temperature = floatPreferencesKey("temperature")
        val maxTokens = intPreferencesKey("max_tokens")
        val autoCollapse = booleanPreferencesKey("auto_collapse_thinking")
        val sendOnEnter = booleanPreferencesKey("send_on_enter")
        val thinkEnabled = booleanPreferencesKey("think_enabled")
        val activeProvider = longPreferencesKey("active_provider")
        val activeModel = stringPreferencesKey("active_model")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            appearance = runCatching { Appearance.valueOf(prefs[Keys.appearance] ?: "SYSTEM") }
                .getOrDefault(Appearance.SYSTEM),
            fontScale = prefs[Keys.fontScale] ?: 1.0f,
            language = prefs[Keys.language] ?: "en",
            systemPrompt = prefs[Keys.systemPrompt] ?: "",
            temperature = prefs[Keys.temperature] ?: 0.7f,
            maxTokens = prefs[Keys.maxTokens] ?: 2048,
            autoCollapseThinking = prefs[Keys.autoCollapse] ?: true,
            sendOnEnter = prefs[Keys.sendOnEnter] ?: true,
            thinkEnabled = prefs[Keys.thinkEnabled] ?: false,
            activeProviderId = prefs[Keys.activeProvider] ?: -1L,
            activeModelId = prefs[Keys.activeModel] ?: "",
        )
    }

    suspend fun setAppearance(value: Appearance) =
        context.settingsDataStore.edit { it[Keys.appearance] = value.name }

    suspend fun setFontScale(value: Float) =
        context.settingsDataStore.edit { it[Keys.fontScale] = value }

    suspend fun setLanguage(value: String) =
        context.settingsDataStore.edit { it[Keys.language] = value }

    suspend fun setSystemPrompt(value: String) =
        context.settingsDataStore.edit { it[Keys.systemPrompt] = value }

    suspend fun setTemperature(value: Float) =
        context.settingsDataStore.edit { it[Keys.temperature] = value }

    suspend fun setMaxTokens(value: Int) =
        context.settingsDataStore.edit { it[Keys.maxTokens] = value }

    suspend fun setAutoCollapseThinking(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.autoCollapse] = value }

    suspend fun setSendOnEnter(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.sendOnEnter] = value }

    suspend fun setThinkEnabled(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.thinkEnabled] = value }

    suspend fun setActiveModel(providerId: Long, modelId: String) =
        context.settingsDataStore.edit {
            it[Keys.activeProvider] = providerId
            it[Keys.activeModel] = modelId
        }
}

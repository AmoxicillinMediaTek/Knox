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
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class Appearance { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val appearance: Appearance = Appearance.SYSTEM,
    val fontScale: Float = 1.0f,
    val language: String = "en",
    val systemPrompt: String = "",
    val temperature: Float = 0.7f,
    /** null means Auto: `max_tokens` is omitted from the request. */
    val maxTokens: Int? = null,
    val activeProviderId: Long = -1L,
    val activeModelId: String = "",
    val alpineBannerHidden: Boolean = false,
    val alpineProotConfig: String = "NORMAL",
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
        val maxTokens = intPreferencesKey("max_tokens_v2")
        val activeProvider = longPreferencesKey("active_provider")
        val activeModel = stringPreferencesKey("active_model")
        val needsPromptReasoning = stringSetPreferencesKey("needs_prompt_reasoning")
        val alpineBannerHidden = booleanPreferencesKey("alpine_banner_hidden")
        val alpineProotConfig = stringPreferencesKey("alpine_proot_config")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            appearance = runCatching { Appearance.valueOf(prefs[Keys.appearance] ?: "SYSTEM") }
                .getOrDefault(Appearance.SYSTEM),
            fontScale = prefs[Keys.fontScale] ?: 1.0f,
            language = prefs[Keys.language] ?: "en",
            systemPrompt = prefs[Keys.systemPrompt] ?: "",
            temperature = prefs[Keys.temperature] ?: 0.7f,
            maxTokens = prefs[Keys.maxTokens]?.takeIf { it > 0 },
            activeProviderId = prefs[Keys.activeProvider] ?: -1L,
            activeModelId = prefs[Keys.activeModel] ?: "",
            alpineBannerHidden = prefs[Keys.alpineBannerHidden] ?: false,
            alpineProotConfig = prefs[Keys.alpineProotConfig] ?: "NORMAL",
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

    suspend fun setMaxTokens(value: Int?) =
        context.settingsDataStore.edit {
            if (value == null || value <= 0) it.remove(Keys.maxTokens) else it[Keys.maxTokens] = value
        }

    suspend fun setActiveModel(providerId: Long, modelId: String) =
        context.settingsDataStore.edit {
            it[Keys.activeProvider] = providerId
            it[Keys.activeModel] = modelId
        }

    suspend fun setAlpineBannerHidden(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.alpineBannerHidden] = value }

    suspend fun getAlpineProotConfig(): String =
        context.settingsDataStore.data.first()[Keys.alpineProotConfig] ?: "NORMAL"

    suspend fun setAlpineProotConfig(value: String) =
        context.settingsDataStore.edit { it[Keys.alpineProotConfig] = value }

    /**
     * Whether the hidden thinking instruction should be sent for a model keyed
     * as "providerId:modelId" (models that did not reason natively last time).
     */
    suspend fun needsPromptReasoning(key: String): Boolean =
        context.settingsDataStore.data.first()[Keys.needsPromptReasoning]?.contains(key) == true

    suspend fun setNeedsPromptReasoning(key: String, needed: Boolean) {
        context.settingsDataStore.edit { prefs ->
            val current = prefs[Keys.needsPromptReasoning].orEmpty()
            prefs[Keys.needsPromptReasoning] = if (needed) current + key else current - key
        }
    }
}

package com.knox.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataMigration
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
import com.knox.app.data.crypto.CryptoManager
import com.knox.app.linux.ApkPackageManagerStatus
import com.knox.app.linux.ApkSelfTestResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.json.JSONObject

enum class Appearance { SYSTEM, LIGHT, DARK }

/** IDE auto-save mode. */
enum class IdeAutoSave { OFF, ON_FOCUS_CHANGE, AFTER_2S }

/** IDE-only settings stored in the same DataStore. */
data class IdeSettings(
    val autoSave: IdeAutoSave = IdeAutoSave.ON_FOCUS_CHANGE,
    val tabWidth: Int = 4,
    val showHidden: Boolean = true,
    val indentGuides: Boolean = true,
    val lineNumbers: Boolean = true,
    val checkProblems: Boolean = true,
)

/** Stored Git credential for one https host. */
data class GitCredential(
    val host: String,
    val username: String,
    val token: String,
)

/** How much reasoning the model should spend on each request. */
enum class ModelEffort {
    NONE,
    DEFAULT,
    LOW,
    MEDIUM,
    HIGH;

    /** The value sent as `reasoning_effort`, or null when it must be omitted. */
    val apiValue: String?
        get() = when (this) {
            NONE -> "none"
            DEFAULT -> null
            LOW -> "low"
            MEDIUM -> "medium"
            HIGH -> "high"
        }

    val label: String
        get() = when (this) {
            NONE -> "None"
            DEFAULT -> "Default"
            LOW -> "Low"
            MEDIUM -> "Medium"
            HIGH -> "High"
        }

    companion object {
        fun from(raw: String?): ModelEffort = when (raw?.lowercase()) {
            "none" -> NONE
            "low" -> LOW
            "medium" -> MEDIUM
            "high" -> HIGH
            else -> DEFAULT
        }
    }
}

/** When earlier assistant reasoning is sent back as `reasoning_content`. */
enum class ThinkingMode {
    AUTO,
    ON,
    OFF;

    val label: String
        get() = when (this) {
            AUTO -> "Auto"
            ON -> "On"
            OFF -> "Off"
        }

    companion object {
        fun from(raw: String?): ThinkingMode = when (raw?.lowercase()) {
            "on" -> ON
            "off" -> OFF
            else -> AUTO
        }
    }
}

enum class ToolsMode {
    AUTO, ON, OFF;
    companion object {
        fun from(raw: String?): ToolsMode = when (raw?.lowercase()) {
            "on" -> ON
            "off" -> OFF
            else -> AUTO
        }
    }
}

data class ModelSetting(
    val effort: ModelEffort = ModelEffort.DEFAULT,
    val sendThinking: ThinkingMode = ThinkingMode.AUTO,
    /** Manual context-window size, overriding the provider's value. */
    val contextOverride: Int? = null,
    val tools: ToolsMode = ToolsMode.AUTO,
)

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
    val alpineProotConfig: String = "NORMAL",
    /** Per-model options keyed `providerId:modelId`, independent of Room. */
    val modelSettings: Map<String, ModelSetting> = emptyMap(),
    val thirdPartyEnabled: Boolean = true,
    val localModelsEnabled: Boolean = true,
    /** The model names a new chat after its first message. */
    val aiChatTitles: Boolean = true,
    val llamaThreads: Int = 0,
    val llamaIdleMinutes: Int = 10,
    val dotprodFailed: Boolean = false,
    /** File viewer editor text size in sp. */
    val editorFontSize: Float = 14f,
    /** File viewer soft-wrap preference. */
    val editorWordWrap: Boolean = false,
) {
    val hasActiveModel: Boolean get() = (activeProviderId > 0L || activeProviderId == LOCAL_PROVIDER_ID) && activeModelId.isNotBlank()

    fun settingFor(providerId: Long, modelId: String): ModelSetting =
        modelSettings["$providerId:$modelId"] ?: ModelSetting()

    companion object { const val LOCAL_PROVIDER_ID = -2L }
}

private val SYSTEM_PROMPT_KEY = stringPreferencesKey("system_prompt")
private val INSTRUCTIONS_RESET_VERSION_KEY = intPreferencesKey("instructionsResetVersion")
private const val INSTRUCTIONS_RESET_VERSION = 1

/**
 * One-time reset of the saved custom instructions. [INSTRUCTIONS_RESET_VERSION]
 * records that the reset has run; raise the constant (and adjust this migration)
 * when a new reset is needed. Only the system prompt key is touched: every
 * other preference (temperature, max tokens, per-model options, providers,
 * chats) stays as it was. Fresh installs run migrate and only get the flag.
 */
private object InstructionsResetMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        (currentData[INSTRUCTIONS_RESET_VERSION_KEY] ?: 0) < INSTRUCTIONS_RESET_VERSION

    override suspend fun migrate(currentData: Preferences): Preferences {
        val updated = currentData.toMutablePreferences()
        // `system_prompt` is the only instruction key this app ever stored.
        updated.remove(SYSTEM_PROMPT_KEY)
        updated[INSTRUCTIONS_RESET_VERSION_KEY] = INSTRUCTIONS_RESET_VERSION
        return updated.toPreferences()
    }

    override suspend fun cleanUp() = Unit
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "knox_settings",
    produceMigrations = { _ -> listOf(InstructionsResetMigration) },
)

class SettingsRepository(
    private val context: Context,
    private val crypto: CryptoManager? = null,
) {

    private object Keys {
        val appearance = stringPreferencesKey("appearance")
        val fontScale = floatPreferencesKey("font_scale")
        val language = stringPreferencesKey("language")
        val systemPrompt = SYSTEM_PROMPT_KEY
        val temperature = floatPreferencesKey("temperature")
        val maxTokens = intPreferencesKey("max_tokens_v2")
        val activeProvider = longPreferencesKey("active_provider")
        val activeModel = stringPreferencesKey("active_model")
        val needsPromptReasoning = stringSetPreferencesKey("needs_prompt_reasoning")
        val alpineProotConfig = stringPreferencesKey("alpine_proot_config")
        val alpineRelease = stringPreferencesKey("alpine_release")
        val modelSettings = stringPreferencesKey("model_settings")
        val selfTestStatus = stringPreferencesKey("alpine_selftest_status")
        val selfTestRung = stringPreferencesKey("alpine_selftest_rung")
        val selfTestAt = longPreferencesKey("alpine_selftest_at")
        val selfTestReport = stringPreferencesKey("alpine_selftest_report")
        val selfTestVersion = intPreferencesKey("alpine_selftest_version")
        val selfTestApkVersion = stringPreferencesKey("alpine_selftest_apk_version")
        val selfTestShim = booleanPreferencesKey("alpine_selftest_shim")
        val thirdPartyEnabled = booleanPreferencesKey("third_party_enabled")
        val localModelsEnabled = booleanPreferencesKey("local_models_enabled")
        val aiChatTitles = booleanPreferencesKey("ai_chat_titles")
        val llamaThreads = intPreferencesKey("llama_threads")
        val llamaIdleMinutes = intPreferencesKey("llama_idle_minutes")
        val dotprodFailed = booleanPreferencesKey("llama_dotprod_failed")
        val editorFontSize = floatPreferencesKey("editor_font_size")
        val editorWordWrap = booleanPreferencesKey("editor_word_wrap")
        val ideLastProject = stringPreferencesKey("ideLastProject")
        val ideOpenTabs = stringPreferencesKey("ideOpenTabs")
        val ideSelectedRun = stringPreferencesKey("ideSelectedRun")
        val ideExplorerState = stringPreferencesKey("ideExplorerState")
        val ideAutoSave = stringPreferencesKey("ideAutoSave")
        val ideTabWidth = intPreferencesKey("ideTabWidth")
        val ideShowHidden = booleanPreferencesKey("ideShowHidden")
        val ideIndentGuides = booleanPreferencesKey("ideIndentGuides")
        val ideLineNumbers = booleanPreferencesKey("ideLineNumbers")
        val ideCheckProblems = booleanPreferencesKey("ideCheckProblems")
        val gitUserName = stringPreferencesKey("gitUserName")
        val gitUserEmail = stringPreferencesKey("gitUserEmail")
        val gitCredentialHosts = stringSetPreferencesKey("gitCredentialHosts")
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
            alpineProotConfig = prefs[Keys.alpineProotConfig] ?: "NORMAL",
            modelSettings = parseModelSettings(prefs[Keys.modelSettings]),
            thirdPartyEnabled = prefs[Keys.thirdPartyEnabled] ?: true,
            localModelsEnabled = prefs[Keys.localModelsEnabled] ?: true,
            aiChatTitles = prefs[Keys.aiChatTitles] ?: true,
            llamaThreads = prefs[Keys.llamaThreads] ?: 0,
            llamaIdleMinutes = prefs[Keys.llamaIdleMinutes] ?: 10,
            dotprodFailed = prefs[Keys.dotprodFailed] ?: false,
            editorFontSize = (prefs[Keys.editorFontSize] ?: 14f).coerceIn(10f, 28f),
            editorWordWrap = prefs[Keys.editorWordWrap] ?: false,
        )
    }

    /**
     * The stored custom instructions as a flow. It is the same key and the
     * same DataStore read as [readSystemPrompt], so the editor and the request
     * builder can never disagree.
     */
    val systemPrompt: Flow<String> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.systemPrompt] ?: ""
    }

    val alpineSelfTest: Flow<ApkSelfTestResult> = context.settingsDataStore.data.map { prefs ->
        readSelfTest(prefs)
    }

    val ideSettings: Flow<IdeSettings> = context.settingsDataStore.data.map { prefs ->
        IdeSettings(
            autoSave = runCatching {
                IdeAutoSave.valueOf(prefs[Keys.ideAutoSave] ?: IdeAutoSave.ON_FOCUS_CHANGE.name)
            }.getOrDefault(IdeAutoSave.ON_FOCUS_CHANGE),
            tabWidth = (prefs[Keys.ideTabWidth] ?: 4).let { if (it == 2 || it == 4 || it == 8) it else 4 },
            showHidden = prefs[Keys.ideShowHidden] ?: true,
            indentGuides = prefs[Keys.ideIndentGuides] ?: true,
            lineNumbers = prefs[Keys.ideLineNumbers] ?: true,
            checkProblems = prefs[Keys.ideCheckProblems] ?: true,
        )
    }

    suspend fun readIdeSettings(): IdeSettings = ideSettings.first()

    suspend fun setIdeAutoSave(value: IdeAutoSave) =
        context.settingsDataStore.edit { it[Keys.ideAutoSave] = value.name }

    suspend fun setIdeTabWidth(value: Int) =
        context.settingsDataStore.edit { it[Keys.ideTabWidth] = if (value == 2 || value == 8) value else 4 }

    suspend fun setIdeShowHidden(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.ideShowHidden] = value }

    suspend fun setIdeIndentGuides(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.ideIndentGuides] = value }

    suspend fun setIdeLineNumbers(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.ideLineNumbers] = value }

    suspend fun setIdeCheckProblems(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.ideCheckProblems] = value }

    suspend fun getIdeLastProject(): String? =
        context.settingsDataStore.data.first()[Keys.ideLastProject]?.takeIf { it.isNotBlank() }

    suspend fun setIdeLastProject(key: String?) = context.settingsDataStore.edit { prefs ->
        if (key.isNullOrBlank()) prefs.remove(Keys.ideLastProject) else prefs[Keys.ideLastProject] = key
    }

    suspend fun getIdeOpenTabs(projectKey: String): String? {
        val raw = context.settingsDataStore.data.first()[Keys.ideOpenTabs] ?: return null
        return runCatching { JSONObject(raw).optString(projectKey, "").takeIf { it.isNotBlank() } }.getOrNull()
    }

    suspend fun setIdeOpenTabs(projectKey: String, sessionJson: String?) =
        context.settingsDataStore.edit { prefs ->
            val map = runCatching { JSONObject(prefs[Keys.ideOpenTabs] ?: "{}") }.getOrDefault(JSONObject())
            if (sessionJson == null) map.remove(projectKey) else map.put(projectKey, sessionJson)
            prefs[Keys.ideOpenTabs] = map.toString()
        }

    suspend fun getIdeExplorerState(projectKey: String): String? {
        val raw = context.settingsDataStore.data.first()[Keys.ideExplorerState] ?: return null
        return runCatching { JSONObject(raw).optString(projectKey, "").takeIf { it.isNotBlank() } }.getOrNull()
    }

    suspend fun setIdeExplorerState(projectKey: String, stateJson: String?) =
        context.settingsDataStore.edit { prefs ->
            val map = runCatching { JSONObject(prefs[Keys.ideExplorerState] ?: "{}") }.getOrDefault(JSONObject())
            if (stateJson == null) map.remove(projectKey) else map.put(projectKey, stateJson)
            prefs[Keys.ideExplorerState] = map.toString()
        }

    suspend fun getIdeSelectedRun(projectKey: String): Long? {
        val raw = context.settingsDataStore.data.first()[Keys.ideSelectedRun] ?: return null
        return runCatching { JSONObject(raw).optLong(projectKey, -1L).takeIf { it > 0L } }.getOrNull()
    }

    suspend fun setIdeSelectedRun(projectKey: String, configId: Long?) =
        context.settingsDataStore.edit { prefs ->
            val map = runCatching { JSONObject(prefs[Keys.ideSelectedRun] ?: "{}") }.getOrDefault(JSONObject())
            if (configId == null || configId <= 0L) map.remove(projectKey) else map.put(projectKey, configId)
            prefs[Keys.ideSelectedRun] = map.toString()
        }

    suspend fun getGitUserName(): String =
        context.settingsDataStore.data.first()[Keys.gitUserName].orEmpty()

    suspend fun getGitUserEmail(): String =
        context.settingsDataStore.data.first()[Keys.gitUserEmail].orEmpty()

    suspend fun setGitIdentity(name: String, email: String) =
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.gitUserName] = name.trim()
            prefs[Keys.gitUserEmail] = email.trim()
        }

    private fun gitTokenKey(host: String) = stringPreferencesKey("gitToken_$host")
    private fun gitUserKey(host: String) = stringPreferencesKey("gitUser_$host")

    suspend fun saveGitCredential(host: String, username: String, token: String) {
        val cleanHost = host.trim().lowercase()
        if (cleanHost.isEmpty()) return
        val cipher = crypto ?: return
        val encrypted = cipher.encrypt(token)
        if (encrypted.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            prefs[gitTokenKey(cleanHost)] = encrypted
            prefs[gitUserKey(cleanHost)] = username.trim().ifBlank { "x-access-token" }
            val hosts = prefs[Keys.gitCredentialHosts].orEmpty().toMutableSet()
            hosts.add(cleanHost)
            prefs[Keys.gitCredentialHosts] = hosts
        }
    }

    suspend fun getGitCredential(host: String): GitCredential? {
        val cleanHost = host.trim().lowercase()
        if (cleanHost.isEmpty()) return null
        val prefs = context.settingsDataStore.data.first()
        val encrypted = prefs[gitTokenKey(cleanHost)] ?: return null
        val token = crypto?.decrypt(encrypted).orEmpty()
        if (token.isEmpty()) return null
        val username = prefs[gitUserKey(cleanHost)]?.takeIf { it.isNotBlank() } ?: "x-access-token"
        return GitCredential(cleanHost, username, token)
    }

    suspend fun hasGitCredential(host: String): Boolean {
        val cleanHost = host.trim().lowercase()
        if (cleanHost.isEmpty()) return false
        return context.settingsDataStore.data.first()[gitTokenKey(cleanHost)] != null
    }

    suspend fun removeGitCredential(host: String) {
        val cleanHost = host.trim().lowercase()
        if (cleanHost.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            prefs.remove(gitTokenKey(cleanHost))
            prefs.remove(gitUserKey(cleanHost))
            prefs[Keys.gitCredentialHosts] = prefs[Keys.gitCredentialHosts].orEmpty() - cleanHost
        }
    }

    suspend fun gitCredentialHosts(): List<String> =
        context.settingsDataStore.data.first()[Keys.gitCredentialHosts].orEmpty().sorted()

    /** All stored tokens, only for scrubbing them out of error messages. */
    suspend fun gitStoredTokens(): List<String> {
        val prefs = context.settingsDataStore.data.first()
        val cipher = crypto ?: return emptyList()
        return prefs[Keys.gitCredentialHosts].orEmpty().mapNotNull { host ->
            prefs[gitTokenKey(host)]?.let { encrypted -> cipher.decrypt(encrypted).takeIf { it.isNotEmpty() } }
        }
    }

    suspend fun setAppearance(value: Appearance) =
        context.settingsDataStore.edit { it[Keys.appearance] = value.name }

    suspend fun setFontScale(value: Float) =
        context.settingsDataStore.edit { it[Keys.fontScale] = value }

    suspend fun setLanguage(value: String) =
        context.settingsDataStore.edit { it[Keys.language] = value }

    /**
     * Fresh read of the stored settings. Used where the current value is
     * needed instead of the cached flow value (the request builder), so a
     * value that was stored before the process started is never missed.
     */
    suspend fun readSettings(): AppSettings = settings.first()

    /**
     * Single read of the custom instructions for both the Personalization
     * editor and the request builder.
     */
    suspend fun readSystemPrompt(): String = readSettings().systemPrompt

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

    suspend fun setThirdPartyEnabled(enabled: Boolean) = context.settingsDataStore.edit { prefs ->
        prefs[Keys.thirdPartyEnabled] = enabled
        if (!enabled && prefs[Keys.activeProvider] != AppSettings.LOCAL_PROVIDER_ID) {
            prefs[Keys.activeProvider] = -1L
            prefs[Keys.activeModel] = ""
        }
    }

    suspend fun setLocalModelsEnabled(enabled: Boolean) = context.settingsDataStore.edit { prefs ->
        prefs[Keys.localModelsEnabled] = enabled
        if (!enabled && prefs[Keys.activeProvider] == AppSettings.LOCAL_PROVIDER_ID) {
            prefs[Keys.activeProvider] = -1L
            prefs[Keys.activeModel] = ""
        }
    }

    suspend fun setAiChatTitles(enabled: Boolean) =
        context.settingsDataStore.edit { it[Keys.aiChatTitles] = enabled }

    suspend fun setLlamaThreads(value: Int) = context.settingsDataStore.edit { it[Keys.llamaThreads] = value.coerceAtLeast(0) }
    suspend fun setLlamaIdleMinutes(value: Int) = context.settingsDataStore.edit { it[Keys.llamaIdleMinutes] = value.coerceAtLeast(0) }
    suspend fun setDotprodFailed(value: Boolean) = context.settingsDataStore.edit { it[Keys.dotprodFailed] = value }

    suspend fun setEditorFontSize(value: Float) =
        context.settingsDataStore.edit { it[Keys.editorFontSize] = value.coerceIn(10f, 28f) }

    suspend fun setEditorWordWrap(value: Boolean) =
        context.settingsDataStore.edit { it[Keys.editorWordWrap] = value }

    suspend fun getAlpineProotConfig(): String =
        context.settingsDataStore.data.first()[Keys.alpineProotConfig] ?: "NORMAL"

    suspend fun setAlpineProotConfig(value: String) =
        context.settingsDataStore.edit { it[Keys.alpineProotConfig] = value }

    suspend fun getAlpineRelease(): String? =
        context.settingsDataStore.data.first()[Keys.alpineRelease]?.takeIf { it.isNotBlank() }

    suspend fun setAlpineRelease(value: String) =
        context.settingsDataStore.edit { it[Keys.alpineRelease] = value }

    suspend fun getAlpineSelfTest(): ApkSelfTestResult =
        readSelfTest(context.settingsDataStore.data.first())

    suspend fun setAlpineSelfTest(result: ApkSelfTestResult) =
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.selfTestStatus] = result.status.name
            if (result.rung != null) {
                prefs[Keys.selfTestRung] = result.rung
            } else {
                prefs.remove(Keys.selfTestRung)
            }
            prefs[Keys.selfTestAt] = result.timestampMs
            prefs[Keys.selfTestReport] = result.report
            prefs[Keys.selfTestVersion] = result.versionCode
            prefs[Keys.selfTestApkVersion] = result.apkVersion
            prefs[Keys.selfTestShim] = result.shim
        }

    suspend fun clearAlpineSelfTest() =
        context.settingsDataStore.edit { prefs ->
            prefs.remove(Keys.selfTestStatus)
            prefs.remove(Keys.selfTestRung)
            prefs.remove(Keys.selfTestAt)
            prefs.remove(Keys.selfTestReport)
            prefs.remove(Keys.selfTestVersion)
            prefs.remove(Keys.selfTestApkVersion)
            prefs.remove(Keys.selfTestShim)
        }

    suspend fun setModelEffort(key: String, effort: ModelEffort) =
        updateModelSetting(key) { it.copy(effort = effort) }

    suspend fun setModelSendThinking(key: String, mode: ThinkingMode) =
        updateModelSetting(key) { it.copy(sendThinking = mode) }

    /** Saves (or clears, when null) the per-model context length override. */
    suspend fun setModelContextOverride(key: String, tokens: Int?) =
        updateModelSetting(key) { it.copy(contextOverride = tokens?.takeIf { value -> value > 0 }) }

    suspend fun setModelTools(key: String, value: ToolsMode) = updateModelSetting(key) { it.copy(tools = value) }

    private suspend fun updateModelSetting(
        key: String,
        transform: (ModelSetting) -> ModelSetting,
    ) = context.settingsDataStore.edit { prefs ->
        val current = parseModelSettings(prefs[Keys.modelSettings]).toMutableMap()
        current[key] = transform(current[key] ?: ModelSetting())
        prefs[Keys.modelSettings] = encodeModelSettings(current)
    }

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

    private fun readSelfTest(prefs: Preferences): ApkSelfTestResult {
        val status = runCatching {
            ApkPackageManagerStatus.valueOf(prefs[Keys.selfTestStatus] ?: "NOT_TESTED")
        }.getOrDefault(ApkPackageManagerStatus.NOT_TESTED)
        return ApkSelfTestResult(
            status = status,
            rung = prefs[Keys.selfTestRung],
            timestampMs = prefs[Keys.selfTestAt] ?: 0L,
            report = prefs[Keys.selfTestReport] ?: "",
            versionCode = prefs[Keys.selfTestVersion] ?: 0,
            apkVersion = prefs[Keys.selfTestApkVersion] ?: "",
            shim = prefs[Keys.selfTestShim] ?: false,
        )
    }

    private fun parseModelSettings(raw: String?): Map<String, ModelSetting> {
        if (raw.isNullOrBlank()) return emptyMap()
        val root = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyMap()
        return root.mapNotNull { (key, value) ->
            val obj = value as? JsonObject ?: return@mapNotNull null
            key to ModelSetting(
                effort = ModelEffort.from(obj["effort"].stringValue()),
                sendThinking = ThinkingMode.from(obj["sendThinking"].stringValue()),
                contextOverride = obj["contextOverride"].intValue(),
                tools = ToolsMode.from(obj["tools"].stringValue()),
            )
        }.toMap()
    }

    private fun encodeModelSettings(map: Map<String, ModelSetting>): String = buildJsonObject {
        map.forEach { (key, setting) ->
            putJsonObject(key) {
                put("effort", setting.effort.name.lowercase())
                put("sendThinking", setting.sendThinking.name.lowercase())
                setting.contextOverride?.let { put("contextOverride", it) }
                put("tools", setting.tools.name.lowercase())
            }
        }
    }.toString()

    private fun JsonElement?.stringValue(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content
    }

    private fun JsonElement?.intValue(): Int? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content.toIntOrNull()
    }
}

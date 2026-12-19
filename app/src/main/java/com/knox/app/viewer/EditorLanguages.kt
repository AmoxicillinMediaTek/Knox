package com.knox.app.viewer

import android.content.Context
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.tm4e.core.registry.IThemeSource
import org.json.JSONObject

/**
 * Lazily loads the bundled TextMate grammars and themes once, on IO. Unknown
 * extensions and names deliberately fall back to plain text rather than
 * guessing a grammar that is not bundled.
 */
object EditorLanguages {
    private val lock = Any()

    @Volatile
    private var ready = false

    private var darkTheme: ThemeModel? = null
    private var lightTheme: ThemeModel? = null
    private var languageScopes: Map<String, String> = emptyMap()

    private val extensionLanguages = mapOf(
        "kt" to "kotlin",
        "kts" to "kotlin",
        "java" to "java",
        "py" to "python",
        "pyw" to "python",
        "js" to "javascript",
        "mjs" to "javascript",
        "cjs" to "javascript",
        "html" to "html",
        "htm" to "html",
        "xml" to "xml",
        "svg" to "xml",
        "md" to "markdown",
        "markdown" to "markdown",
        "lua" to "lua",
    )

    suspend fun ensureInitialized(context: Context) {
        if (ready) return
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (ready) return@synchronized
                val assets = context.applicationContext.assets
                runCatching {
                    FileProviderRegistry.getInstance().addFileProvider(AssetsFileResolver(assets))
                }
                val registry = ThemeRegistry.getInstance()
                darkTheme = loadTheme(registry, "darcula", true)
                lightTheme = loadTheme(registry, "quietlight", false)
                // More themes are useful for the registry, but the viewer only
                // uses the dark and light pair above.
                loadTheme(registry, "abyss", true)
                loadTheme(registry, "solarized_dark", true)
                runCatching { GrammarRegistry.getInstance().loadGrammars("textmate/languages.json") }
                languageScopes = runCatching { readLanguageScopes(assets) }.getOrDefault(emptyMap())
                ready = true
            }
        }
    }

    private fun loadTheme(registry: ThemeRegistry, name: String, dark: Boolean): ThemeModel? {
        val path = "textmate/$name.json"
        return runCatching {
            val stream = FileProviderRegistry.getInstance().tryGetInputStream(path)
                ?: return@runCatching null
            val model = ThemeModel(
                IThemeSource.fromInputStream(stream, path, null),
                name,
            ).apply { setDark(dark) }
            registry.loadTheme(model, false)
            model
        }.getOrNull()
    }

    private fun readLanguageScopes(assets: android.content.res.AssetManager): Map<String, String> {
        val text = assets.open("textmate/languages.json").use { input ->
            input.readBytes().decodeToString()
        }
        val root = JSONObject(text)
        val languages = root.optJSONArray("languages") ?: return emptyMap()
        val result = HashMap<String, String>()
        for (i in 0 until languages.length()) {
            val item = languages.optJSONObject(i) ?: continue
            val name = item.optString("name").lowercase()
            val scope = item.optString("scopeName")
            if (name.isNotBlank() && scope.isNotBlank()) result[name] = scope
        }
        return result
    }

    /** Scope for a filename, or null for plain text. */
    fun scopeFor(fileName: String): String? {
        if (!ready) return null
        val name = fileName.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "").lowercase()
        val language = extensionLanguages[ext]
            ?: name.lowercase().takeIf { it in languageScopes }
            ?: return null
        return languageScopes[language]
    }

    fun languageFor(fileName: String, autoComplete: Boolean = false): TextMateLanguage? {
        val scope = scopeFor(fileName) ?: return null
        return runCatching {
            TextMateLanguage.create(
                scope,
                GrammarRegistry.getInstance(),
                ThemeRegistry.getInstance(),
                autoComplete,
            )
        }.getOrNull()
    }

    /** A TextMate scheme for the requested theme; colors are applied by [applyColors]. */
    fun colorScheme(light: Boolean): TextMateColorScheme? {
        if (!ready) return null
        val model = (if (light) lightTheme else darkTheme) ?: return null
        val registry = ThemeRegistry.getInstance()
        return runCatching {
            // New TextMate analyzers read the registry's current theme, so keep
            // it in sync with the scheme chosen for the editor.
            registry.setTheme(model)
            TextMateColorScheme.create(registry, model).also { it.setTheme(model) }
        }.getOrNull()
    }

    /**
     * Must run after the scheme is attached to the editor: attaching reloads the
     * theme and would otherwise wipe these chrome overrides. Token colors from
     * the TextMate theme are kept.
     */
    fun applyColors(scheme: EditorColorScheme, light: Boolean) {
        val bg = if (light) 0xFFFFFFFF.toInt() else 0xFF1C1C1C.toInt()
        val text = if (light) 0xFF1F2937.toInt() else 0xFFE5E5E5.toInt()
        val gutter = if (light) 0xFF9CA3AF.toInt() else 0xFF6B7280.toInt()
        val current = if (light) 0xFFF0F0F0.toInt() else 0xFF262626.toInt()
        val selection = if (light) 0xFFBFD4FF.toInt() else 0xFF2F3E7A.toInt()
        val accent = 0xFF4D6BFE.toInt()
        scheme.setColor(EditorColorScheme.WHOLE_BACKGROUND, bg)
        scheme.setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, bg)
        scheme.setColor(EditorColorScheme.TEXT_NORMAL, text)
        scheme.setColor(EditorColorScheme.LINE_NUMBER, gutter)
        scheme.setColor(EditorColorScheme.LINE_NUMBER_CURRENT, gutter)
        scheme.setColor(EditorColorScheme.CURRENT_LINE, current)
        scheme.setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, selection)
        scheme.setColor(EditorColorScheme.SELECTION_INSERT, accent)
        scheme.setColor(EditorColorScheme.SELECTION_HANDLE, accent)
        scheme.setColor(EditorColorScheme.LINE_DIVIDER, 0)
        scheme.setColor(EditorColorScheme.PROBLEM_ERROR, 0xFFFF5C5C.toInt())
        scheme.setColor(EditorColorScheme.PROBLEM_WARNING, 0xFFFBBF24.toInt())
        scheme.setColor(EditorColorScheme.PROBLEM_TYPO, 0xFFFBBF24.toInt())
    }
}

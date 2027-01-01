package com.genui.learn.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "lumina_prefs")

data class UserSettings(
    val themeMode: String = "SYSTEM",
    val fontScale: Float = 1.0f,
    val activeProviderId: String? = null,
    val activeModel: String? = null,
    val reasoningEffort: String? = null,
    val customSystemPrompt: String = "",
    val floatingEnabled: Boolean = false,
    val webSearchMode: String = "AUTO",
    val webSearchProvider: String = "AUTO_FREE",
    val webSearchBaseUrl: String = "",
    val contextCompactEnabled: Boolean = true,
    val contextCompactThreshold: Int = AppPreferences.DEFAULT_CONTEXT_COMPACT_THRESHOLD,
    val longTermMemoryEnabled: Boolean = true,
)

class AppPreferences(private val context: Context) {
    private val kTheme = stringPreferencesKey("theme_mode")
    private val kFontScale = floatPreferencesKey("font_scale")
    private val kProvider = stringPreferencesKey("active_provider_id")
    private val kModel = stringPreferencesKey("active_model")
    private val kReasoningEffort = stringPreferencesKey("reasoning_effort")
    private val kPrompt = stringPreferencesKey("custom_system_prompt")
    private val kFloating = booleanPreferencesKey("floating_enabled")
    private val kWebSearchMode = stringPreferencesKey("web_search_mode")
    private val kWebSearchProvider = stringPreferencesKey("web_search_provider")
    private val kWebSearchBaseUrl = stringPreferencesKey("web_search_base_url")
    private val kContextCompactEnabled = booleanPreferencesKey("context_compact_enabled")
    private val kContextCompactThreshold = intPreferencesKey("context_compact_threshold")
    private val kLongTermMemoryEnabled = booleanPreferencesKey("long_term_memory_enabled")

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { p ->
        UserSettings(
            themeMode = p[kTheme] ?: "SYSTEM",
            fontScale = (p[kFontScale] ?: 1.0f).coerceIn(0.80f, 1.30f),
            activeProviderId = p[kProvider],
            activeModel = p[kModel],
            reasoningEffort = p[kReasoningEffort]?.takeIf { it.isNotBlank() },
            customSystemPrompt = p[kPrompt] ?: "",
            floatingEnabled = p[kFloating] ?: false,
            webSearchMode = p[kWebSearchMode] ?: "AUTO",
            webSearchProvider = p[kWebSearchProvider] ?: "AUTO_FREE",
            webSearchBaseUrl = p[kWebSearchBaseUrl] ?: "",
            contextCompactEnabled = p[kContextCompactEnabled] ?: true,
            contextCompactThreshold = (p[kContextCompactThreshold] ?: DEFAULT_CONTEXT_COMPACT_THRESHOLD)
                .takeIf { it > 0 } ?: DEFAULT_CONTEXT_COMPACT_THRESHOLD,
            longTermMemoryEnabled = p[kLongTermMemoryEnabled] ?: true,
        )
    }

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { it[kTheme] = mode }
    }

    suspend fun setFontScale(scale: Float) {
        context.dataStore.edit { it[kFontScale] = scale.coerceIn(0.80f, 1.30f) }
    }

    suspend fun setActiveModel(providerId: String, model: String) {
        context.dataStore.edit {
            it[kProvider] = providerId
            it[kModel] = model
        }
    }

    suspend fun clearActiveModel() {
        context.dataStore.edit {
            it.remove(kProvider)
            it.remove(kModel)
        }
    }

    suspend fun setReasoningEffort(effort: String?) {
        context.dataStore.edit {
            if (effort.isNullOrBlank()) {
                it.remove(kReasoningEffort)
            } else {
                it[kReasoningEffort] = effort
            }
        }
    }

    suspend fun setCustomSystemPrompt(prompt: String) {
        context.dataStore.edit { it[kPrompt] = prompt }
    }

    suspend fun setFloatingEnabled(enabled: Boolean) {
        context.dataStore.edit { it[kFloating] = enabled }
    }

    suspend fun setWebSearchMode(mode: String) {
        context.dataStore.edit { it[kWebSearchMode] = mode }
    }

    suspend fun setWebSearchProvider(provider: String) {
        context.dataStore.edit { it[kWebSearchProvider] = provider }
    }

    suspend fun setWebSearchBaseUrl(url: String) {
        context.dataStore.edit { it[kWebSearchBaseUrl] = url.trim() }
    }

    suspend fun setContextCompactEnabled(enabled: Boolean) {
        context.dataStore.edit { it[kContextCompactEnabled] = enabled }
    }

    suspend fun setContextCompactThreshold(threshold: Int) {
        context.dataStore.edit {
            it[kContextCompactThreshold] = threshold.coerceIn(4000, 1_000_000)
        }
    }

    suspend fun setLongTermMemoryEnabled(enabled: Boolean) {
        context.dataStore.edit { it[kLongTermMemoryEnabled] = enabled }
    }

    companion object {
        const val DEFAULT_CONTEXT_COMPACT_THRESHOLD = 48000
    }
}

package com.genui.learn.core.genui

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent measured-height cache (in dp) for WebView-backed KaTeX & Dynamic GenUI blocks.
 * Loads synchronously from SharedPreferences on cold start so reopening a conversation
 * renders every previously seen formula/component at its exact height on frame 0 (zero jump).
 */
internal object GenUiHeightCache {
    private const val PREFS_NAME = "lumina_genui_height_cache"
    private const val MAX_ENTRIES = 256
    private val cache = ConcurrentHashMap<Int, Int>()
    @Volatile
    private var loaded = false

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.all.forEach { (k, v) ->
                val keyInt = k.toIntOrNull()
                val valInt = v as? Int
                if (keyInt != null && valInt != null && valInt > 0) {
                    cache[keyInt] = valInt
                }
            }
            loaded = true
        }
    }

    fun get(context: Context, key: Int): Int? {
        ensureLoaded(context)
        return cache[key]
    }

    fun put(context: Context, key: Int, heightDp: Int) {
        ensureLoaded(context)
        if (cache[key] == heightDp) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (cache.size >= MAX_ENTRIES) {
            cache.clear()
            prefs.edit().clear().apply()
        }
        cache[key] = heightDp
        prefs.edit().putInt(key.toString(), heightDp).apply()
    }
}

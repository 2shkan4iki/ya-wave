package com.yawave.app

import android.content.Context
import java.io.File

/**
 * Process-wide Android application context holder shared between `:shared`
 * (settings storage, etc.) and `:shared-ui` (asset cache, font loading).
 */
object AndroidAppContext {
    @Volatile
    var context: Context? = null
        private set

    fun init(context: Context) {
        this.context = context.applicationContext
    }

    fun resolveCacheDir(): File {
        val base = context?.cacheDir
            ?: File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp")
        return File(base, "ya-wave-assets").apply { mkdirs() }
    }

    fun resolveConfigDir(): File {
        val base = context?.filesDir
            ?: context?.cacheDir
            ?: File(System.getProperty("java.io.tmpdir") ?: "/data/local/tmp")
        return File(base, "ya-wave").apply { mkdirs() }
    }
}

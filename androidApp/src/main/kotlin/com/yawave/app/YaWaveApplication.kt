package com.yawave.app

import android.app.Application
import android.content.ComponentCallbacks2
import com.yawave.app.applyPlatformTheme
import com.yawave.app.network.OfflineDownloadBridge
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.trimAndroidMemoryCaches
import com.yawave.app.offline.OfflineReserveBackgroundScheduler
import com.yawave.app.ui.state.createAppSettingsStorage

class YaWaveApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PlatformAssetStorage.init(this)
        applyPlatformTheme(createAppSettingsStorage().load().parsedThemeMode())
        val appCtx = applicationContext
        OfflineDownloadBridge.registerServiceHooks(
            onUpdate = { snapshot ->
                OfflineDownloadService.sync(appCtx, snapshot)
            },
            onStop = {
                OfflineDownloadService.stop(appCtx)
            },
        )
        OfflineReserveBackgroundScheduler.refresh()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            trimAndroidMemoryCaches(this)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        trimAndroidMemoryCaches(this)
    }
}

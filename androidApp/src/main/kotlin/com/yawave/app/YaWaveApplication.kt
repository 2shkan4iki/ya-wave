package com.yawave.app

import android.app.Application
import android.content.ComponentCallbacks2
import com.yawave.app.applyPlatformTheme
import com.yawave.app.audio.MediaPlaybackBridge
import com.yawave.app.network.OfflineDownloadBridge
import com.yawave.app.notifications.PlatformLocalNotifications
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.ui.assets.trimAndroidMemoryCaches
import com.yawave.app.offline.OfflineReserveBackgroundScheduler
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.ui.state.createAppSettingsStorage
import com.yawave.app.widget.WidgetBridge
import com.yawave.app.widget.WidgetUpdater
import java.util.concurrent.atomic.AtomicReference

class YaWaveApplication : Application() {
    private val initialSettingsRef = AtomicReference<PersistedSettings?>(null)

    internal fun consumeInitialSettings(): PersistedSettings? =
        initialSettingsRef.getAndSet(null)

    override fun onCreate() {
        super.onCreate()
        PlatformAssetStorage.init(this)
        val initialSettings = createAppSettingsStorage().load()
        initialSettingsRef.set(initialSettings)
        applyPlatformTheme(initialSettings.parsedThemeMode())
        val appCtx = applicationContext
        MediaPlaybackBridge.registerWidgetListener { snapshot ->
            WidgetUpdater.onPlaybackUpdated(appCtx, snapshot)
        }
        WidgetBridge.registerQuickItemsListener { items ->
            WidgetUpdater.onQuickItemsUpdated(appCtx, items)
        }
        OfflineDownloadBridge.registerServiceHooks(
            onUpdate = { snapshot ->
                OfflineDownloadService.sync(appCtx, snapshot)
            },
            onStop = {
                OfflineDownloadService.stop(appCtx)
            },
        )
        OfflineReserveBackgroundScheduler.refresh()
        PlatformLocalNotifications.refreshBackgroundSchedule(initialSettings)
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

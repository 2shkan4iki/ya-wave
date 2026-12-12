package com.yawave.app

import android.app.Application
import com.yawave.app.ui.assets.PlatformAssetStorage
import com.yawave.app.applyPlatformTheme
import com.yawave.app.offline.OfflineReserveBackgroundScheduler
import com.yawave.app.ui.state.createAppSettingsStorage

class YaWaveApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PlatformAssetStorage.init(this)
        applyPlatformTheme(createAppSettingsStorage().load().parsedThemeMode())
        OfflineReserveBackgroundScheduler.refresh()
    }
}

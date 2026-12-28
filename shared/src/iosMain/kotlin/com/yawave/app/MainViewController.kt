package com.yawave.app

import androidx.compose.ui.window.ComposeUIViewController
import com.yawave.app.network.SloplessService
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.createAppSettingsStorage
import kotlin.concurrent.Volatile

@Volatile
private var activeIosAppStore: AppStore? = null

fun MainViewController() = ComposeUIViewController {
    App(onStoreChanged = { activeIosAppStore = it })
}.also { controller ->
    IosPlatformAppearance.rootController = controller
    applyPlatformTheme(createAppSettingsStorage().load().parsedThemeMode())
}

fun onIosMemoryWarning() {
    runCatching { coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).memoryCache?.clear() }
    com.yawave.app.ui.components.MobileWaveBlobCache.clear()
    runCatching { activeIosAppStore?.trimMemoryCaches() }
    runCatching { SloplessService.clearCache() }
}

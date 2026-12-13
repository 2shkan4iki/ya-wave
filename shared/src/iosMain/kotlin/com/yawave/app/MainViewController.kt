package com.yawave.app

import androidx.compose.ui.window.ComposeUIViewController
import com.yawave.app.ui.state.createAppSettingsStorage

fun MainViewController() = ComposeUIViewController { App() }.also { controller ->
    IosPlatformAppearance.rootController = controller
    applyPlatformTheme(createAppSettingsStorage().load().parsedThemeMode())
}

fun onIosMemoryWarning() {
    runCatching { coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).memoryCache?.clear() }
    com.yawave.app.ui.components.MobileWaveBlobCache.clear()
}

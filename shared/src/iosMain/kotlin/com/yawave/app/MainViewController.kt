package com.yawave.app

import androidx.compose.ui.window.ComposeUIViewController
import com.yawave.app.ai.AiInferenceCoordinator
import com.yawave.app.network.SloplessService
import com.yawave.app.ui.assets.clearYaWaveImageMemoryCache
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.createAppSettingsStorage
import kotlin.concurrent.Volatile
import kotlinx.cinterop.ExperimentalForeignApi
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue

@Volatile
private var activeIosAppStore: AppStore? = null

fun MainViewController() = ComposeUIViewController {
    App(onStoreChanged = { activeIosAppStore = it })
}.also { controller ->
    IosPlatformAppearance.rootController = controller
    applyPlatformTheme(createAppSettingsStorage().load().parsedThemeMode())
}

@OptIn(ExperimentalForeignApi::class)
fun onIosMemoryWarning() {
    clearYaWaveImageMemoryCache()
    com.yawave.app.ui.components.MobileWaveBlobCache.clear()
    val store = activeIosAppStore
    if (store != null) {
        runCatching { store.trimMemoryCaches() }
    } else if (!AiInferenceCoordinator.isBusy) {
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
            AiInferenceCoordinator.tryReleaseIdleSessions()
        }
    }
    runCatching { SloplessService.clearCache() }
}

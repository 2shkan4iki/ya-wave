package com.yawave.app

import androidx.compose.ui.window.ComposeUIViewController
import com.yawave.app.ui.state.createAppSettingsStorage

fun MainViewController() = ComposeUIViewController { App() }.also { controller ->
    IosPlatformAppearance.rootController = controller
    applyPlatformTheme(createAppSettingsStorage().load().parsedThemeMode())
}

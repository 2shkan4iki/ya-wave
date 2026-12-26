package com.yawave.app

interface Platform {
    val name: String
    val isAndroid: Boolean get() = false
    val isIos: Boolean get() = false
    val isMobile: Boolean get() = isAndroid || isIos
    val isDesktop: Boolean get() = !isMobile
}

expect fun getPlatform(): Platform

expect fun applyPlatformTheme(mode: com.yawave.app.ui.state.ThemeMode)

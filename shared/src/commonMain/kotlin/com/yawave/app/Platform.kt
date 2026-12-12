package com.yawave.app

interface Platform {
    val name: String
    val isAndroid: Boolean get() = false
    val isIos: Boolean get() = false
    val isMobile: Boolean get() = isAndroid || isIos
}

expect fun getPlatform(): Platform

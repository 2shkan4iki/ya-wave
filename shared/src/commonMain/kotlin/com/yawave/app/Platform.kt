package com.yawave.app

interface Platform {
    val name: String
    val isAndroid: Boolean get() = false
}

expect fun getPlatform(): Platform

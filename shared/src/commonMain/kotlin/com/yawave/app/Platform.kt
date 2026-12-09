package com.yawave.app

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform

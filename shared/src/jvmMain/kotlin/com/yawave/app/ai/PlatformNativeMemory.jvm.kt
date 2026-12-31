package com.yawave.app.ai

import com.yawave.app.audio.JvmNativeAudioJni

internal actual fun trimPlatformNativeHeap() {
    JvmNativeAudioJni.trimNativeMemory()
}

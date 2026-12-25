package com.yawave.app.audio

/**
 * Callback invoked by `native-audio-desktop` (`desktop_jni_bridge.cpp`) during
 * in-process mono PCM16 track analysis. Returning `false` cancels decoding immediately.
 */
fun interface JvmNativePcmCallback {
    fun onPcmChunk(samples: ShortArray, count: Int): Boolean
}

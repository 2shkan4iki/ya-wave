package com.yawave.app.ui.wave

actual fun createFullscreenAuraGpuShader(): FullscreenAuraGpuShader? =
    createSkiaFullscreenAuraGpuShader(downscaleLargeCanvas = false)

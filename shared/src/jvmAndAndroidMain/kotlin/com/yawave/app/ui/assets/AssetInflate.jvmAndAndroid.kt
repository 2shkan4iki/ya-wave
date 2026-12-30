package com.yawave.app.ui.assets

import java.util.zip.Inflater

actual fun inflateZlib(compressed: ByteArray, expectedSize: Int): ByteArray? = runCatching {
    val inflater = Inflater()
    try {
        inflater.setInput(compressed)
        val out = ByteArray(expectedSize)
        var total = 0
        while (total < expectedSize && !inflater.finished()) {
            val read = inflater.inflate(out, total, expectedSize - total)
            if (read == 0) {
                if (inflater.needsInput() || inflater.needsDictionary()) break
            } else {
                total += read
            }
        }
        if (total == expectedSize) out else null
    } finally {
        inflater.end()
    }
}.getOrNull()

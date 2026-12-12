package com.yawave.app.offline.tinyml

internal fun instruction(opcode: Int, vararg modes: Int): Int {
    require(modes.size <= 7)
    return modes.foldIndexed(opcode or (modes.size shl 28)) { index, word, mode ->
        word or (mode shl (7 + index * 3))
    }
}

internal fun tinyMlProgram(vararg code: Int): TinyMlProgram {
    val words = IntArray(64 + code.size)
    words[0] = 0x54455336
    words[8] = 512
    words[9] = 120
    words[10] = 121
    words[11] = 32
    words[12] = 80
    words[13] = 384
    words[14] = 576
    words[15] = 576 + code.size
    words[16] = 122
    words[17] = 63
    words[18] = 1
    words[62] = 511
    words[63] = 576
    code.copyInto(words, 64)
    return TinyMlProgram.parse(words)
}

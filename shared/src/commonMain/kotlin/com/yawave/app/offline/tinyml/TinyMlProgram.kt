package com.yawave.app.offline.tinyml

class TinyMlException(message: String) : IllegalArgumentException(message)

internal fun fault(message: String): Nothing = throw TinyMlException(message)
internal fun requireArgs(args: IntArray, count: Int) {
    if (args.size < count) fault("TinyML requires $count operands, got ${args.size}")
}

/** Validated word-addressed TinyML 6SET ROM from the 8.24 interpreter. */
class TinyMlProgram private constructor(internal val rom: IntArray) {
    val ramSize = rom[8]
    val romSize get() = rom.size
    val pcAddress = rom[9]
    val stackPointerAddress = rom[10]
    val ioBufferAddress = rom[11]
    val ioBufferSize = rom[12]
    val startStackAddress = rom[13]
    val codeStart = rom[14]
    val codeFinish = rom[15]
    val globalReturnAddress = rom[16]
    val maxStackPointerAddress = rom[62]
    internal val entryPoints = rom.copyOfRange(rom[17], rom[17] + rom[18])
    val entryCount get() = entryPoints.size

    fun words(): IntArray = rom.copyOf()

    companion object {
        fun parse(words: IntArray): TinyMlProgram {
            if (words.size < 63) fault("TinyML header is truncated")
            if (words[0] != 0x54455336 || words[1] != 0) fault("Unsupported TinyML format")
            val ramSize = words[8]
            if (ramSize <= 128 || ramSize >= 0x800000) fault("Invalid TinyML RAM size")
            for (index in intArrayOf(9, 10, 11, 13, 16, 62)) {
                if (words[index] !in 0 until ramSize) fault("Invalid TinyML header address $index")
            }
            val ioBase = words[11]
            if (words[12] < 0 || ioBase.toLong() + words[12] > ramSize) fault("Invalid TinyML IO range")
            if (ioBase > words.size) fault("TinyML initial RAM prefix exceeds ROM")
            if (words[14] < ramSize || words[14] >= words[15] ||
                words[15].toLong() > ramSize.toLong() + words.size) fault("Invalid TinyML code range")
            val table = words[17]
            val entries = words[18]
            if (table !in 0 until ramSize || entries !in 1..128 ||
                table.toLong() + entries > words.size) fault("Invalid TinyML entry table")
            return TinyMlProgram(words.copyOf())
        }
    }
}

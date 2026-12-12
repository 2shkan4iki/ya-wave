package com.yawave.app.offline.tinyml

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

/** TinyML 8.24 scalar handlers; operands have already passed address-mode decoding. */
internal fun TinyMlVm.executeScalar(opcode: Int, args: IntArray): Boolean {
    val count = when (opcode) {
        in 1..9, in 12..21, 23, 24, in 27..30, in 38..40, 64 -> 3
        10, 11, 22, 25, in 32..37, 42 -> 2
        26, in 43..45, in 47..49 -> 1
        41, 65 -> 4
        46, 67 -> 7
        66 -> 5
        else -> return false
    }
    requireArgs(args, count)
    if (opcode in 1..25 || opcode in 32..36 || opcode == 43 || opcode == 44 || opcode in 47..49) {
        memory.checkRamRange(args[0], 1)
    }
    fun put(value: Int) = memory.write(args[0], value)
    fun putFloat(value: Float) = put(value.toRawBits())
    fun bit(value: Boolean) = if (value) 1 else 0
    fun float(index: Int) = Float.fromBits(args[index])

    when (opcode) {
        1 -> put(args[1] + args[2])
        2 -> putFloat(float(1) + float(2))
        3 -> put(args[1] - args[2])
        4 -> putFloat(float(1) - float(2))
        5 -> put(args[1] * args[2])
        6 -> putFloat(float(1) * float(2))
        7, 9 -> {
            if (args[2] == 0 || (args[1] == Int.MIN_VALUE && args[2] == -1)) {
                fault("Invalid TinyML signed division")
            }
            put(if (opcode == 7) args[1] / args[2] else args[1] % args[2])
        }
        8 -> putFloat(float(1) / float(2))
        10 -> {
            val value = float(1)
            if (!value.isFinite() || value < -2147483648f || value >= 2147483648f) {
                fault("TinyML float is outside Int32 range")
            }
            put(value.toInt())
        }
        11 -> putFloat(args[1].toFloat())
        12 -> put(bit(args[1] > args[2]))
        13 -> put(bit(float(1) > float(2)))
        14 -> put(bit(args[1] >= args[2]))
        15 -> put(bit(float(1) >= float(2)))
        16 -> put(bit(args[1] == args[2]))
        17 -> put(bit(float(1) == float(2)))
        18 -> put(bit(args[1] != args[2]))
        19 -> put(bit(float(1) != float(2)))
        20 -> put(args[1] and args[2])
        21 -> put(args[1] or args[2])
        22 -> put(args[1].inv())
        23 -> put(tinyMlShiftLeft(args[1], args[2]))
        24 -> put(tinyMlShiftRight(args[1], args[2]))
        25 -> put(args[1])
        26 -> memory.write(program.pcAddress, args[0])
        in 27..30 -> {
            val take = when (opcode) {
                27 -> args[0] > args[1]
                28 -> float(0) > float(1)
                29 -> args[0] >= args[1]
                else -> float(0) >= float(1)
            }
            if (take) memory.write(program.pcAddress, args[2])
        }
        32 -> putFloat(exp(float(1)))
        33 -> putFloat(ln(abs(float(1))))
        34 -> putFloat(sin(float(1)))
        35 -> putFloat(cos(float(1)))
        36 -> putFloat(atan(float(1)))
        in 37..41 -> {
            val format = memory.readString(args[1])
            val values: List<Any> = when (opcode) {
                38 -> listOf(args[2])
                39 -> listOf(float(2))
                40 -> listOf(memory.readString(args[2]))
                41 -> listOf(args[2], args[3])
                else -> emptyList()
            }
            if (args[0] >= 1 && args[0] <= environment.logLevel) {
                environment.log(TinyMlLog(args[0], format, values))
            }
        }
        42 -> {
            val message = memory.readString(args[1])
            if (args[0] == 0) fault("TinyML assertion: " + message)
        }
        43 -> {
            val seconds = environment.unixSeconds()
            if (seconds < Int.MIN_VALUE.toLong() || seconds > Int.MAX_VALUE.toLong()) {
                fault("TinyML Unix seconds are outside Int32 range")
            }
            put(seconds.toInt())
        }
        44 -> {
            randomState += -7046029254386353131L
            var value = randomState
            value = (value xor (value ushr 30)) * -4658895280553007687L
            value = (value xor (value ushr 27)) * -7723592293110705685L
            put((value xor (value ushr 31)).toInt() and Int.MAX_VALUE)
        }
        45 -> {
            if (args[0] < 0) fault("TinyML seed must be nonnegative")
            randomState = args[0].toLong()
        }
        46 -> {
            memory.checkRamRange(args[0], 6)
            repeat(6) { memory.write(args[0] + it, args[it + 1]) }
        }
        47 -> put(elapsedMicros().toInt())
        48 -> put(0x01350115)
        49 -> put(environment.logLevel)
        64 -> {
            if (args[2] !in 0 until 0x800000) fault("Invalid TinyML copy length")
            consumeWork(args[2].toLong())
            memory.copy(args[1], args[0], args[2])
        }
        65 -> {
            memory.stridedRam(args[0], args[1], args[2])
            consumeWork(args[2].toLong())
            repeat(args[2]) {
                if (it and 1023 == 0) environment.checkCancelled()
                memory.write(args[0] + it * args[1], args[3])
            }
        }
        66 -> {
            memory.stridedRam(args[0], args[1], args[2])
            consumeWork(args[2].toLong())
            repeat(args[2]) {
                if (it and 1023 == 0) environment.checkCancelled()
                val address = args[0] + it * args[1]
                val scaled = float(3) * Float.fromBits(memory.readRam(address))
                memory.write(address, (scaled + float(4)).toRawBits())
            }
        }
        67 -> {
            val source = memory.source(args[2])
            memory.stridedRam(args[0], args[1], args[4])
            source.strided(args[3], args[4])
            consumeWork(args[4].toLong())
            repeat(args[4]) {
                if (it and 1023 == 0) environment.checkCancelled()
                val destination = args[0] + it * args[1]
                val left = float(5) * Float.fromBits(memory.readRam(destination))
                val right = float(6) * Float.fromBits(source.read(source.offset + it * args[3]))
                memory.write(destination, (left + right).toRawBits())
            }
        }
    }
    return true
}

private fun tinyMlShiftLeft(value: Int, count: Int): Int = when {
    count >= 32 -> 0
    count <= -32 -> value shr 31
    count >= 0 -> value shl count
    else -> value shr -count
}

private fun tinyMlShiftRight(value: Int, count: Int): Int = when {
    count >= 32 -> value shr 31
    count <= -32 -> 0
    count >= 0 -> value shr count
    else -> value shl -count
}

package com.yawave.app.offline.tinyml

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.abs
import kotlin.math.pow

/** The vector ISA recovered from the pinned Maple 8.24 interpreter. */
internal fun TinyMlVm.executeVector(opcode: Int, args: IntArray): Boolean {
    when (opcode) {
        in 68..78 -> {
            val count = when (opcode) {
                68, 71, 75, 76 -> 5
                69 -> 6
                70 -> 4
                77 -> 3
                else -> 7
            }
            requireArgs(args, count)
            when (opcode) {
                68 -> {
                    val source = memory.source(args[2])
                    memory.stridedRam(args[0], args[1], args[4])
                    source.strided(args[3], args[4])
                    vectorWork(args[4]) { i ->
                        val dst = args[0] + i * args[1]
                        val product = Float.fromBits(memory.readRam(dst)) *
                            Float.fromBits(source.read(source.offset + i * args[3]))
                        memory.write(dst, product.toRawBits())
                    }
                }
                69 -> {
                    val left = memory.source(args[1])
                    val right = memory.source(args[3])
                    left.strided(args[2], args[5])
                    right.strided(args[4], args[5])
                    memory.checkRamRange(args[0], 1)
                    var sum = 0.0
                    vectorWork(args[5]) { i ->
                        val product = Float.fromBits(left.read(left.offset + i * args[2])) *
                            Float.fromBits(right.read(right.offset + i * args[4]))
                        sum += product.toDouble()
                    }
                    memory.write(args[0], sum.toFloat().toRawBits())
                }
                70, 71 -> {
                    val source = memory.source(args[1])
                    source.strided(args[2], args[3])
                    memory.checkRamRange(args[0], 1)
                    val p = if (opcode == 71) Float.fromBits(args[4]).toDouble() else 0.0
                    var sum = 0.0
                    vectorWork(args[3]) { i ->
                        val value = Float.fromBits(source.read(source.offset + i * args[2])).toDouble()
                        sum += when {
                            opcode == 70 -> value
                            p == 1.0 -> abs(value)
                            p == 2.0 -> value * value
                            else -> abs(value).pow(p)
                        }
                    }
                    val result = if (opcode == 70) sum else sum.pow(1.0 / p)
                    memory.write(args[0], result.toFloat().toRawBits())
                }
                72 -> {
                    val indices = memory.source(args[2])
                    memory.stridedRam(args[0], args[1], args[4])
                    indices.strided(args[3], args[4])
                    vectorWork(args[4]) { i ->
                        val index = indices.read(indices.offset + i * args[3])
                        val address = indexedAddress(args[0], index, args[1])
                        val scaled = Float.fromBits(args[5]) * Float.fromBits(memory.readRam(address))
                        memory.write(address, (scaled + Float.fromBits(args[6])).toRawBits())
                    }
                }
                73 -> {
                    val source = memory.source(args[2])
                    val indices = memory.source(args[4])
                    memory.stridedRam(args[0], args[1], args[6])
                    source.strided(args[3], args[6])
                    indices.strided(args[5], args[6])
                    vectorWork(args[6]) { i ->
                        val index = indices.read(indices.offset + i * args[5])
                        if (index !in 0 until source.size) fault("Invalid TinyML gather index")
                        memory.write(args[0] + i * args[1], source.read(indexedAddress(source.offset, index, args[3])))
                    }
                }
                74 -> argsort(args)
                75 -> {
                    val indices = memory.source(args[2])
                    memory.stridedRam(args[0], args[1], args[4])
                    indices.strided(args[3], args[4])
                    if (args[4] > memory.ramSize) fault("TinyML reorder exceeds memory budget")
                    consumeWork(args[4].toLong() * 2)
                    val saved = IntArray(args[4])
                    repeat(args[4]) { i ->
                        if (i and 1023 == 0) environment.checkCancelled()
                        saved[i] = memory.readRam(indexedAddress(args[0], indices.read(indices.offset + i * args[3]), args[1]))
                    }
                    repeat(args[4]) { i ->
                        if (i and 1023 == 0) environment.checkCancelled()
                        memory.write(args[0] + i * args[1], saved[i])
                    }
                }
                76 -> {
                    val source = memory.source(args[1])
                    source.strided(args[2], args[3])
                    memory.checkRamRange(args[0], 1)
                    var best = -1
                    var bestValue = 0f
                    vectorWork(args[3]) { i ->
                        val value = Float.fromBits(source.read(source.offset + i * args[2])) * args[4].toFloat()
                        if (best == -1 || value < bestValue) { best = i; bestValue = value }
                    }
                    memory.write(args[0], best)
                }
                77 -> {
                    memory.stridedRam(args[0], args[1], args[2])
                    vectorWork(args[2] / 2) { i ->
                        val left = args[0] + i * args[1]
                        val right = args[0] + (args[2] - i - 1) * args[1]
                        val saved = memory.readRam(left)
                        memory.write(left, memory.readRam(right))
                        memory.write(right, saved)
                    }
                }
                78 -> {
                    val source = memory.source(args[1])
                    source.strided(args[2], args[3])
                    memory.checkRamRange(args[0], 1)
                    var low = 0
                    var high = args[3]
                    while (low < high) {
                        consumeWork(1)
                        val mid = low + (high - low) / 2
                        val word = source.read(source.offset + mid * args[2])
                        val less = if (args[6] > 0) {
                            checkedProduct(word, args[5]) < checkedProduct(args[4], args[5])
                        } else {
                            Float.fromBits(word) * args[5].toFloat() < Float.fromBits(args[4]) * args[5].toFloat()
                        }
                        if (less) low = mid + 1 else high = mid
                    }
                    memory.write(args[0], low)
                }
            }
        }
        in 80..84 -> {
            requireArgs(args, 4)
            memory.stridedRam(args[0], args[1], args[2])
            vectorWork(args[2]) { i ->
                val address = args[0] + i * args[1]
                val word = memory.readRam(address)
                val result = when (opcode) {
                    80 -> args[3] + i
                    81 -> (args[3].toFloat() + i.toFloat()).toRawBits()
                    82 -> (1f / (Float.fromBits(word) + Float.fromBits(args[3]))).toRawBits()
                    83 -> (if (Float.fromBits(word) >= Float.fromBits(args[3])) 1f else 0f).toRawBits()
                    else -> if (word >= args[3]) 1 else 0
                }
                memory.write(address, result)
            }
        }
        in 90..96 -> {
            requireArgs(args, 3)
            memory.stridedRam(args[0], args[1], args[2])
            vectorWork(args[2]) { index ->
                val address = args[0] + index * args[1]
                val raw = memory.readRam(address)
                val value = Float.fromBits(raw)
                val result = when (opcode) {
                    90 -> raw and Int.MAX_VALUE
                    91 -> exp(value).toRawBits()
                    92 -> ln(Float.fromBits(raw and Int.MAX_VALUE)).toRawBits()
                    93 -> {
                        if (!value.isFinite() || value.toDouble() < Long.MIN_VALUE.toDouble() ||
                            value.toDouble() >= 9_223_372_036_854_775_808.0
                        ) fault("Float value is outside signed 64-bit range")
                        value.toLong().toInt()
                    }
                    94 -> raw.toFloat().toRawBits()
                    95 -> if (value >= 0f) raw else 0
                    else -> if (value >= 0f) raw else (exp(value) - 1f).toRawBits()
                }
                memory.write(address, result)
            }
        }
        in 100..102 -> executeMatrix(opcode, args)
        103 -> {
            requireArgs(args, 3)
            val start = args[0]
            val columns = args[1]
            val rows = args[2]
            val size = columns.toLong() * rows
            if (start < 0 || columns < 0 || rows < 0 || size != memory.ramSize.toLong()) {
                fault("Transpose requires a whole RAM matrix")
            }
            memory.checkRamRange(start, size.toInt())
            consumeWork(size)
            val snapshot = snapshotRam()
            repeat(rows) { row ->
                environment.checkCancelled()
                repeat(columns) { column ->
                    if (column and 1023 == 0) environment.checkCancelled()
                    memory.write(start + row * columns + column, snapshot[row + column * rows])
                }
            }
        }
        else -> return false
    }
    return true
}

private fun indexedAddress(start: Int, index: Int, stride: Int): Int {
    val address = start.toLong() + index.toLong() * stride
    if (address !in 0..Int.MAX_VALUE.toLong()) fault("TinyML indexed address overflow")
    return address.toInt()
}

private fun checkedProduct(left: Int, right: Int): Int {
    val product = left.toLong() * right
    if (product !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) fault("TinyML signed product overflow")
    return product.toInt()
}

internal inline fun TinyMlVm.vectorWork(count: Int, action: (Int) -> Unit) {
    consumeWork(count.toLong())
    repeat(count) { i ->
        if (i and 1023 == 0) environment.checkCancelled()
        action(i)
    }
}

/** Stable merge sort gives deterministic finite-key ties without relying on platform sort. */
private fun TinyMlVm.argsort(args: IntArray) {
    val source = memory.source(args[0])
    val count = args[4]
    if (count !in 0 until memory.ramSize) fault("Invalid TinyML argsort length")
    source.strided(args[1], count)
    memory.stridedRam(args[2], args[3], count)
    val words = IntArray(count)
    vectorWork(count) { i -> words[i] = source.read(source.offset + i * args[1]) }
    var order = IntArray(count) { it }
    var temp = IntArray(count)
    var width = 1
    fun less(left: Int, right: Int): Boolean = if (args[6] > 0) {
        words[left].toLong() * args[5] < words[right].toLong() * args[5]
    } else {
        Float.fromBits(words[left]) * args[5].toFloat() < Float.fromBits(words[right]) * args[5].toFloat()
    }
    while (width < count) {
        consumeWork(count.toLong())
        var start = 0
        while (start < count) {
            environment.checkCancelled()
            val middle = minOf(start + width, count)
            val end = minOf(start + width * 2, count)
            var left = start
            var right = middle
            for (target in start until end) {
                if (target and 1023 == 0) environment.checkCancelled()
                temp[target] = if (left < middle && (right >= end || !less(order[right], order[left]))) {
                    order[left++]
                } else order[right++]
            }
            start = end
        }
        val swap = order
        order = temp
        temp = swap
        width *= 2
    }
    vectorWork(count) { i -> memory.write(args[2] + i * args[3], order[i]) }
}

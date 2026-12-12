package com.yawave.app.offline.tinyml

/** Matrix storage and loop order match the column-major Maple interpreter. */
internal fun TinyMlVm.executeMatrix(opcode: Int, args: IntArray) {
    when (opcode) {
        100 -> matrixVector(args)
        101 -> rankOne(args)
        102 -> matrixMultiply(args)
        else -> fault("Unsupported TinyML matrix opcode $opcode")
    }
}

private fun TinyMlVm.matrixVector(args: IntArray) {
    requireArgs(args, 6)
    val descriptor = matrixDescriptor(args[5])
    val xStride = descriptor[0]
    val yStride = descriptor[1]
    val leading = descriptor[2]
    val transpose = descriptor[3] != 0
    val rows = descriptor[4]
    val columns = descriptor[5]
    val a = memory.source(args[1])
    val x = memory.source(args[2])
    checkMatrix(a.offset, leading, rows, columns, a.size)
    val outputCount = if (transpose) columns else rows
    val inputCount = if (transpose) rows else columns
    x.strided(xStride, inputCount)
    memory.stridedRam(args[0], yStride, outputCount)
    matrixWork(outputCount.toLong(), inputCount.toLong() + 1)
    val alpha = Float.fromBits(args[3])
    val beta = Float.fromBits(args[4])
    repeat(outputCount) { i ->
        environment.checkCancelled()
        var sum = 0.0
        repeat(inputCount) { k ->
            if (k and 1023 == 0) environment.checkCancelled()
            val aIndex = if (transpose) a.offset + k + i * leading else a.offset + i + k * leading
            val product = Float.fromBits(a.read(aIndex)) * Float.fromBits(x.read(x.offset + k * xStride))
            sum += product.toDouble()
        }
        val address = args[0] + i * yStride
        val scaledDot = alpha * sum.toFloat()
        val scaledOld = beta * Float.fromBits(memory.readRam(address))
        memory.write(address, (scaledDot + scaledOld).toRawBits())
    }
}

private fun TinyMlVm.rankOne(args: IntArray) {
    requireArgs(args, 6)
    val descriptor = matrixDescriptor(args[5])
    val xStride = descriptor[0]
    val yStride = descriptor[1]
    val rows = descriptor[2]
    val columns = descriptor[3]
    val leading = args[1]
    val x = memory.source(args[2])
    val y = memory.source(args[3])
    checkMatrix(args[0], leading, rows, columns, memory.ramSize)
    x.strided(xStride, rows)
    y.strided(yStride, columns)
    matrixWork(columns.toLong(), rows.toLong() + 1)
    val alpha = Float.fromBits(args[4])
    repeat(columns) { j ->
        environment.checkCancelled()
        val scaledY = alpha * Float.fromBits(y.read(y.offset + j * yStride))
        repeat(rows) { i ->
            if (i and 1023 == 0) environment.checkCancelled()
            val address = args[0] + i + j * leading
            val product = scaledY * Float.fromBits(x.read(x.offset + i * xStride))
            memory.write(address, (Float.fromBits(memory.readRam(address)) + product).toRawBits())
        }
    }
}

private fun TinyMlVm.matrixMultiply(args: IntArray) {
    requireArgs(args, 7)
    val dimensions = matrixDescriptor(args[5])
    val flags = matrixDescriptor(args[6])
    val cLeading = dimensions[0]
    val aLeading = dimensions[1]
    val bLeading = dimensions[2]
    val rows = dimensions[3]
    val columns = dimensions[4]
    val inner = dimensions[5]
    val transposeA = flags[0] != 0
    val transposeB = flags[1] != 0
    val a = memory.source(args[1])
    val b = memory.source(args[2])
    checkMatrix(args[0], cLeading, rows, columns, memory.ramSize)
    checkMatrix(a.offset, aLeading, if (transposeA) inner else rows, if (transposeA) rows else inner, a.size)
    checkMatrix(b.offset, bLeading, if (transposeB) columns else inner, if (transposeB) inner else columns, b.size)
    matrixWork(rows.toLong(), columns.toLong(), inner.toLong() + 1)
    if (rows == 0 || columns == 0) return
    val alpha = Float.fromBits(args[3])
    val beta = Float.fromBits(args[4])
    repeat(columns) { j ->
        environment.checkCancelled()
        repeat(rows) { i ->
            environment.checkCancelled()
            var sum = 0.0
            repeat(inner) { k ->
                if (k and 1023 == 0) environment.checkCancelled()
                val aIndex = if (transposeA) a.offset + k + i * aLeading else a.offset + i + k * aLeading
                val bIndex = if (transposeB) b.offset + j + k * bLeading else b.offset + k + j * bLeading
                val product = Float.fromBits(a.read(aIndex)) * Float.fromBits(b.read(bIndex))
                sum += product.toDouble()
            }
            val address = args[0] + i + j * cLeading
            val scaledDot = alpha * sum.toFloat()
            val scaledOld = beta * Float.fromBits(memory.readRam(address))
            memory.write(address, (scaledDot + scaledOld).toRawBits())
        }
    }
}

/** Both descriptor variants guard six words, including the two-word flags variant. */
private fun TinyMlVm.matrixDescriptor(address: Int): IntArray {
    memory.checkRamRange(address, 6)
    return IntArray(6) { memory.readRam(address + it) }
}

private fun checkMatrix(start: Int, leading: Int, rows: Int, columns: Int, size: Int) {
    if (rows < 0 || columns < 0 || leading < rows) fault("Invalid TinyML matrix dimensions")
    checkTinyMlRange(start, columns.toLong() * leading, size)
}

private fun TinyMlVm.matrixWork(vararg factors: Long) {
    var count = 1L
    for (factor in factors) {
        if (factor < 0 || (factor != 0L && count > Long.MAX_VALUE / factor)) fault("TinyML work budget exceeded")
        count *= factor
    }
    consumeWork(count)
}

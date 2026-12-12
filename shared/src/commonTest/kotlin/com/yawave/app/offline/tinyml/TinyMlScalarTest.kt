package com.yawave.app.offline.tinyml

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TinyMlScalarTest {
    private fun vm(environment: TinyMlEnvironment = TinyMlEnvironment()) =
        TinyMlVm(tinyMlProgram(instruction(26, 0), 0), environment = environment)

    private fun TinyMlVm.value(opcode: Int, vararg values: Int): Int {
        assertTrue(executeScalar(opcode, intArrayOf(140, *values)))
        return memory.readRam(140)
    }

    @Test
    fun integerMathWrapsAndDivisionAndRemainderAreSigned() {
        val vm = vm()
        assertEquals(Int.MIN_VALUE, vm.value(1, Int.MAX_VALUE, 1))
        assertEquals(Int.MAX_VALUE, vm.value(3, Int.MIN_VALUE, 1))
        assertEquals(-2, vm.value(5, Int.MAX_VALUE, 2))
        assertEquals(-2, vm.value(7, -7, 3))
        assertEquals(-1, vm.value(9, -7, 3))
        for (opcode in listOf(7, 9)) {
            assertFailsWith<TinyMlException> { vm.value(opcode, 1, 0) }
            assertFailsWith<TinyMlException> { vm.value(opcode, Int.MIN_VALUE, -1) }
        }
    }

    @Test
    fun floatMathUsesWordsAndIeeeComparisons() {
        val vm = vm()
        assertEquals(3.5f.toRawBits(), vm.value(2, 1.5f.toRawBits(), 2f.toRawBits()))
        assertEquals((-0.5f).toRawBits(), vm.value(4, 1.5f.toRawBits(), 2f.toRawBits()))
        assertEquals(3f.toRawBits(), vm.value(6, 1.5f.toRawBits(), 2f.toRawBits()))
        assertEquals(Float.POSITIVE_INFINITY.toRawBits(), vm.value(8, 1f.toRawBits(), 0f.toRawBits()))
        assertTrue(Float.fromBits(vm.value(8, 0f.toRawBits(), 0f.toRawBits())).isNaN())
        for (opcode in listOf(13, 15, 17)) assertEquals(0, vm.value(opcode, Float.NaN.toRawBits(), 0))
        assertEquals(1, vm.value(19, Float.NaN.toRawBits(), 0))
        assertEquals(1, vm.value(17, (-0f).toRawBits(), 0f.toRawBits()))
        for ((opcode, left, right) in listOf(Triple(12, 2, 1), Triple(14, -1, -1), Triple(16, 7, 7), Triple(18, 3, 4))) {
            assertEquals(1, vm.value(opcode, left, right))
        }
    }

    @Test
    fun conversionsRejectNonfiniteAndOutOfRangeInsteadOfSaturating() {
        val vm = vm()
        assertEquals(-12, vm.value(10, (-12.9f).toRawBits()))
        assertEquals(Int.MIN_VALUE, vm.value(10, Int.MIN_VALUE.toFloat().toRawBits()))
        assertEquals(16777216f.toRawBits(), vm.value(11, 16777217))
        for (value in listOf(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, 2147483648f, -2147483904f)) {
            assertFailsWith<TinyMlException> { vm.value(10, value.toRawBits()) }
        }
    }

    @Test
    fun signedShiftCountsReverseDirectionAndDoNotMaskAtThirtyTwo() {
        val vm = vm()
        assertEquals(4, vm.value(23, 2, 1))
        assertEquals(-2, vm.value(23, -8, -2))
        assertEquals(-1, vm.value(23, -8, Int.MIN_VALUE))
        assertEquals(0, vm.value(23, -8, 32))
        assertEquals(-1, vm.value(24, -8, 32))
        assertEquals(0, vm.value(24, -8, Int.MIN_VALUE))
        assertEquals(16, vm.value(24, 8, -1))
        assertEquals(0x20, vm.value(20, 0x30, 0x21))
        assertEquals(0x31, vm.value(21, 0x30, 0x21))
        assertEquals(-1, vm.value(22, 0))
        assertEquals(0x7fc01234, vm.value(25, 0x7fc01234))
    }

    @Test
    fun jumpsUseDifferentIntegerAndFloatPredicates() {
        val vm = vm()
        assertTrue(vm.executeScalar(26, intArrayOf(222)))
        assertEquals(222, vm.memory.readRam(vm.program.pcAddress))
        for (opcode in listOf(27, 29)) {
            vm.executeScalar(opcode, intArrayOf(4, 3, 99))
            assertEquals(99, vm.memory.readRam(vm.program.pcAddress))
        }
        vm.executeScalar(28, intArrayOf(4f.toRawBits(), 3f.toRawBits(), 100))
        assertEquals(100, vm.memory.readRam(vm.program.pcAddress))
        vm.executeScalar(30, intArrayOf(4f.toRawBits(), 4f.toRawBits(), 101))
        assertEquals(101, vm.memory.readRam(vm.program.pcAddress))
        vm.executeScalar(28, intArrayOf(Float.NaN.toRawBits(), 0, 999))
        assertEquals(101, vm.memory.readRam(vm.program.pcAddress))
    }

    @Test
    fun transcendentalsAndClockWriteRawFloatAndIntegerResults() {
        val vm = vm(TinyMlEnvironment(unixSeconds = { 1234L }, logLevel = 3))
        assertEquals(1f.toRawBits(), vm.value(32, 0))
        assertEquals(0f.toRawBits(), vm.value(33, (-1f).toRawBits()))
        assertEquals(0f.toRawBits(), vm.value(34, 0))
        assertEquals(1f.toRawBits(), vm.value(35, 0))
        assertEquals(0f.toRawBits(), vm.value(36, 0))
        assertEquals(1234, vm.value(43))
        assertEquals(0x01350115, vm.value(48))
        assertEquals(3, vm.value(49))
        assertFailsWith<TinyMlException> { this.vm(TinyMlEnvironment(unixSeconds = { 2147483648L })).value(43) }
        var nanos = 1_000_000L
        val timed = this.vm(TinyMlEnvironment(nanoTime = { nanos }))
        nanos += 2_345_678L
        assertEquals(2345, timed.value(47))
    }

    @Test
    fun splitMixSequenceIsDeterministicAndNegativeSeedsFail() {
        val vm = vm()
        vm.executeScalar(45, intArrayOf(0))
        assertEquals(listOf(2065550767, 565798388, 607567, 1917616620), List(4) { vm.value(44) })
        vm.executeScalar(45, intArrayOf(0))
        assertEquals(2065550767, vm.value(44))
        assertFailsWith<TinyMlException> { vm.executeScalar(45, intArrayOf(-1)) }
    }

    @Test
    fun copySixAndBlockCopyPreserveRawWordsAndOverlapSnapshot() {
        val vm = vm()
        vm.executeScalar(46, intArrayOf(140, 1, 2, 3, 4, 5, 6))
        vm.executeScalar(64, intArrayOf(141, 140, 5))
        assertContentEquals(intArrayOf(1, 1, 2, 3, 4, 5), vm.snapshotRam().sliceArray(140..145))
        vm.executeScalar(64, intArrayOf(150, 512, 1))
        assertEquals(0x54455336, vm.memory.readRam(150))
        assertFailsWith<TinyMlException> { vm.executeScalar(64, intArrayOf(150, 511, 2)) }
        assertFailsWith<TinyMlException> { vm.executeScalar(46, intArrayOf(509, 1, 2, 3, 4, 5, 6)) }
    }

    @Test
    fun stridedFillAndAffineOperationsExecuteSequentially() {
        val vm = vm()
        vm.executeScalar(65, intArrayOf(140, 2, 3, 1f.toRawBits()))
        vm.executeScalar(66, intArrayOf(140, 2, 3, 2f.toRawBits(), 3f.toRawBits()))
        assertEquals(5f.toRawBits(), vm.memory.readRam(144))
        assertEquals(0, vm.memory.readRam(141))
        vm.executeScalar(66, intArrayOf(140, 0, 3, 2f.toRawBits(), 0))
        assertEquals(40f.toRawBits(), vm.memory.readRam(140))
        vm.executeScalar(67, intArrayOf(142, 2, 140, 2, 2, 1f.toRawBits(), 2f.toRawBits()))
        assertEquals(85f.toRawBits(), vm.memory.readRam(142))
        assertEquals(175f.toRawBits(), vm.memory.readRam(144))
        assertFailsWith<TinyMlException> { vm.executeScalar(65, intArrayOf(511, 2, 1, 0)) }
    }

    @Test
    fun logsKeepTypedArgumentsAndAssertionsReadMessageEvenOnSuccess() {
        val logs = mutableListOf<TinyMlLog>()
        val vm = vm(TinyMlEnvironment(logLevel = 2, log = { logs.add(it) }))
        "%s".encodeToByteArray().forEachIndexed { i, b -> vm.memory.write(160 + i, b.toInt()) }
        vm.memory.write(162, 0)
        vm.memory.write(170, 'x'.code)
        vm.memory.write(171, 0)
        vm.executeScalar(40, intArrayOf(2, 160, 170))
        assertEquals(TinyMlLog(2, "%@", listOf("x")), logs.single())
        vm.executeScalar(38, intArrayOf(3, 160, 123))
        assertEquals(1, logs.size)
        vm.executeScalar(37, intArrayOf(1, 170))
        vm.executeScalar(38, intArrayOf(1, 170, -7))
        vm.executeScalar(39, intArrayOf(1, 170, 1.5f.toRawBits()))
        vm.executeScalar(41, intArrayOf(1, 170, 4, 5))
        assertEquals(listOf(emptyList(), listOf(-7), listOf(1.5f), listOf(4, 5)), logs.drop(1).map { it.arguments })
        assertFailsWith<TinyMlException> { vm.executeScalar(42, intArrayOf(1, -1)) }
        assertFailsWith<TinyMlException> { vm.executeScalar(42, intArrayOf(0, 170)) }
        vm.executeScalar(42, intArrayOf(1, 170))
    }

    @Test
    fun vectorWorkBudgetFailsBeforeChangingMemory() {
        val vm = vm(TinyMlEnvironment(maxWorkUnits = 3))
        assertFailsWith<TinyMlException> { vm.executeScalar(65, intArrayOf(140, 1, 4, 7)) }
        assertEquals(0, vm.memory.readRam(140))
    }

    @Test
    fun unknownAndShortOperationsFailDeterministically() {
        val vm = vm()
        assertFalse(vm.executeScalar(0, intArrayOf()))
        assertFalse(vm.executeScalar(31, intArrayOf()))
        assertFalse(vm.executeScalar(50, intArrayOf()))
        assertFailsWith<TinyMlException> { vm.executeScalar(1, intArrayOf(140, 2)) }
        assertFailsWith<TinyMlException> { vm.executeScalar(25, intArrayOf(512, 0)) }
    }
}

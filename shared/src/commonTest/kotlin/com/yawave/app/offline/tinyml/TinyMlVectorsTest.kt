package com.yawave.app.offline.tinyml

import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class TinyMlVectorsTest {
    private fun vm() = TinyMlVm(tinyMlProgram(instruction(26, 0), 0))

    @Test
    fun absoluteVectorClearsSignAndPreservesNanPayloadWithStride() {
        val vm = vm()
        vm.memory.write(140, Int.MIN_VALUE)
        vm.memory.write(142, 0xffc12345.toInt())
        vm.memory.write(144, (-3.5f).toRawBits())
        vm.executeVector(90, intArrayOf(140, 2, 3))
        assertEquals(0, vm.memory.readRam(140))
        assertEquals(0x7fc12345, vm.memory.readRam(142))
        assertEquals(3.5f.toRawBits(), vm.memory.readRam(144))
    }

    @Test
    fun unaryMathAndActivationsUseFloatWords() {
        val vm = vm()
        vm.memory.write(140, (-2f).toRawBits())
        vm.executeVector(92, intArrayOf(140, 1, 1))
        assertEquals(kotlin.math.ln(2f), Float.fromBits(vm.memory.readRam(140)))
        vm.memory.write(140, 1f.toRawBits())
        vm.executeVector(91, intArrayOf(140, 1, 1))
        assertEquals(exp(1f), Float.fromBits(vm.memory.readRam(140)))
        vm.memory.write(140, Float.NaN.toRawBits())
        vm.executeVector(95, intArrayOf(140, 1, 1))
        assertEquals(0, vm.memory.readRam(140))
        vm.memory.write(140, (-1f).toRawBits())
        vm.executeVector(96, intArrayOf(140, 1, 1))
        assertEquals(exp(-1f) - 1f, Float.fromBits(vm.memory.readRam(140)))
        vm.memory.write(140, Int.MIN_VALUE)
        vm.executeVector(95, intArrayOf(140, 1, 1))
        assertEquals(Int.MIN_VALUE, vm.memory.readRam(140))
    }

    @Test
    fun vectorConversionsUseSignedIntAndInt64TruncationLowWord() {
        val vm = vm()
        vm.memory.write(140, 4_294_967_296f.toRawBits())
        vm.executeVector(93, intArrayOf(140, 1, 1))
        assertEquals(0, vm.memory.readRam(140))
        vm.memory.write(140, (-3.75f).toRawBits())
        vm.executeVector(93, intArrayOf(140, 1, 1))
        assertEquals(-3, vm.memory.readRam(140))
        vm.executeVector(94, intArrayOf(140, 1, 1))
        assertEquals((-3f).toRawBits(), vm.memory.readRam(140))
        vm.memory.write(140, Float.POSITIVE_INFINITY.toRawBits())
        assertFailsWith<TinyMlException> { vm.executeVector(93, intArrayOf(140, 1, 1)) }
    }

    @Test
    fun malformedUnaryRangesAndUnimplementedSlotsAreRejected() {
        val vm = vm()
        assertFailsWith<TinyMlException> { vm.executeVector(90, intArrayOf(511, 1, 2)) }
        assertFailsWith<TinyMlException> { vm.executeVector(90, intArrayOf(140, -1, 3)) }
        assertFailsWith<TinyMlException> { vm.executeVector(90, intArrayOf(140, 1, -1)) }
        assertFalse(vm.executeVector(97, intArrayOf(140, 1, 3)))
    }

    @Test
    fun transposeUsesUnchangedSourceAndRequiresWholeRamMatrix() {
        val vm = vm()
        repeat(512) { vm.memory.write(it, it) }
        vm.executeVector(103, intArrayOf(0, 16, 32))
        assertContentEquals(IntArray(16) { it * 32 }, IntArray(16) { vm.memory.readRam(it) })
        assertEquals(1, vm.memory.readRam(16))
        assertFailsWith<TinyMlException> { vm.executeVector(103, intArrayOf(0, 2, 3)) }
        assertFailsWith<TinyMlException> { vm.executeVector(103, intArrayOf(1, 16, 32)) }
    }

    @Test
    fun multiplyReadsLiveOverlappingVectorsAndReductionsAccumulateDouble() {
        val vm = vm()
        listOf(2f, 3f, 4f).forEachIndexed { i, value -> vm.memory.write(140 + i, value.toRawBits()) }
        vm.executeVector(68, intArrayOf(141, 1, 140, 1, 2))
        assertEquals(6f, Float.fromBits(vm.memory.readRam(141)))
        assertEquals(24f, Float.fromBits(vm.memory.readRam(142)))
        listOf(100_000_000f, 1f, -100_000_000f).forEachIndexed { i, value ->
            vm.memory.write(150 + i, value.toRawBits())
            vm.memory.write(160 + i, 1f.toRawBits())
        }
        vm.executeVector(69, intArrayOf(170, 150, 1, 160, 1, 3))
        assertEquals(1f, Float.fromBits(vm.memory.readRam(170)))
        vm.executeVector(70, intArrayOf(170, 150, 1, 3))
        assertEquals(1f, Float.fromBits(vm.memory.readRam(170)))
        vm.memory.write(150, (-3f).toRawBits())
        vm.memory.write(151, 4f.toRawBits())
        vm.executeVector(71, intArrayOf(170, 150, 1, 2, 2f.toRawBits()))
        assertEquals(5f, Float.fromBits(vm.memory.readRam(170)))
    }

    @Test
    fun indirectOperationsPreserveRepeatedUpdatesAndSnapshotReordering() {
        val vm = vm()
        listOf(10, 20, 30).forEachIndexed { i, value -> vm.memory.write(140 + i, value) }
        listOf(2, 0, 1).forEachIndexed { i, value -> vm.memory.write(160 + i, value) }
        vm.executeVector(75, intArrayOf(140, 1, 160, 1, 3))
        assertContentEquals(intArrayOf(30, 10, 20), IntArray(3) { vm.memory.readRam(140 + it) })
        vm.executeVector(73, intArrayOf(170, 1, 140, 1, 160, 1, 3))
        assertContentEquals(intArrayOf(20, 30, 10), IntArray(3) { vm.memory.readRam(170 + it) })
        vm.memory.write(140, 1f.toRawBits())
        vm.memory.write(160, 0)
        vm.memory.write(161, 0)
        vm.executeVector(72, intArrayOf(140, 1, 160, 1, 2, 2f.toRawBits(), 1f.toRawBits()))
        assertEquals(7f, Float.fromBits(vm.memory.readRam(140)))
        vm.memory.write(160, -200)
        assertFailsWith<TinyMlException> { vm.executeVector(75, intArrayOf(140, 1, 160, 1, 1)) }
    }

    @Test
    fun reorderRejectsOversizedZeroStrideBeforeAllocation() {
        val vm = vm()
        assertFailsWith<TinyMlException> {
            vm.executeVector(75, intArrayOf(140, 0, 160, 0, Int.MAX_VALUE))
        }
        assertEquals(0, vm.memory.readRam(140))
    }

    @Test
    fun sortingSelectionReverseAndSearchUseTheirOwnOperandLayouts() {
        val vm = vm()
        listOf(5, -2, 5, 1).forEachIndexed { i, value -> vm.memory.write(140 + i, value) }
        vm.executeVector(74, intArrayOf(140, 1, 160, 1, 4, 1, 1))
        assertContentEquals(intArrayOf(1, 3, 0, 2), IntArray(4) { vm.memory.readRam(160 + it) })
        vm.executeVector(74, intArrayOf(140, 1, 160, 1, 4, -1, 1))
        assertContentEquals(intArrayOf(0, 2, 3, 1), IntArray(4) { vm.memory.readRam(160 + it) })
        listOf(2f, -5f, -5f, Float.NaN).forEachIndexed { i, value -> vm.memory.write(140 + i, value.toRawBits()) }
        vm.executeVector(76, intArrayOf(170, 140, 1, 4, 1))
        assertEquals(1, vm.memory.readRam(170))
        vm.executeVector(76, intArrayOf(170, 140, 1, 0, 1))
        assertEquals(-1, vm.memory.readRam(170))
        listOf(1, 3, 3, 7).forEachIndexed { i, value -> vm.memory.write(140 + i, value) }
        vm.executeVector(78, intArrayOf(170, 140, 1, 4, 3, 1, 1))
        assertEquals(1, vm.memory.readRam(170))
        vm.executeVector(77, intArrayOf(140, 1, 4))
        assertContentEquals(intArrayOf(7, 3, 3, 1), IntArray(4) { vm.memory.readRam(140 + it) })
        vm.executeVector(78, intArrayOf(170, 140, 1, 4, 3, -1, 1))
        assertEquals(1, vm.memory.readRam(170))
        assertFailsWith<TinyMlException> { vm.executeVector(78, intArrayOf(170, 140, 1, 4, Int.MAX_VALUE, 2, 1)) }
    }

    @Test
    fun scalarVectorTransformsDistinguishNumericFloatsAndBitPatterns() {
        val vm = vm()
        vm.executeVector(80, intArrayOf(140, 1, 3, Int.MAX_VALUE))
        assertContentEquals(intArrayOf(Int.MAX_VALUE, Int.MIN_VALUE, Int.MIN_VALUE + 1), IntArray(3) { vm.memory.readRam(140 + it) })
        vm.executeVector(81, intArrayOf(140, 1, 3, -2))
        assertContentEquals(floatArrayOf(-2f, -1f, 0f), FloatArray(3) { Float.fromBits(vm.memory.readRam(140 + it)) })
        vm.executeVector(82, intArrayOf(140, 1, 3, 4f.toRawBits()))
        assertEquals(0.5f, Float.fromBits(vm.memory.readRam(140)))
        vm.executeVector(83, intArrayOf(140, 1, 3, 0.3f.toRawBits()))
        assertContentEquals(intArrayOf(1f.toRawBits(), 1f.toRawBits(), 0), IntArray(3) { vm.memory.readRam(140 + it) })
        vm.executeVector(84, intArrayOf(140, 1, 3, 1))
        assertContentEquals(intArrayOf(1, 1, 0), IntArray(3) { vm.memory.readRam(140 + it) })
    }

    @Test
    fun matrixVectorAndRankOneUseColumnMajorDescriptors() {
        val vm = vm()
        listOf(1f, 2f, 3f, 4f, 5f, 6f).forEachIndexed { i, value -> vm.memory.write(140 + i, value.toRawBits()) }
        listOf(2f, 3f, 4f).forEachIndexed { i, value -> vm.memory.write(160 + i, value.toRawBits()) }
        intArrayOf(1, 1, 2, 0, 2, 3).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        vm.executeVector(100, intArrayOf(170, 140, 160, 1f.toRawBits(), 0, 180))
        assertContentEquals(floatArrayOf(31f, 40f), FloatArray(2) { Float.fromBits(vm.memory.readRam(170 + it)) })
        intArrayOf(1, 1, 2, 3, 0, 0).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        vm.executeVector(101, intArrayOf(140, 2, 160, 170, 1f.toRawBits(), 180))
        assertEquals(63f, Float.fromBits(vm.memory.readRam(140)))
        assertEquals(95f, Float.fromBits(vm.memory.readRam(141)))
    }

    @Test
    fun matrixMultiplyHandlesZeroInnerDimension() {
        val vm = vm()
        listOf(1f, 2f, 3f, 4f, 5f, 6f).forEachIndexed { i, value -> vm.memory.write(140 + i, value.toRawBits()) }
        listOf(7f, 8f, 9f, 10f, 11f, 12f).forEachIndexed { i, value -> vm.memory.write(150 + i, value.toRawBits()) }
        intArrayOf(2, 2, 3, 2, 2, 3).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        repeat(6) { vm.memory.write(190 + it, 0) }
        vm.executeVector(102, intArrayOf(170, 140, 150, 1f.toRawBits(), 0, 180, 190))
        assertContentEquals(floatArrayOf(76f, 100f, 103f, 136f), FloatArray(4) { Float.fromBits(vm.memory.readRam(170 + it)) })
        vm.memory.write(185, 0)
        vm.executeVector(102, intArrayOf(170, 140, 150, 1f.toRawBits(), 2f.toRawBits(), 180, 190))
        assertEquals(152f, Float.fromBits(vm.memory.readRam(170)))
        assertFailsWith<TinyMlException> { vm.executeVector(100, intArrayOf(170, 140, 160, 0, 0, 510)) }
    }

    @Test
    fun matrixTransposeFlagsSelectTheStoredOrientation() {
        val vm = vm()
        listOf(1f, 2f, 3f, 4f, 5f, 6f).forEachIndexed { i, value -> vm.memory.write(140 + i, value.toRawBits()) }
        vm.memory.write(160, 2f.toRawBits())
        vm.memory.write(161, 3f.toRawBits())
        intArrayOf(1, 1, 2, 1, 2, 3).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        vm.executeVector(100, intArrayOf(170, 140, 160, 1f.toRawBits(), 0, 180))
        assertContentEquals(floatArrayOf(8f, 18f, 28f), FloatArray(3) { Float.fromBits(vm.memory.readRam(170 + it)) })
        listOf(1f, 3f, 5f, 2f, 4f, 6f).forEachIndexed { i, value -> vm.memory.write(140 + i, value.toRawBits()) }
        listOf(7f, 10f, 8f, 11f, 9f, 12f).forEachIndexed { i, value -> vm.memory.write(150 + i, value.toRawBits()) }
        intArrayOf(2, 3, 2, 2, 2, 3).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        intArrayOf(1, -1, 0, 0, 0, 0).forEachIndexed { i, value -> vm.memory.write(190 + i, value) }
        vm.executeVector(102, intArrayOf(170, 140, 150, 1f.toRawBits(), 0, 180, 190))
        assertContentEquals(floatArrayOf(76f, 100f, 103f, 136f), FloatArray(4) { Float.fromBits(vm.memory.readRam(170 + it)) })
    }

    @Test
    fun matricesReadRomSourcesAndKeepOverlappingRamLive() {
        val constants = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 2f, 3f, 4f).map { it.toRawBits() }.toIntArray()
        val vm = TinyMlVm(tinyMlProgram(instruction(26, 0), 0, *constants))
        intArrayOf(1, 1, 2, 0, 2, 3).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        vm.executeVector(100, intArrayOf(170, 578, 584, 1f.toRawBits(), 0, 180))
        assertContentEquals(floatArrayOf(31f, 40f), FloatArray(2) { Float.fromBits(vm.memory.readRam(170 + it)) })
        listOf(1f, 2f, 3f, 4f).forEachIndexed { i, value -> vm.memory.write(140 + i, value.toRawBits()) }
        vm.memory.write(160, 1f.toRawBits())
        vm.memory.write(161, 1f.toRawBits())
        intArrayOf(1, 1, 2, 0, 2, 2).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        vm.executeVector(100, intArrayOf(141, 140, 160, 1f.toRawBits(), 0, 180))
        assertEquals(4f, Float.fromBits(vm.memory.readRam(141)))
        assertEquals(8f, Float.fromBits(vm.memory.readRam(142)))
    }

    @Test
    fun matricesValidateDescriptorsAndChargeInnerWorkBeforeWriting() {
        val vm = TinyMlVm(tinyMlProgram(instruction(26, 0), 0), environment = TinyMlEnvironment(maxWorkUnits = 20))
        intArrayOf(1, 1, 1, 0, 1, 100).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        vm.memory.write(170, 123)
        assertFailsWith<TinyMlException> { vm.executeVector(100, intArrayOf(170, 140, 160, 0, 0, 180)) }
        assertEquals(123, vm.memory.readRam(170))
        intArrayOf(1, 1, 1, 1, 1, 1).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        assertFailsWith<TinyMlException> { vm.executeVector(102, intArrayOf(170, 140, 150, 0, 0, 180, 510)) }
        intArrayOf(1, 1, 1, -1, 1, 1).forEachIndexed { i, value -> vm.memory.write(180 + i, value) }
        assertFailsWith<TinyMlException> { vm.executeVector(102, intArrayOf(170, 140, 150, 0, 0, 180, 190)) }
    }
}

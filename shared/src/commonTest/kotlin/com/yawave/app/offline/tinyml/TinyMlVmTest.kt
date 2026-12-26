package com.yawave.app.offline.tinyml

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TinyMlVmTest {
    private val halt = intArrayOf(instruction(26, 0), 0)

    @Test fun validatesHeaderBeforeAllocatingRam() {
        val good = tinyMlProgram(*halt).words()
        for (index in listOf(0, 1, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 62)) {
            val bad = good.copyOf()
            bad[index] = -1
            assertFailsWith<TinyMlException>("header $index") { TinyMlProgram.parse(bad) }
        }
        assertFailsWith<TinyMlException> { TinyMlProgram.parse(IntArray(62)) }
        val badTable = good.copyOf().also { it[17] = it.size - 1; it[18] = 2 }
        assertFailsWith<TinyMlException> { TinyMlProgram.parse(badTable) }
    }

    @Test fun isolatesProgramAndRamSnapshots() {
        val original = tinyMlProgram(*halt).words()
        val program = TinyMlProgram.parse(original)
        original[0] = 0
        val vm = TinyMlVm(program)
        val saved = vm.snapshotRam()
        saved[140] = 123
        assertEquals(0x54455336, vm.memory.readRam(0))
        assertEquals(0, vm.memory.readRam(140))
        assertEquals(0x54455336, program.words()[0])
    }

    @Test fun initializesStackArgumentsAndTerminatesOnlyThroughZeroPc() {
        val program = tinyMlProgram(instruction(25, 0, 4), 122, 1, *halt)
        val vm = TinyMlVm(program)
        assertEquals(73, vm.run(0, intArrayOf(73)))
        assertEquals(384, vm.memory.readRam(121))
        assertEquals(0, vm.memory.readRam(384))
        assertEquals(73, vm.memory.readRam(385))
        assertEquals(0, vm.memory.readRam(120))
    }

    @Test fun decodesAllSixOperandModesBeforeWritingDestination() {
        val vm = TinyMlVm(tinyMlProgram(*halt))
        vm.memory.write(140, 141); vm.memory.write(141, 81)
        vm.memory.write(385, 140)
        assertContentEquals(intArrayOf(140, 141, 81, 385, 140, 141),
            IntArray(6) { mode -> vm.decodeOperand(mode, if (mode < 3) 140 else 1) })
        assertEquals(0x54455336, vm.decodeOperand(1, 512))
        assertFailsWith<TinyMlException> { vm.decodeOperand(6, 1) }
        assertFailsWith<TinyMlException> { vm.decodeOperand(7, 1) }
        assertFailsWith<TinyMlException> { vm.decodeOperand(3, Int.MAX_VALUE) }
    }

    @Test fun validatesExecutionAddressesAndInstructionArity() {
        val words = tinyMlProgram(*halt).words()
        words[63] = 575
        val invalidEntry = TinyMlProgram.parse(words)
        assertFailsWith<TinyMlException> { TinyMlVm(invalidEntry) }
        assertFailsWith<TinyMlException> { TinyMlVm(tinyMlProgram(0)) }
        assertFailsWith<TinyMlException> { TinyMlVm(tinyMlProgram(instruction(25, 0), 122)) }
        assertFailsWith<TinyMlException> { TinyMlVm(tinyMlProgram(instruction(25, 0, 0), 122)) }
        val vm = TinyMlVm(tinyMlProgram(*halt))
        assertFailsWith<TinyMlException> { vm.run(1) }
    }

    @Test fun boundsExecutionAndRejectsStackOverflow() {
        assertFailsWith<TinyMlException> {
            TinyMlVm(tinyMlProgram(instruction(26, 0), 576), environment = TinyMlEnvironment(maxSteps = 8))
        }
        assertFailsWith<TinyMlException> {
            TinyMlVm(tinyMlProgram(instruction(25, 0, 0), 121, 511, *halt))
        }
    }

    @Test fun restoreRequiresExactSizeAndProgramPrefix() {
        val program = tinyMlProgram(instruction(1, 0, 1, 0), 140, 140, 1, *halt)
        val first = TinyMlVm(program)
        assertEquals(1, first.memory.readRam(140))
        val restored = TinyMlVm(program, first.snapshotRam())
        assertEquals(1, restored.memory.readRam(140))
        val wrong = first.snapshotRam().also { it[0] = 0 }
        assertEquals(1, TinyMlVm(program, wrong).memory.readRam(140))
        assertEquals(1, TinyMlVm(program, IntArray(3)).memory.readRam(140))
    }

    @Test fun unifiedReadsAndCopiesPreserveRomAndOverlap() {
        val vm = TinyMlVm(tinyMlProgram(*halt))
        vm.memory.copy(512, 140, 2)
        assertEquals(0x54455336, vm.memory.readRam(140))
        vm.memory.write(142, 9)
        vm.memory.copy(140, 141, 3)
        assertContentEquals(intArrayOf(0x54455336, 0, 9), vm.snapshotRam().copyOfRange(141, 144))
        assertFailsWith<TinyMlException> { vm.memory.write(512, 1) }
        assertFailsWith<TinyMlException> { vm.memory.read(-1) }
        assertFailsWith<TinyMlException> { vm.memory.copy(511, 140, 2) }
    }

    @Test fun stringReadsRespectWorkBudgetAndCancellation() {
        val program = tinyMlProgram(instruction(37, 0, 0), 0, 544, *halt)
        val words = program.words().also { it[32] = 'A'.code; it[33] = 'B'.code; it[34] = 0 }
        val budget = assertFailsWith<TinyMlException> {
            TinyMlVm(TinyMlProgram.parse(words), environment = TinyMlEnvironment(maxWorkUnits = 2))
        }
        assertEquals("TinyML work budget exceeded", budget.message)
        var checks = 0
        assertFailsWith<kotlinx.coroutines.CancellationException> {
            TinyMlVm(TinyMlProgram.parse(words), environment = TinyMlEnvironment(checkCancelled = {
                if (++checks == 4) throw kotlinx.coroutines.CancellationException("cancel string scan")
            }))
        }
        assertEquals(4, checks)
    }

    @Test fun stringAllows8192BytesFollowedByAnInBoundsTerminator() {
        val memory = TinyMlMemory(IntArray(8193) { if (it == 8192) 0 else 'A'.code }, intArrayOf())
        assertEquals("A".repeat(8192), memory.readString(0))
        val unterminated = TinyMlMemory(IntArray(8193) { 'A'.code }, intArrayOf())
        assertFailsWith<TinyMlException> { unterminated.readString(0) }
        val truncated = TinyMlMemory(IntArray(8192) { 'A'.code }, intArrayOf())
        assertFailsWith<TinyMlException> { truncated.readString(0) }
    }
}

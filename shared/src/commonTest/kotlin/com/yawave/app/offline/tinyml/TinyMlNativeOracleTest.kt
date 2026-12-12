package com.yawave.app.offline.tinyml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TinyMlNativeOracleTest {
    @Test
    fun scalarPortMatchesPinnedOriginalArm64ResultsAndTraps() {
        assertEquals(53, tinyMlNativeScalarCases.size)
        for (case in tinyMlNativeScalarCases) {
            val vm = TinyMlVm(
                tinyMlProgram(instruction(26, 0), 0),
                initialRandomState = case.initialRandomState.toLong(),
            )
            val args = if (case.opcode == 45) case.operands else intArrayOf(140, *case.operands)
            if (case.trapAddress != null) {
                assertFailsWith<TinyMlException>("${case.name}: native BRK at ${case.trapAddress}") {
                    vm.executeScalar(case.opcode, args)
                }
            } else {
                assertTrue(vm.executeScalar(case.opcode, args), case.name)
                case.word?.let { assertEquals(it, vm.memory.readRam(140), case.name) }
                case.randomState?.let { assertEquals(it, vm.randomState.toULong(), case.name) }
            }
        }
    }
}

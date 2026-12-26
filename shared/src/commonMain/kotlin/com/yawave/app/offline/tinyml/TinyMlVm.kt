package com.yawave.app.offline.tinyml

import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.auth.currentEpochSeconds
import kotlin.time.TimeSource

data class TinyMlLog(val level: Int, val format: String, val arguments: List<Any> = emptyList())

class TinyMlEnvironment(
    val unixSeconds: () -> Long = ::currentEpochSeconds,
    val nanoTime: () -> Long = { tinyMlClock.elapsedNow().inWholeNanoseconds },
    val log: (TinyMlLog) -> Unit = {},
    val logLevel: Int = 0,
    val maxSteps: Long = 0xffffff,
    val maxWorkUnits: Long = 50_000_000,
    val checkCancelled: () -> Unit = {},
)

private val tinyMlClock = TimeSource.Monotonic.markNow()

/** Mutable VM: callers must serialize invocations and discard it after a failed run. */
class TinyMlVm(
    internal val program: TinyMlProgram,
    initialRam: IntArray? = null,
    internal val environment: TinyMlEnvironment = TinyMlEnvironment(),
    initialRandomState: Long = currentEpochMillis(),
) {
    internal val memory: TinyMlMemory
    internal var randomState: Long = initialRandomState
    internal var steps: Long = 0
        private set
    private var startedAt = 0L
    private var workUnits = 0L
    private val operandBuffers = Array(8) { IntArray(it) }

    init {
        if (environment.maxSteps !in 1..0xffffff || environment.maxWorkUnits < 1) fault("Invalid TinyML execution budget")
        val restored = initialRam?.takeIf { state ->
            state.size == program.ramSize && (0 until program.ioBufferAddress).all { state[it] == program.rom[it] }
        }
        val ram = restored?.copyOf() ?: IntArray(program.ramSize).also {
            program.rom.copyInto(it, 0, 0, program.ioBufferAddress)
        }
        memory = TinyMlMemory(ram, program.rom, ::consumeWork)
        if (restored == null) run(0)
    }

    fun snapshotRam(): IntArray = memory.snapshot()

    fun run(entry: Int, args: IntArray = intArrayOf()): Int {
        if (entry !in program.entryPoints.indices) fault("Missing TinyML entry $entry")
        memory.checkRamRange(program.startStackAddress, args.size + 1)
        memory.write(program.pcAddress, program.entryPoints[entry])
        memory.write(program.stackPointerAddress, program.startStackAddress)
        memory.write(program.startStackAddress, 0)
        args.forEachIndexed { index, value -> memory.write(program.startStackAddress + index + 1, value) }
        steps = 0
        workUnits = 0
        startedAt = environment.nanoTime()
        while (true) {
            val pc = memory.readRam(program.pcAddress)
            if (pc == 0) {
                environment.checkCancelled()
                return memory.readRam(program.globalReturnAddress)
            }
            if ((steps and 1023L) == 0L) environment.checkCancelled()
            if (pc !in program.codeStart until program.codeFinish) fault("TinyML PC outside code: $pc")
            if (++steps > environment.maxSteps) fault("TinyML instruction budget exceeded")
            if (memory.readRam(program.stackPointerAddress) >= program.maxStackPointerAddress) fault("TinyML stack overflow")
            val offset = pc - program.ramSize
            val word = memory.readRom(offset)
            val count = (word ushr 28) and 7
            if (offset.toLong() + count + 1 > program.romSize) fault("Truncated TinyML instruction")
            val operands = operandBuffers[count]
            for (index in 0 until count) {
                operands[index] = decodeOperand((word ushr (7 + index * 3)) and 7, memory.readRom(offset + index + 1))
            }
            memory.write(program.pcAddress, checkedAdd(pc, count + 1))
            val opcode = word and 0x7f
            consumeStepWork()
            if (!executeScalar(opcode, operands) && !executeVector(opcode, operands)) fault("Unsupported TinyML opcode $opcode")
        }
    }

    internal fun decodeOperand(mode: Int, raw: Int): Int = when (mode) {
        0 -> raw
        1 -> memory.read(raw)
        2 -> memory.read(memory.read(raw))
        3 -> checkedAdd(raw, memory.readRam(program.stackPointerAddress))
        4 -> memory.read(checkedAdd(raw, memory.readRam(program.stackPointerAddress)))
        5 -> memory.read(memory.read(checkedAdd(raw, memory.readRam(program.stackPointerAddress))))
        else -> fault("Unsupported TinyML operand mode $mode")
    }

    internal fun elapsedMicros(): Long = (environment.nanoTime() - startedAt) / 1000
    private fun consumeStepWork() {
        if (workUnits >= environment.maxWorkUnits) fault("TinyML work budget exceeded")
        workUnits++
    }
    internal fun consumeWork(count: Long) {
        environment.checkCancelled()
        if (count < 0 || count > environment.maxWorkUnits - workUnits) fault("TinyML work budget exceeded")
        workUnits += count
    }
}

internal fun checkedAdd(left: Int, right: Int): Int {
    val result = left.toLong() + right
    if (result !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) fault("TinyML address overflow")
    return result.toInt()
}

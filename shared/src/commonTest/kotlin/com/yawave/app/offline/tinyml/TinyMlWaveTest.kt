package com.yawave.app.offline.tinyml

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException

class TinyMlWaveTest {
    @Test
    fun startPacksServerDataPlayedColumnsAndSeedBytes() {
        val vm = waveVm()
        val result = TinyMlWave(vm).start(
            serverData = intArrayOf(91, 92),
            played = listOf(TinyMlPlayedTrack(101, 201), TinyMlPlayedTrack(102)),
            seeds = listOf(TinyMlSeed("artist", "тест"), TinyMlSeed("track", "42")),
        )

        assertContentEquals(intArrayOf(IO, 2, IO + 2, IO + 4, 2, IO + 6), vm.args(START_ARGS, 6))
        val seed = "artist:тест;track:42".encodeToByteArray().map { it.toInt() and 0xff } + 0
        assertContentEquals(listOf(91, 92, 101, 102, 201, -1) + seed, vm.words(INPUT_COPY, 6 + seed.size))
        assertEquals(listOf(501, 502), result.tracks)
        assertEquals("session %@", result.sessionId)
        assertEquals("batch", result.batchId)
        assertEquals(vm.words(0, IO + 6), result.telemetry)
    }

    @Test
    fun startDistinguishesNullFromEmptyPlayed() {
        val absent = waveVm()
        TinyMlWave(absent).start()
        assertContentEquals(intArrayOf(0, 0, 0, 0, 0, IO), absent.args(START_ARGS, 6))

        val empty = waveVm()
        TinyMlWave(empty).start(serverData = intArrayOf(), played = emptyList(), seeds = emptyList())
        assertContentEquals(intArrayOf(0, 0, IO, IO, 0, IO), empty.args(START_ARGS, 6))
    }

    @Test
    fun startKeepsLast256PlayedRecordsAndAtMost1023Utf8Bytes() {
        val vm = waveVm()
        val seeds = listOf(TinyMlSeed("artist", "я".repeat(600)))
        TinyMlWave(vm).start(played = List(260) { TinyMlPlayedTrack(it, it + 1000) }, seeds = seeds)

        assertContentEquals(intArrayOf(0, 0, IO, IO + 256, 256, IO + 512), vm.args(START_ARGS, 6))
        assertEquals(listOf(4, 5, 6), vm.words(INPUT_COPY, 3))
        assertEquals(listOf(1004, 1005, 1006), vm.words(INPUT_COPY + 256, 3))
        val bytes = "artist:${"я".repeat(600)}".encodeToByteArray().take(1023).map { it.toInt() and 0xff }
        assertEquals(bytes + 0, vm.words(INPUT_COPY + 512, 1024))
    }

    @Test
    fun downloadsUseFirst10000AndRunBeforeStartReusesIo() {
        val vm = waveVm()
        TinyMlWave(vm).start(serverData = intArrayOf(42), downloads = IntArray(10005) { it + 10 })

        assertContentEquals(intArrayOf(IO, 10000), vm.args(DOWNLOAD_ARGS, 2))
        assertEquals(listOf(10, 11, 12), vm.words(DOWNLOAD_COPY, 3))
        assertEquals(10009, vm.memory.readRam(DOWNLOAD_COPY + 9999))
        assertEquals(42, vm.memory.readRam(INPUT_COPY))
        assertEquals(1, vm.memory.readRam(DOWNLOAD_RUNS))
    }

    @Test
    fun explicitEmptyDownloadsStillRunEntryThree() {
        val vm = waveVm()
        TinyMlWave(vm).updateDownloads(intArrayOf())

        assertContentEquals(intArrayOf(IO, 0), vm.args(DOWNLOAD_ARGS, 2))
        assertEquals(1, vm.memory.readRam(DOWNLOAD_RUNS))
    }

    @Test
    fun nextPacksFeedbackInColumnsAndUsesExactFloatBits() {
        val vm = waveVm()
        val types = TinyMlFeedbackType.entries
        val feedback = types.mapIndexed { index, type ->
            TinyMlFeedback(1000L + index, 2000 + index, type, 16777217L)
        }
        val result = TinyMlWave(vm).next(31, 32, feedback)

        assertContentEquals(intArrayOf(31, 32, IO, IO + 7, IO + 14, IO + 21, 7), vm.args(NEXT_ARGS, 7))
        assertEquals((1000..1006).toList(), vm.words(INPUT_COPY, 7))
        assertEquals((2000..2006).toList(), vm.words(INPUT_COPY + 7, 7))
        assertEquals((2..8).toList(), vm.words(INPUT_COPY + 14, 7))
        val playedBits = (16777217L.toFloat() / 1000f).toRawBits()
        assertEquals(listOf(0, playedBits, playedBits, 0, playedBits, 0, 0), vm.words(INPUT_COPY + 21, 7))
        assertEquals(503, result.track)
        assertEquals("batch", result.batchId)
        assertEquals(vm.words(0, IO + 4), result.telemetry)
    }

    @Test
    fun nextKeepsLast256RecordsAndUsesZeroCountPointersForEmptyFeedback() {
        val vm = waveVm()
        TinyMlWave(vm).next(1, 2, List(260) { TinyMlFeedback(it.toLong(), it, TinyMlFeedbackType.SKIP) })
        assertContentEquals(intArrayOf(1, 2, IO, IO + 256, IO + 512, IO + 768, 256), vm.args(NEXT_ARGS, 7))
        assertEquals(listOf(4, 5, 6), vm.words(INPUT_COPY, 3))

        TinyMlWave(vm).next(3, 4)
        assertContentEquals(intArrayOf(3, 4, IO, IO, IO, IO, 0), vm.args(NEXT_ARGS, 7))
    }

    @Test
    fun rejectsFeedbackTimestampOutsideInt32BeforeWritingIo() {
        val vm = waveVm()
        val original = vm.snapshotRam()
        for (timestamp in listOf(Int.MAX_VALUE.toLong() + 1, Int.MIN_VALUE.toLong() - 1)) {
            assertFailsWith<TinyMlException> {
                TinyMlWave(vm).next(1, 2, listOf(TinyMlFeedback(timestamp, 3, TinyMlFeedbackType.STARTED)))
            }
            assertContentEquals(original, vm.snapshotRam())
        }
    }

    @Test
    fun rejectsInputsBeyondDeclaredIoBeforeWritingRam() {
        val vm = waveVm(ioSize = 5)
        val original = vm.snapshotRam()
        assertFailsWith<TinyMlException> { TinyMlWave(vm).start(serverData = IntArray(5)) }
        assertFailsWith<TinyMlException> { TinyMlWave(vm).updateDownloads(IntArray(6)) }
        assertFailsWith<TinyMlException> {
            TinyMlWave(vm).next(1, 2, List(2) { TinyMlFeedback(0, 1, TinyMlFeedbackType.LIKE) })
        }
        assertContentEquals(original, vm.snapshotRam())
    }

    @Test
    fun validatesOutputHeadersAndEntryAvailabilityBeforeWritingIo() {
        for ((entryCount, ioSize) in listOf(1 to IO_SIZE, 4 to 4)) {
            val vm = waveVm(entryCount = entryCount, ioSize = ioSize)
            val original = vm.snapshotRam()
            assertFailsWith<TinyMlException> { TinyMlWave(vm).start(serverData = intArrayOf(7)) }
            assertContentEquals(original, vm.snapshotRam())
        }
        val vm = waveVm(entryCount = 3)
        assertFailsWith<TinyMlException> { TinyMlWave(vm).start(downloads = intArrayOf(1)) }
        assertEquals(0, vm.memory.readRam(START_ARGS))
        assertEquals(0, vm.memory.readRam(IO))
    }

    @Test
    fun telemetryRetainsObservedPrefixAndStrictEndBound() {
        val vm = waveVm(telemetryCount = -4)
        assertEquals(vm.words(0, IO), TinyMlWave(vm).start().telemetry)
        assertFailsWith<TinyMlException> { TinyMlWave(waveVm(telemetryCount = IO_SIZE - 4)).start() }
        assertFailsWith<TinyMlException> { TinyMlWave(waveVm(telemetryCount = Int.MAX_VALUE)).start() }
        assertFailsWith<TinyMlException> { TinyMlWave(waveVm(telemetryCount = -IO - 5)).start() }
    }

    @Test
    fun rejectsTelemetryBeyondRemainingWorkBudget() {
        val vm = waveVm(telemetryCount = 5000, environment = TinyMlEnvironment(maxWorkUnits = 3000))

        val error = assertFailsWith<TinyMlException> { TinyMlWave(vm).start() }

        assertEquals("TinyML work budget exceeded", error.message)
        assertEquals(501, vm.memory.readRam(IO))
        assertEquals(0, vm.memory.readRam(PC))
    }

    @Test
    fun checksCancellationWhileCopyingTelemetry() {
        var currentVm: TinyMlVm? = null
        var telemetryChecks = 0
        val environment = TinyMlEnvironment(checkCancelled = {
            val vm = currentVm
            if (vm != null && vm.memory.readRam(PC) == 0 && vm.memory.readRam(IO) == 501) {
                // Return, budget charge and the first two copy checkpoints complete before cancellation.
                if (++telemetryChecks == 5) throw CancellationException("cancel telemetry copy")
            }
        })
        val vm = waveVm(telemetryCount = 5000, environment = environment)
        currentVm = vm
        // If the copy misses cancellation, string decoding fails instead of satisfying this assertion.
        vm.memory.write(SESSION_POINTER, -1)

        val error = assertFailsWith<CancellationException> { TinyMlWave(vm).start() }

        assertEquals("cancel telemetry copy", error.message)
        assertEquals(5, telemetryChecks)
    }

    @Test
    fun outputStringsUseUnifiedPointersAndRepairInvalidUtf8() {
        val vm = waveVm()
        vm.memory.write(RAM_STRING, 0x1ff)
        vm.memory.write(RAM_STRING + 1, 0)
        vm.memory.write(SESSION_POINTER, RAM_STRING)
        assertEquals("�", TinyMlWave(vm).start().sessionId)
        vm.memory.write(SESSION_POINTER, -1)
        assertFailsWith<TinyMlException> { TinyMlWave(vm).start() }
    }

    private fun TinyMlVm.args(address: Int, size: Int) = words(address, size).toIntArray()
    private fun TinyMlVm.words(address: Int, size: Int) = List(size) { memory.readRam(address + it) }

    private fun waveVm(
        ioSize: Int = IO_SIZE,
        entryCount: Int = 4,
        telemetryCount: Int = 2,
        environment: TinyMlEnvironment = TinyMlEnvironment(),
    ): TinyMlVm {
        val code = mutableListOf<Int>()
        val entries = mutableListOf<Int>()
        fun entry(block: () -> Unit) {
            entries.add(RAM_SIZE + CODE_OFFSET + code.size)
            block()
            code.addAll(listOf(instruction(26, 0), 0))
        }
        fun copyArgs(destination: Int, count: Int) {
            code.addAll(listOf(instruction(64, 0, 3, 0), destination, 1, count))
        }
        fun saveInput() {
            code.addAll(listOf(instruction(64, 0, 0, 0), INPUT_COPY, IO, 2048))
        }
        fun write(address: Int, value: Int) {
            code.addAll(listOf(instruction(25, 0, 0), address, value))
        }
        entry {}
        entry {
            copyArgs(START_ARGS, 6)
            saveInput()
            write(IO, 501)
            write(IO + 1, 502)
            code.addAll(listOf(instruction(25, 0, 1), IO + 2, SESSION_POINTER))
            write(IO + 3, RAM_SIZE + BATCH_OFFSET)
            write(IO + 4, telemetryCount)
        }
        entry {
            copyArgs(NEXT_ARGS, 7)
            saveInput()
            write(IO, 503)
            write(IO + 1, RAM_SIZE + BATCH_OFFSET)
            write(IO + 2, telemetryCount)
        }
        entry {
            copyArgs(DOWNLOAD_ARGS, 2)
            code.addAll(listOf(instruction(64, 0, 0, 4), DOWNLOAD_COPY, IO, 2))
            code.addAll(listOf(instruction(1, 0, 1, 0), DOWNLOAD_RUNS, DOWNLOAD_RUNS, 1))
        }
        val words = IntArray(CODE_OFFSET + code.size)
        words[0] = 0x54455336
        words[8] = RAM_SIZE
        words[9] = PC
        words[10] = STACK_POINTER
        words[11] = IO
        words[12] = ioSize
        words[13] = STACK
        words[14] = RAM_SIZE + CODE_OFFSET
        words[15] = RAM_SIZE + words.size
        words[16] = GLOBAL_RETURN
        words[17] = 63
        words[18] = entryCount
        words[62] = RAM_SIZE - 1
        entries.forEachIndexed { index, address -> words[63 + index] = address }
        "session %s".encodeToByteArray().forEachIndexed { index, byte -> words[SESSION_OFFSET + index] = byte.toInt() }
        "batch".encodeToByteArray().forEachIndexed { index, byte -> words[BATCH_OFFSET + index] = byte.toInt() }
        code.toIntArray().copyInto(words, CODE_OFFSET)
        return TinyMlVm(TinyMlProgram.parse(words), environment = environment).also {
            it.memory.write(SESSION_POINTER, RAM_SIZE + SESSION_OFFSET)
        }
    }

    private companion object {
        const val RAM_SIZE = 32768
        const val IO = 128
        const val IO_SIZE = 10000
        const val PC = 10500
        const val STACK_POINTER = 10501
        const val GLOBAL_RETURN = 10502
        const val START_ARGS = 10600
        const val NEXT_ARGS = 10610
        const val DOWNLOAD_ARGS = 10620
        const val DOWNLOAD_RUNS = 10622
        const val SESSION_POINTER = 10623
        const val RAM_STRING = 10630
        const val INPUT_COPY = 11000
        const val DOWNLOAD_COPY = 14000
        const val STACK = 30000
        const val SESSION_OFFSET = 72
        const val BATCH_OFFSET = 84
        const val CODE_OFFSET = 128
    }
}

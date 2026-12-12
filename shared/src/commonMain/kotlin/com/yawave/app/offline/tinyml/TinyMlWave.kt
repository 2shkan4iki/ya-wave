package com.yawave.app.offline.tinyml

data class TinyMlPlayedTrack(val trackId: Int, val artistId: Int? = null)
data class TinyMlSeed(val type: String, val tag: String)

enum class TinyMlFeedbackType(val code: Int) {
    STARTED(2), FINISHED(3), SKIP(4), LIKE(5), DISLIKE(6), UNLIKE(7), UNDISLIKE(8),
}

data class TinyMlFeedback(
    val timestampSeconds: Long,
    val trackId: Int,
    val type: TinyMlFeedbackType,
    val totalPlayedMs: Long = 0,
)

data class TinyMlStartResult(
    val tracks: List<Int>,
    val telemetry: List<Int>,
    val sessionId: String,
    val batchId: String,
)

data class TinyMlNextResult(val track: Int, val telemetry: List<Int>, val batchId: String)

/** The word-oriented wave ABI observed in the 8.24 TinyML client. */
class TinyMlWave(private val vm: TinyMlVm) {
    private val ioBase get() = vm.program.ioBufferAddress

    fun updateDownloads(downloads: IntArray) {
        val count = minOf(downloads.size, 10000)
        checkEntry(3)
        checkIo(count.toLong())
        for (index in 0 until count) vm.memory.write(ioBase + index, downloads[index])
        vm.run(3, intArrayOf(ioBase, count))
    }

    fun start(
        serverData: IntArray? = null,
        played: List<TinyMlPlayedTrack>? = null,
        seeds: List<TinyMlSeed>? = null,
        downloads: IntArray? = null,
    ): TinyMlStartResult {
        val dataCount = serverData?.size ?: 0
        val playedCount = minOf(played?.size ?: 0, 256)
        val seedBytes = seeds.orEmpty().joinToString(";") { "${it.type}:${it.tag}" }
            .encodeToByteArray().let { if (it.size > 1023) it.copyOf(1023) else it }
        checkEntry(1)
        checkIo(maxOf(5L, dataCount.toLong() + 2L * playedCount + seedBytes.size + 1))
        if (downloads != null) {
            checkEntry(3)
            checkIo(minOf(downloads.size, 10000).toLong())
            updateDownloads(downloads)
        }

        serverData?.forEachIndexed { index, value -> vm.memory.write(ioBase + index, value) }
        val tracksAddress = ioBase + dataCount
        val artistsAddress = tracksAddress + playedCount
        if (played != null) {
            val first = played.size - playedCount
            for (index in 0 until playedCount) {
                val track = played[first + index]
                vm.memory.write(tracksAddress + index, track.trackId)
                vm.memory.write(artistsAddress + index, track.artistId ?: -1)
            }
        }
        val seedsAddress = artistsAddress + playedCount
        seedBytes.forEachIndexed { index, byte -> vm.memory.write(seedsAddress + index, byte.toInt() and 0xff) }
        vm.memory.write(seedsAddress + seedBytes.size, 0)
        vm.run(1, intArrayOf(
            if (dataCount > 0) ioBase else 0, dataCount,
            if (played != null) tracksAddress else 0,
            if (played != null) artistsAddress else 0,
            playedCount, seedsAddress,
        ))
        return TinyMlStartResult(
            tracks = listOf(vm.memory.readRam(ioBase), vm.memory.readRam(ioBase + 1)),
            telemetry = telemetry(4),
            sessionId = vm.memory.readString(vm.memory.readRam(ioBase + 2)),
            batchId = vm.memory.readString(vm.memory.readRam(ioBase + 3)),
        )
    }

    fun next(id0: Int, id1: Int, feedback: List<TinyMlFeedback> = emptyList()): TinyMlNextResult {
        val count = minOf(feedback.size, 256)
        checkEntry(2)
        checkIo(maxOf(3L, 4L * count))
        val first = feedback.size - count
        for (index in first until feedback.size) {
            if (feedback[index].timestampSeconds !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
                fault("TinyML feedback timestamp exceeds Int32")
            }
        }
        val tracksAddress = ioBase + count
        val typesAddress = tracksAddress + count
        val durationAddress = typesAddress + count
        for (index in 0 until count) {
            val event = feedback[first + index]
            val playedSeconds = when (event.type) {
                TinyMlFeedbackType.FINISHED, TinyMlFeedbackType.SKIP, TinyMlFeedbackType.DISLIKE ->
                    event.totalPlayedMs.toFloat() / 1000f
                else -> 0f
            }
            vm.memory.write(ioBase + index, event.timestampSeconds.toInt())
            vm.memory.write(tracksAddress + index, event.trackId)
            vm.memory.write(typesAddress + index, event.type.code)
            vm.memory.write(durationAddress + index, playedSeconds.toRawBits())
        }
        vm.run(2, intArrayOf(id0, id1, ioBase, tracksAddress, typesAddress, durationAddress, count))
        return TinyMlNextResult(
            track = vm.memory.readRam(ioBase),
            telemetry = telemetry(2),
            batchId = vm.memory.readString(vm.memory.readRam(ioBase + 1)),
        )
    }

    private fun checkEntry(entry: Int) {
        if (entry >= vm.program.entryCount) fault("Missing TinyML entry $entry")
    }

    private fun checkIo(count: Long) {
        if (count < 0 || count > vm.program.ioBufferSize) fault("TinyML input exceeds IO capacity")
        checkTinyMlRange(ioBase, count, vm.program.ramSize)
    }

    private fun telemetry(offset: Int): List<Int> {
        val count = vm.memory.readRam(ioBase + offset)
        val end = ioBase.toLong() + offset + count
        if (end < 0 || end >= ioBase.toLong() + vm.program.ioBufferSize) {
            fault("TinyML telemetry exceeds IO capacity")
        }
        val length = end.toInt()
        vm.consumeWork(length.toLong())
        // The original helper returns RAM[0,end), including the prefix before IO.
        return List(length) { index ->
            if (index and 1023 == 0) vm.environment.checkCancelled()
            vm.memory.readRam(index)
        }
    }
}

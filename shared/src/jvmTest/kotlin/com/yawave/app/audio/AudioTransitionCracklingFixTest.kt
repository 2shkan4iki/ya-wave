package com.yawave.app.audio

import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.Writer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioTransitionCracklingFixTest {

    @Test
    fun ffmpegPcmCarryBufferPreservesExactSamplesAcrossOddChunkSizes() {
        val totalFrames = 3_000
        val bytesPerFrame = 4
        val sourceBytes = ByteArray(totalFrames * bytesPerFrame)
        val bb = ByteBuffer.wrap(sourceBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalFrames) {
            val l = ((i * 13) % 30_000 - 15_000).toShort()
            val r = (((i * 29) + 500) % 30_000 - 15_000).toShort()
            bb.putShort(l)
            bb.putShort(r)
        }

        val chunkPattern = intArrayOf(1023, 4095, 1, 2, 3, 7, 513, 2049)
        var patternIdx = 0
        var srcOffset = 0
        val oddStream = object : InputStream() {
            override fun read(): Int {
                if (srcOffset >= sourceBytes.size) return -1
                return sourceBytes[srcOffset++].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (srcOffset >= sourceBytes.size) return -1
                val maxChunk = chunkPattern[patternIdx++ % chunkPattern.size]
                val count = minOf(len, maxChunk, sourceBytes.size - srcOffset)
                System.arraycopy(sourceBytes, srcOffset, b, off, count)
                srcOffset += count
                return count
            }
        }

        val reader = FfmpegPcmStreamReader(oddStream, bytesPerFrame = bytesPerFrame)
        val buf = ByteArray(4096)
        val collected = ByteArrayOutputStream()
        while (true) {
            val aligned = reader.readActiveAligned(buf) { false }
            if (aligned < 0) break
            if (aligned > 0) {
                collected.write(buf, 0, aligned)
            }
        }

        val actualBytes = collected.toByteArray()
        assertEquals(sourceBytes.size, actualBytes.size, "Carry buffer must not drop any aligned PCM frames")
        assertTrue(sourceBytes.contentEquals(actualBytes), "Every 16-bit stereo sample must match without byte shifting")
    }

    @Test
    fun ffmpegPcmStreamReaderHandoffPreservesBytesWithoutConcurrentReads() {
        val totalFrames = 2_000
        val bytesPerFrame = 4
        val sourceBytes = ByteArray(totalFrames * bytesPerFrame)
        for (i in sourceBytes.indices) {
            sourceBytes[i] = (i * 31 + 7).toByte()
        }

        val concurrentReadDetected = AtomicBoolean(false)
        val inStreamRead = AtomicBoolean(false)
        val blockedInSecondRead = CountDownLatch(1)
        val releaseSecondRead = CountDownLatch(1)
        var readCallCount = 0
        var srcOffset = 0

        val stream = object : InputStream() {
            override fun read(): Int = -1

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!inStreamRead.compareAndSet(false, true)) {
                    concurrentReadDetected.set(true)
                }
                try {
                    val call = ++readCallCount
                    if (call == 2) {
                        blockedInSecondRead.countDown()
                        releaseSecondRead.await(2, TimeUnit.SECONDS)
                    }
                    if (srcOffset >= sourceBytes.size) return -1
                    // Return odd sizes on the first two reads to test carry + handoff bytes together
                    val maxChunk = when (call) {
                        1 -> 1023
                        2 -> 517
                        else -> len
                    }
                    val count = minOf(len, maxChunk, sourceBytes.size - srcOffset)
                    System.arraycopy(sourceBytes, srcOffset, b, off, count)
                    srcOffset += count
                    return count
                } finally {
                    inStreamRead.set(false)
                }
            }
        }

        val reader = FfmpegPcmStreamReader(stream, bytesPerFrame = bytesPerFrame)
        val collected = ByteArrayOutputStream()
        val activeBuf = ByteArray(4096)

        val firstWorkerDone = CountDownLatch(1)
        val oldWorker = Thread {
            val n1 = reader.readActiveAligned(activeBuf) { false }
            if (n1 > 0) collected.write(activeBuf, 0, n1)
            // Blocks in second stream.read() until released after detach
            val n2 = reader.readActiveAligned(activeBuf) { false }
            if (n2 > 0) collected.write(activeBuf, 0, n2)
            firstWorkerDone.countDown()
        }.apply { isDaemon = true; start() }

        assertTrue(blockedInSecondRead.await(2, TimeUnit.SECONDS))
        reader.detached.set(true)

        val outgoingReadStarted = CountDownLatch(1)
        val outgoingDone = CountDownLatch(1)
        val newWorker = Thread {
            outgoingReadStarted.countDown()
            val outBuf = ByteArray(512)
            while (true) {
                val ok = reader.readOutgoingExactOrPad(outBuf, outBuf.size)
                if (ok) {
                    collected.write(outBuf)
                } else {
                    // Find trailing non-zero bytes? No, source is exact multiple of 512?
                    // 8000 bytes: 1020 active + 6980 remaining (13 * 512 = 6656, remainder 324)
                    val remaining = sourceBytes.size - collected.size()
                    if (remaining > 0) {
                        collected.write(outBuf, 0, remaining)
                    }
                    break
                }
            }
            outgoingDone.countDown()
        }.apply { isDaemon = true; start() }

        assertTrue(outgoingReadStarted.await(1, TimeUnit.SECONDS))
        Thread.sleep(50L)
        releaseSecondRead.countDown()

        assertTrue(firstWorkerDone.await(2, TimeUnit.SECONDS))
        assertTrue(outgoingDone.await(2, TimeUnit.SECONDS))
        oldWorker.join(500L)
        newWorker.join(500L)

        assertFalse(concurrentReadDetected.get(), "Old and new threads must never read stream concurrently")
        val actual = collected.toByteArray()
        assertEquals(sourceBytes.size, actual.size)
        assertTrue(sourceBytes.contentEquals(actual), "Handoff must preserve every byte in exact order")
    }

    @Test
    fun mpvDjFilterSessionBuildsPersistentChainAndEmitsOnlyAfCommands() {
        val settings = DjMixSettings.forPreset(DjPreset.Club, DjEngineVersion.V2).copy(
            filterType = DjColorFilterType.DualOpposing,
            filterSweepDepth = 1.0f,
        )
        val pair0 = DjMixEvaluator.evaluate(settings = settings, progress = 0f)
        val session = MpvDjFilterSession(pair0.incoming, includeEcho = false)

        val chain = session.buildChain()
        assertTrue(chain.contains("@dj_lo:lavfi=[bass@dj_lo="), "Missing @dj_lo: $chain")
        assertTrue(chain.contains("@dj_mid:lavfi=[equalizer@dj_mid="), "Missing @dj_mid: $chain")
        assertTrue(chain.contains("@dj_hi:lavfi=[treble@dj_hi="), "Missing @dj_hi: $chain")
        assertTrue(chain.contains("@dj_hp:lavfi=[highpass@dj_hp="), "Missing @dj_hp: $chain")
        assertTrue(chain.contains("@dj_lp:lavfi=[lowpass@dj_lp="), "Missing @dj_lp: $chain")

        // Repeated identical frame must emit zero commands
        assertTrue(session.diffCommands(pair0.incoming).isEmpty())

        var emittedAny = false
        for (step in 1..20) {
            val p = step / 20f
            val pair = DjMixEvaluator.evaluate(settings = settings, progress = p)
            val cmds = session.diffCommands(pair.incoming)
            for (cmd in cmds) {
                emittedAny = true
                assertEquals("af-command", cmd[0], "Fade loop must only emit af-command, never af set: $cmd")
                assertTrue(cmd[1] in setOf("dj_lo", "dj_mid", "dj_hi", "dj_hp", "dj_lp"))
            }
        }
        assertTrue(emittedAny, "Expected parameter updates during DJ sweep")
    }

    @Test
    fun crossfadePairHeadroomPreservesEqualPowerUnityAndCapsRmsAboveUnity() {
        val equalPowerMid = crossfadePairHeadroom(0.7071f, 0.7071f)
        assertTrue(
            equalPowerMid >= 0.999f && equalPowerMid <= 1.0001f,
            "Equal-power midpoint (0.7071, 0.7071) must preserve unity loudness without -3 dB dip, got $equalPowerMid",
        )
        val pairs = listOf(
            0.7071f to 0.7071f,
            0.81f to 0.81f,
            0.85f to 1.45f,
            0.0f to 1.58f,
            0.3f to 0.4f,
        )
        for ((outG, inG) in pairs) {
            val h = crossfadePairHeadroom(outG, inG)
            val combinedRms = kotlin.math.hypot((outG * h).toDouble(), (inG * h).toDouble()).toFloat()
            assertTrue(combinedRms <= 1.0001f, "Combined RMS hypot($outG, $inG) * $h = $combinedRms exceeded 1.0")
            assertTrue(inG * h <= 1.0001f)
            assertTrue(outG * h <= 1.0001f)
        }
        assertTrue(crossfadePairHeadroom(0.85f, 1.45f) < 1f, "Boosted pair must be attenuated")
        assertTrue(crossfadePairHeadroom(0.0f, 1.58f) < 1f, "Single deck > 1.0 must be attenuated")
    }

    @Test
    fun mpvSpawnFadeOutV2UsesSingleAfSetAndOnlyAfCommandsWithSafeHeadroom() {
        val player = MpvAudioPlayer()
        val alive = AtomicBoolean(true)
        val fakeProc = object : Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = 0
            override fun exitValue(): Int = if (alive.get()) throw IllegalThreadStateException() else 0
            override fun destroy() { alive.set(false) }
            override fun destroyForcibly(): Process { alive.set(false); return this }
            override fun isAlive(): Boolean = alive.get()
        }
        val commands = java.util.Collections.synchronizedList(mutableListOf<String>())
        val lineWriter = object : Writer() {
            private val buf = StringBuilder()
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                synchronized(commands) { buf.appendRange(cbuf, off, off + len) }
            }
            override fun flush() {
                synchronized(commands) {
                    var idx = buf.indexOf('\n')
                    while (idx >= 0) {
                        val line = buf.substring(0, idx).trim()
                        if (line.isNotEmpty()) commands.add(line)
                        buf.delete(0, idx + 1)
                        idx = buf.indexOf('\n')
                    }
                }
            }
            override fun close() = flush()
        }
        val bufferedWriter = BufferedWriter(lineWriter)
        val spawnV2 = MpvAudioPlayer::class.java.getDeclaredMethod(
            "spawnMpvFadeOutV2",
            Process::class.java,
            BufferedWriter::class.java,
            java.nio.channels.SocketChannel::class.java,
            Path::class.java,
            Float::class.javaPrimitiveType,
            DjMixSettings::class.java,
            Float::class.javaObjectType,
            Float::class.javaPrimitiveType,
            Float::class.javaObjectType,
            Float::class.javaObjectType,
            Long::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val loadSeqField = MpvAudioPlayer::class.java.getDeclaredField("loadSeq").apply { isAccessible = true }
        val outgoingFadeField = MpvAudioPlayer::class.java.getDeclaredField("outgoingFade").apply { isAccessible = true }

        try {
            player.setVolume(1.0f)
            val seq = (loadSeqField.get(player) as java.util.concurrent.atomic.AtomicLong).get()
            val dj = DjMixSettings.forPreset(DjPreset.Club, DjEngineVersion.V2).copy(
                filterType = DjColorFilterType.HpfOut,
                echoTailEnabled = true,
            )
            spawnV2.invoke(player, fakeProc, bufferedWriter, null, null, 0.8f, dj, null, 1.4f, null, null, seq, false)

            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline && outgoingFadeField.get(player) != null) {
                Thread.sleep(30L)
            }
            Thread.sleep(50L)

            val snapshot = synchronized(commands) { commands.toList() }
            val afSets = snapshot.filter { it.contains(""""af","set"""") }
            val afClrs = snapshot.filter { it.contains(""""af","clr"""") }
            val afCmds = snapshot.filter { it.contains(""""af-command"""") }

            assertEquals(1, afSets.size, "Expected exactly 1 initial af set, got ${afSets.size}: $afSets")
            assertEquals(0, afClrs.size, "Expected 0 mid-fade af clr calls, got $afClrs")
            assertTrue(afCmds.isNotEmpty(), "Expected live af-command parameter updates during fade")

            val gainRegex = Regex(""""volume-gain",(-?\d+(?:\.\d+)?)""")
            for (line in snapshot) {
                val m = gainRegex.find(line) ?: continue
                val db = m.groupValues[1].toDouble()
                assertTrue(db <= 0.0001, "volume-gain must never exceed 0 dB during crossfade, got $db in $line")
            }
        } finally {
            player.release()
        }
    }

    @Test
    fun mpvDjFilterSessionEchoWetRampsFromZeroWithoutDryDrop() {
        val settings = DjMixSettings.forPreset(DjPreset.Club, DjEngineVersion.V2).copy(
            echoTailEnabled = true,
            echoWetMix = 0.50f,
            echoFeedback = 0.45f,
            echoDelayMs = 240,
        )
        val pair0 = DjMixEvaluator.evaluate(settings = settings, progress = 0f)
        val session = MpvDjFilterSession(pair0.outgoing, includeEcho = true)
        val chain = session.buildChain()

        assertTrue(
            chain.contains("@dj_echo:lavfi=[asplit=2[dry][wet];[wet]aecho=0.0:1.0:"),
            "Expected parallel wet-only aecho branch in chain: $chain",
        )
        assertTrue(
            chain.contains("volume@dj_echo_wet=0.00[ew];[dry][ew]amix=inputs=2:duration=first:normalize=0]"),
            "Expected initial 0.00 wet mix and dry passthrough in chain: $chain",
        )

        val wetCommands = mutableListOf<Float>()
        for (step in 1..20) {
            val pair = DjMixEvaluator.evaluate(settings = settings, progress = step / 20f)
            for (cmd in session.diffCommands(pair.outgoing)) {
                if (cmd.size == 5 && cmd[0] == "af-command" && cmd[1] == "dj_echo" && cmd[2] == "volume" && cmd[4] == "volume@dj_echo_wet") {
                    wetCommands += cmd[3].toFloat()
                }
            }
        }
        assertTrue(wetCommands.isNotEmpty(), "Expected echo wet af-commands during transition")
        assertTrue(wetCommands.first() > 0f && wetCommands.first() < 0.20f, "Expected smooth ramp from 0, got ${wetCommands.first()}")
        assertTrue(wetCommands.last() >= 0.48f, "Expected echo wet to reach ~0.50, got ${wetCommands.last()}")
    }

    @Test
    fun mpvRestoresIncomingFullGainWhenFadeInFinishesBeforeOutgoingExits() {
        val player = MpvAudioPlayer()
        val alive = AtomicBoolean(true)
        val fakeOutProc = object : Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = 0
            override fun exitValue(): Int = if (alive.get()) throw IllegalThreadStateException() else 0
            override fun destroy() { alive.set(false) }
            override fun destroyForcibly(): Process { alive.set(false); return this }
            override fun isAlive(): Boolean = alive.get()
        }
        val incomingCommands = java.util.Collections.synchronizedList(mutableListOf<String>())
        val incomingWriter = BufferedWriter(object : Writer() {
            private val buf = StringBuilder()
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                synchronized(incomingCommands) { buf.appendRange(cbuf, off, off + len) }
            }
            override fun flush() {
                synchronized(incomingCommands) {
                    var idx = buf.indexOf('\n')
                    while (idx >= 0) {
                        val line = buf.substring(0, idx).trim()
                        if (line.isNotEmpty()) incomingCommands.add(line)
                        buf.delete(0, idx + 1)
                        idx = buf.indexOf('\n')
                    }
                }
            }
            override fun close() = flush()
        })
        val outWriter = BufferedWriter(object : Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) = Unit
            override fun flush() = Unit
            override fun close() = Unit
        })

        val writerField = MpvAudioPlayer::class.java.getDeclaredField("writer").apply { isAccessible = true }
        val fadeInFactorField = MpvAudioPlayer::class.java.getDeclaredField("fadeInGainFactor").apply { isAccessible = true }
        val outgoingFadeField = MpvAudioPlayer::class.java.getDeclaredField("outgoingFade").apply { isAccessible = true }
        val loadSeqField = MpvAudioPlayer::class.java.getDeclaredField("loadSeq").apply { isAccessible = true }
        val spawnMethod = MpvAudioPlayer::class.java.getDeclaredMethod(
            "spawnMpvFadeOut",
            Process::class.java,
            BufferedWriter::class.java,
            java.nio.channels.SocketChannel::class.java,
            Path::class.java,
            Float::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Long::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }

        try {
            writerField.set(player, incomingWriter)
            fadeInFactorField.setFloat(player, 1f)
            player.setVolume(1.0f)

            val seq = (loadSeqField.get(player) as java.util.concurrent.atomic.AtomicLong).get()
            spawnMethod.invoke(player, fakeOutProc, outWriter, null, null, 0.5f, false, seq, false)
            assertTrue(outgoingFadeField.get(player) != null)

            // Simulate fadeInThread having already finished at 1.0f while outgoingFade is still active:
            // incoming gain is attenuated below 0 dB due to headroom.
            player.setVolume(1.0f)
            val gainRegex = Regex(""""volume-gain",(-?\d+(?:\.\d+)?)""")
            val midDeadline = System.currentTimeMillis() + 1_000L
            var sawAttenuated = false
            while (System.currentTimeMillis() < midDeadline) {
                val snapshot = synchronized(incomingCommands) { incomingCommands.toList() }
                val lastDb = snapshot.mapNotNull { gainRegex.find(it)?.groupValues?.get(1)?.toDoubleOrNull() }.lastOrNull()
                if (lastDb != null && lastDb < -0.5) {
                    sawAttenuated = true
                    break
                }
                Thread.sleep(15L)
            }
            assertTrue(sawAttenuated, "Expected incoming gain to be attenuated while outgoingFade is active")

            // Once outgoingFade finishes and clears outgoingFade = null, full 0 dB gain must be restored automatically.
            val endDeadline = System.currentTimeMillis() + 3_000L
            var restoredFullGain = false
            while (System.currentTimeMillis() < endDeadline) {
                if (outgoingFadeField.get(player) == null) {
                    val snapshot = synchronized(incomingCommands) { incomingCommands.toList() }
                    val lastDb = snapshot.mapNotNull { gainRegex.find(it)?.groupValues?.get(1)?.toDoubleOrNull() }.lastOrNull()
                    if (lastDb != null && kotlin.math.abs(lastDb) < 0.01) {
                        restoredFullGain = true
                        break
                    }
                }
                Thread.sleep(25L)
            }
            assertTrue(restoredFullGain, "Expected incoming gain to restore to 0 dB after outgoingFade exits: $incomingCommands")
        } finally {
            writerField.set(player, null)
            player.release()
        }
    }

    @Test
    fun ffmpegStreamPrimerStreamsOutgoingWithoutGapWhileIncomingBlocks() {
        val bytesPerFrame = 4
        val chunkSize = 512
        val outgoingSource = ByteArray(chunkSize * 12) { i -> ((i % 200) + 1).toByte() }
        val incomingSource = ByteArray(chunkSize * 4) { i -> ((i * 7 + 33) and 0xFF).toByte() }

        val outgoingReader = FfmpegPcmStreamReader(ByteArrayInputStream(outgoingSource), bytesPerFrame)
        val incomingStarted = CountDownLatch(1)
        val releaseIncoming = CountDownLatch(1)
        val incomingClosed = AtomicBoolean(false)

        val blockingIncoming = object : InputStream() {
            private var offset = 0
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (offset == 0) {
                    incomingStarted.countDown()
                    releaseIncoming.await(3, TimeUnit.SECONDS)
                }
                if (offset >= incomingSource.size) return -1
                val count = minOf(len, chunkSize, incomingSource.size - offset)
                System.arraycopy(incomingSource, offset, b, off, count)
                offset += count
                return count
            }
        }

        val primer = FfmpegStreamPrimer(
            chunkSize = chunkSize,
            threadName = "test-ffmpeg-prime",
            isCancelled = { false },
            openStream = { "handle-1" to FfmpegPcmStreamReader(blockingIncoming, bytesPerFrame) },
            closeStream = { incomingClosed.set(true) },
        )
        primer.start()
        assertTrue(incomingStarted.await(2, TimeUnit.SECONDS), "Incoming primer thread should start reading")

        val outgoingBuffer = ByteArray(chunkSize)
        val outgoingChunksDuringPrime = mutableListOf<ByteArray>()
        for (i in 0 until 6) {
            assertFalse(primer.isReady, "Primer must still be blocked on incoming startup")
            assertTrue(outgoingReader.readOutgoingExactOrPad(outgoingBuffer, chunkSize))
            outgoingChunksDuringPrime += outgoingBuffer.copyOf()
        }
        assertEquals(6, outgoingChunksDuringPrime.size, "Outgoing audio must stream continuously while incoming blocks")

        releaseIncoming.countDown()
        assertTrue(primer.await(2_000L), "Primer should complete once incoming stream unblocks")
        assertTrue(primer.isReady)

        val res = primer.consumeResult()
        assertTrue(res is FfmpegStreamPrimer.Result.Ready, "Expected Ready result, got $res")
        assertEquals("handle-1", res.handle)
        assertEquals(chunkSize, res.firstChunkBytes)
        assertTrue(
            incomingSource.copyOfRange(0, chunkSize).contentEquals(res.firstChunk.copyOf(res.firstChunkBytes)),
            "First primed chunk must match incoming PCM bytes exactly",
        )

        // Calling cancel() after consumeResult() must NOT close the handed-off handle.
        primer.cancel()
        assertFalse(incomingClosed.get(), "Consumed handle must not be closed by primer.cancel()")

        // Verify remaining incoming bytes read seamlessly after the primed first chunk.
        val collectedIncoming = ByteArrayOutputStream()
        collectedIncoming.write(res.firstChunk, 0, res.firstChunkBytes)
        val nextBuf = ByteArray(chunkSize)
        while (true) {
            val n = res.reader.readActiveAligned(nextBuf) { false }
            if (n < 0) break
            if (n > 0) collectedIncoming.write(nextBuf, 0, n)
        }
        assertTrue(
            incomingSource.contentEquals(collectedIncoming.toByteArray()),
            "Primed first chunk + subsequent reads must preserve exact incoming PCM stream",
        )
    }

    @Test
    fun ffmpegStreamPrimerCancelClosesOpenedHandleOnAbort() {
        val opened = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val blockRead = CountDownLatch(1)

        val blockedStream = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                opened.countDown()
                try {
                    blockRead.await(3, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    return -1
                }
                return -1
            }
        }

        val primer = FfmpegStreamPrimer(
            chunkSize = 512,
            threadName = "test-ffmpeg-prime-cancel",
            isCancelled = { false },
            openStream = { "handle-abort" to FfmpegPcmStreamReader(blockedStream, bytesPerFrame = 4) },
            closeStream = {
                blockRead.countDown()
                closed.countDown()
            },
        )
        primer.start()
        assertTrue(opened.await(2, TimeUnit.SECONDS))
        primer.cancel()
        assertTrue(closed.await(2, TimeUnit.SECONDS), "Cancelling an active primer must close its opened handle")
        assertTrue(primer.await(2_000L))
        assertTrue(primer.consumeResult() is FfmpegStreamPrimer.Result.Cancelled)
    }

    @Test
    fun mpvFadeOutWaitsForIncomingReadyLatchBeforeFading() {
        val player = MpvAudioPlayer()
        val alive = AtomicBoolean(true)
        val fakeOutProc = object : Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = 0
            override fun exitValue(): Int = if (alive.get()) throw IllegalThreadStateException() else 0
            override fun destroy() { alive.set(false) }
            override fun destroyForcibly(): Process { alive.set(false); return this }
            override fun isAlive(): Boolean = alive.get()
        }
        val outCommands = java.util.Collections.synchronizedList(mutableListOf<String>())
        val outWriter = BufferedWriter(object : Writer() {
            private val buf = StringBuilder()
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                synchronized(outCommands) { buf.appendRange(cbuf, off, off + len) }
            }
            override fun flush() {
                synchronized(outCommands) {
                    var idx = buf.indexOf('\n')
                    while (idx >= 0) {
                        val line = buf.substring(0, idx).trim()
                        if (line.isNotEmpty()) outCommands.add(line)
                        buf.delete(0, idx + 1)
                        idx = buf.indexOf('\n')
                    }
                }
            }
            override fun close() = flush()
        })

        val readyLatchField = MpvAudioPlayer::class.java.getDeclaredField("incomingReadyLatch").apply { isAccessible = true }
        val loadSeqField = MpvAudioPlayer::class.java.getDeclaredField("loadSeq").apply { isAccessible = true }
        val outgoingFadeField = MpvAudioPlayer::class.java.getDeclaredField("outgoingFade").apply { isAccessible = true }
        val spawnMethod = MpvAudioPlayer::class.java.getDeclaredMethod(
            "spawnMpvFadeOut",
            Process::class.java,
            BufferedWriter::class.java,
            java.nio.channels.SocketChannel::class.java,
            Path::class.java,
            Float::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Long::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }

        try {
            val gate = CountDownLatch(1)
            readyLatchField.set(player, gate)
            val seq = (loadSeqField.get(player) as java.util.concurrent.atomic.AtomicLong).get()
            spawnMethod.invoke(player, fakeOutProc, outWriter, null, null, 0.5f, false, seq, false)

            // Hold incoming ready latch briefly: outgoing must NOT start fading yet.
            Thread.sleep(150L)
            val beforeReady = synchronized(outCommands) { outCommands.toList() }
            assertTrue(
                beforeReady.none { it.contains("volume-gain") },
                "Outgoing fade must wait for incoming ready signal before attenuating volume: $beforeReady",
            )

            // Release latch and verify fade proceeds and completes cleanly.
            gate.countDown()
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline && outgoingFadeField.get(player) != null) {
                Thread.sleep(25L)
            }
            val afterReady = synchronized(outCommands) { outCommands.toList() }
            assertTrue(
                afterReady.any { it.contains("volume-gain") },
                "Outgoing fade should execute once incoming ready signal fires: $afterReady",
            )
            assertTrue(outgoingFadeField.get(player) == null, "Outgoing fade should finish cleanly")
        } finally {
            player.release()
        }
    }

    @Test
    fun mpvSyncDriftVarispeedDoesNotEnableAudioPitchCorrectionOrEmitNoOpUnityCommands() {
        val player = MpvAudioPlayer()
        val commands = java.util.Collections.synchronizedList(mutableListOf<String>())
        val lineWriter = BufferedWriter(object : Writer() {
            private val buf = StringBuilder()
            override fun write(cbuf: CharArray, off: Int, len: Int) {
                synchronized(commands) { buf.appendRange(cbuf, off, off + len) }
            }
            override fun flush() {
                synchronized(commands) {
                    var idx = buf.indexOf('\n')
                    while (idx >= 0) {
                        val line = buf.substring(0, idx).trim()
                        if (line.isNotEmpty()) commands.add(line)
                        buf.delete(0, idx + 1)
                        idx = buf.indexOf('\n')
                    }
                }
            }
            override fun close() = flush()
        })

        val writerField = MpvAudioPlayer::class.java.getDeclaredField("writer").apply { isAccessible = true }
        val executorField = MpvAudioPlayer::class.java.getDeclaredField("commandExecutor").apply { isAccessible = true }
        try {
            writerField.set(player, lineWriter)
            val executor = executorField.get(player) as java.util.concurrent.ExecutorService

            // Calling 1.0f with preservePitch=false when already at 1.0f must emit zero IPC commands
            player.setPlaybackRate(1.0f, preservePitch = false)
            executor.submit {}.get(2, TimeUnit.SECONDS)
            assertTrue(commands.isEmpty(), "No-op unity rate call must not emit IPC commands: $commands")

            // Sync drift varispeed adjustment (1.015x, preservePitch=false) must only set speed, never audio-pitch-correction
            player.setPlaybackRate(1.015f, preservePitch = false)
            player.setPlaybackRate(1.0f, preservePitch = false)
            executor.submit {}.get(2, TimeUnit.SECONDS)

            val snapshot = synchronized(commands) { commands.toList() }
            assertTrue(
                snapshot.none { it.contains("audio-pitch-correction") },
                "Varispeed sync drift must never toggle audio-pitch-correction (scaletempo2): $snapshot",
            )
            assertEquals(
                2,
                snapshot.count { it.contains(""""set_property","speed"""") },
                "Expected speed change to 1.015 and return to 1.0: $snapshot",
            )
        } finally {
            writerField.set(player, null)
            player.release()
        }
    }
}

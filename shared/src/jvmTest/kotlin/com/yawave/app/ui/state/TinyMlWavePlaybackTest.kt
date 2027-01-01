package com.yawave.app.ui.state

import com.yawave.app.audio.AudioPlaybackState
import com.yawave.app.audio.AudioPlayer
import com.yawave.app.audio.PlaybackStatus
import com.yawave.app.network.ApiProtectionGuard
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.OfflineMusicStore
import com.yawave.app.network.OfflineTrackMeta
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.AccountInfo
import com.yawave.app.network.model.AccountStatusResult
import com.yawave.app.network.model.PlusInfo
import com.yawave.app.network.model.Track
import com.yawave.app.offline.InMemoryOfflineWaveStore
import com.yawave.app.offline.reactions.InMemoryOfflineReactionStorage
import com.yawave.app.offline.tinyml.instruction
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class TinyMlWavePlaybackTest {
    @BeforeTest
    fun resetNetworkPolicyBeforeTest() { HttpClientFactory.offlineMode = false }

    @AfterTest
    fun resetNetworkPolicyAfterTest() { HttpClientFactory.offlineMode = false }

    @Test
    fun onlineProgramAndServerDataDriveOfflinePlaybackAndKeepQueuedBatchIds() = runTest {
        val downloaded = tracks(5)
        val online = tracks(4)
        val expected = listOf(downloaded[1], downloaded[0], downloaded[2])
        val session = "rom-session"
        val serverData = expected.take(2).map { it.id.toInt() } + session.encodeToByteArray().map { it.toInt() } + 0
        val program = program(expected[2].id.toInt())
        val requests = mutableListOf<String>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val api = YaMusicApi(HttpClient(MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request ->
                val path = request.url.encodedPath
                requests += path
                val body = when {
                    path.endsWith("/rotor/session/new") -> batch(online, serverData)
                    path.endsWith("/rotor/get-offline-recommender") -> source(program)
                    path.endsWith("/download-info") -> "{\"result\":[]}"
                    path == "/get-file-info" -> """
                        {"result":{"downloadInfo":{"trackId":"${request.url.parameters["trackId"]}","codec":"mp3","url":"https://audio.example/online.mp3"}}}
                    """.trimIndent()
                    else -> "{\"result\":{}}"
                }
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }), protectionGuard = ApiProtectionGuard(sleepMs = {}))
        val player = Player()
        val storage = InMemoryOfflineWaveStore()
        val store = AppStore(
            api, backgroundScope, AccountStatusResult(AccountInfo(uid = UID.toLong()), PlusInfo(hasPlus = true)), player,
            offlineWaveStorage = storage, offlineReactionStorage = InMemoryOfflineReactionStorage(),
            offlineWaveCandidates = { downloaded }, offlineWaveDispatcher = dispatcher,
        )
        try {
            saveDownloads(downloaded)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()

            assertEquals(WavePlaybackMode.Online, store.state.value.wave.playbackMode)
            assertEquals(online.first().id, store.state.value.player.currentTrack?.id)
            assertEquals(1, requests.count { it.endsWith("/rotor/get-offline-recommender") })
            val captured = storage.load(UID)
            assertEquals(program, captured.program)
            assertNotNull(captured.programHash)
            assertEquals(serverData, captured.serverData)
            assertEquals("online-session", captured.serverDataSessionId)
            assertEquals("online-batch", captured.serverDataBatchId)
            assertTrue(captured.machineState.isEmpty())

            val onlineRequestCount = requests.size
            store.updateNetworkAvailability(false)
            store.playWave(listOf("user:onyourwave"))
            runCurrent()

            assertEquals(WavePlaybackMode.Offline, store.state.value.wave.playbackMode)
            assertEquals(expected[0].id, store.state.value.player.currentTrack?.id)
            assertEquals("rom-start-batch", store.state.value.player.currentTrack?.batchId)
            assertEquals(session, store.state.value.wave.sessionId)
            assertEquals(session, store.activeWaveSessionId)
            val started = storage.load(UID)
            assertEquals(started.programHash, started.machineStateProgramHash)
            assertEquals(1, started.machineState[START_RUNS])
            assertEquals(serverData, started.machineState.subList(SERVER_DATA_COPY, SERVER_DATA_COPY + serverData.size))

            store.nextTrack()
            runCurrent()
            assertEquals(expected[1].id, store.state.value.player.currentTrack?.id)
            assertEquals("rom-start-batch", store.state.value.player.currentTrack?.batchId)
            assertEquals(1, storage.load(UID).machineState[NEXT_RUNS])

            store.nextTrack()
            runCurrent()
            val queue = store.state.value.player.queue.take(3)
            assertEquals(expected.map { it.id }, queue.map { it.id })
            assertEquals(listOf("rom-start-batch", "rom-start-batch", "rom-next-batch"), queue.map { it.batchId })
            assertEquals(expected[2].id, store.state.value.player.currentTrack?.id)
            assertEquals(session, store.state.value.wave.sessionId)
            assertEquals(2, storage.load(UID).machineState[NEXT_RUNS])
            assertEquals(onlineRequestCount, requests.size)
            assertEquals(expected.map { OfflineMusicStore.localFilePath(it.id, UID) }, player.urls.takeLast(3))
        } finally {
            store.release()
            downloaded.forEach { OfflineMusicStore.removeTrack(it.id, UID) }
            api.close()
        }
    }

    @Test
    fun inFlightProgramIsDiscardedWhenNetworkAccountOrWaveGenerationChanges() = runTest {
        val invalidations = listOf<(AppStore) -> Unit>(
            { it.updateNetworkAvailability(false) },
            { it._state.update { state -> state.copy(uid = "4242") } },
            { it.waveGeneration++ },
        )
        for (invalidate in invalidations) {
            val online = tracks(4)
            val serverData = listOf(7, 8, 9)
            val response = CompletableDeferred<Unit>()
            var sourceRequests = 0
            val dispatcher = StandardTestDispatcher(testScheduler)
            val api = YaMusicApi(HttpClient(MockEngine.create {
                this.dispatcher = dispatcher
                addHandler { request ->
                    val path = request.url.encodedPath
                    val body = when {
                        path.endsWith("/rotor/session/new") -> batch(online, serverData)
                        path.endsWith("/rotor/get-offline-recommender") -> {
                            sourceRequests++
                            response.await()
                            source(program(501))
                        }
                        path.endsWith("/download-info") -> "{\"result\":[]}"
                        path == "/get-file-info" -> """
                            {"result":{"downloadInfo":{"trackId":"${request.url.parameters["trackId"]}","codec":"mp3","url":"https://audio.example/online.mp3"}}}
                        """.trimIndent()
                        else -> "{\"result\":{}}"
                    }
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }), protectionGuard = ApiProtectionGuard(sleepMs = {}))
            val storage = InMemoryOfflineWaveStore()
            val store = AppStore(
                api, backgroundScope, AccountStatusResult(AccountInfo(uid = UID.toLong()), PlusInfo(hasPlus = true)), Player(),
                offlineWaveStorage = storage, offlineReactionStorage = InMemoryOfflineReactionStorage(),
                offlineWaveDispatcher = dispatcher,
            )
            try {
                store.playWave(listOf("user:onyourwave"))
                runCurrent()
                assertEquals(1, sourceRequests)
                assertEquals(serverData, storage.load(UID).serverData)

                invalidate(store)
                response.complete(Unit)
                runCurrent()

                assertTrue(storage.load(UID).program.isEmpty())
                assertTrue(storage.load(UID).machineState.isEmpty())
                assertTrue(storage.load("4242").program.isEmpty())
            } finally {
                store.release()
                response.complete(Unit)
                api.offlineMode = false
                api.close()
            }
        }
    }

    @Test
    fun latestOnlineBatchWinsWhenBackgroundCapturesRunInReverseOrder() = runTest {
        for (latestData in listOf(listOf(2), null)) {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val captures = mutableListOf<Runnable>()
            val captureDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) { captures += block }
            }
            val online = tracks(4)
            val api = YaMusicApi(HttpClient(MockEngine.create {
                this.dispatcher = dispatcher
                addHandler { request ->
                    val path = request.url.encodedPath
                    val body = when {
                        path.endsWith("/rotor/session/new") -> batch(online, listOf(1), "older-batch")
                        path.endsWith("/rotor/session/online-session/tracks") -> batch(tracks(4), latestData, "newer-batch")
                        path.endsWith("/download-info") -> "{\"result\":[]}"
                        path == "/get-file-info" -> """
                            {"result":{"downloadInfo":{"trackId":"${request.url.parameters["trackId"]}","codec":"mp3","url":"https://audio.example/online.mp3"}}}
                        """.trimIndent()
                        else -> "{\"result\":{}}"
                    }
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }), protectionGuard = ApiProtectionGuard(sleepMs = {}))
            val storage = InMemoryOfflineWaveStore()
            val store = AppStore(
                api, backgroundScope, AccountStatusResult(AccountInfo(uid = UID.toLong()), PlusInfo(hasPlus = true)), Player(),
                offlineWaveStorage = storage, offlineReactionStorage = InMemoryOfflineReactionStorage(),
                offlineWaveDispatcher = captureDispatcher,
            )
            try {
                store.playWave(listOf("user:onyourwave"))
                runCurrent()
                val generation = store.waveGeneration
                store.maybeFetchMoreWaveTracks(advanceOnArrival = true)
                runCurrent()
                assertEquals(generation, store.waveGeneration)
                assertEquals(2, captures.size)

                // Dispatch B before A; captures must still apply A before B, retaining
                // A when B omits the optional payload.
                val olderCapture = captures.removeAt(0)
                while (captures.isNotEmpty()) {
                    captures.removeAt(0).run()
                    runCurrent()
                }
                assertTrue(storage.load(UID).serverData.isEmpty())
                olderCapture.run()
                runCurrent()
                while (captures.isNotEmpty()) {
                    captures.removeAt(0).run()
                    runCurrent()
                }
                val saved = storage.load(UID)
                assertEquals(latestData ?: listOf(1), saved.serverData)
                assertEquals(if (latestData != null) "newer-batch" else "older-batch", saved.serverDataBatchId)
            } finally {
                store.release()
                api.close()
            }
        }
    }

    private class Player : AudioPlayer {
        override val state = MutableStateFlow(AudioPlaybackState())
        val urls = mutableListOf<String>()
        override fun load(url: String, userAgent: String, autoPlay: Boolean, expectFlac: Boolean) {
            urls += url
            state.value = AudioPlaybackState(status = if (autoPlay) PlaybackStatus.Playing else PlaybackStatus.Paused)
        }
        override fun play() {}
        override fun pause() { state.value = state.value.copy(status = PlaybackStatus.Paused) }
        override fun stop() { state.value = AudioPlaybackState() }
        override fun seekTo(positionSec: Float) {}
        override fun setVolume(volume: Float) {}
        override fun setMuted(muted: Boolean) {}
        override fun release() {}
    }

    private fun tracks(count: Int): List<Track> {
        val first = Random.nextInt(1_600_000_000, 1_900_000_000)
        return List(count) { index -> Track(id = (first + index).toString(), title = "Track $index", durationMs = 180_000L) }
    }

    private fun saveDownloads(tracks: List<Track>) {
        val payload = ByteArray(550_000) { idx ->
            when (idx) {
                0 -> 73
                1 -> 68
                2 -> 51
                else -> 0
            }
        }
        tracks.forEach { track ->
            val meta = OfflineTrackMeta.fromTrack(track, "${track.id}.mp3", "MP3", payload.size.toLong(), 1L).copy(accountUid = UID)
            OfflineMusicStore.saveTrack(meta, payload).getOrThrow()
        }
    }

    private fun batch(tracks: List<Track>, serverData: List<Int>?, batchId: String = "online-batch") = """
        {"radioSessionId":"online-session","batchId":"$batchId",${serverData?.let { "\"offlineRecommenderData\":[${it.joinToString(",")}]," }.orEmpty()}"sequence":[
        ${tracks.joinToString(",") { """{"track":{"id":"${it.id}","title":"${it.title}","durationMs":180000}}""" }}
        ]}
    """.trimIndent()

    private fun source(program: List<Int>) = """{"result":{"offlineRecommenderSource":[${program.joinToString(",")}]}}"""

    private fun program(nextId: Int): List<Int> {
        val code = mutableListOf<Int>()
        val entries = mutableListOf<Int>()
        fun write(address: Int, value: Int) { code.addAll(listOf(instruction(25, 0, 0), address, value)) }
        fun increment(address: Int) { code.addAll(listOf(instruction(1, 0, 1, 0), address, address, 1)) }
        fun entry(block: () -> Unit) {
            entries += RAM_SIZE + CODE_OFFSET + code.size
            block()
            code.addAll(listOf(instruction(26, 0), 0))
        }
        entry {}
        entry {
            increment(START_RUNS)
            code.addAll(listOf(instruction(64, 0, 0, 4), SERVER_DATA_COPY, IO, 2))
            code.addAll(listOf(instruction(25, 0, 1), IO, SERVER_DATA_COPY))
            code.addAll(listOf(instruction(25, 0, 1), IO + 1, SERVER_DATA_COPY + 1))
            write(IO + 2, SERVER_DATA_COPY + 2)
            write(IO + 3, RAM_SIZE + START_BATCH_OFFSET)
            write(IO + 4, 0)
        }
        entry {
            increment(NEXT_RUNS)
            write(IO, nextId)
            write(IO + 1, RAM_SIZE + NEXT_BATCH_OFFSET)
            write(IO + 2, 0)
        }
        entry {}
        val words = IntArray(CODE_OFFSET + code.size)
        words[0] = 0x54455336; words[8] = RAM_SIZE; words[9] = 1800; words[10] = 1801
        words[11] = IO; words[12] = 1024; words[13] = 3900
        words[14] = RAM_SIZE + CODE_OFFSET; words[15] = RAM_SIZE + words.size
        words[16] = 1802; words[17] = 63; words[18] = 4; words[62] = RAM_SIZE - 1
        entries.forEachIndexed { index, address -> words[63 + index] = address }
        "rom-start-batch".encodeToByteArray().forEachIndexed { index, byte -> words[START_BATCH_OFFSET + index] = byte.toInt() }
        "rom-next-batch".encodeToByteArray().forEachIndexed { index, byte -> words[NEXT_BATCH_OFFSET + index] = byte.toInt() }
        code.toIntArray().copyInto(words, CODE_OFFSET)
        return words.toList()
    }

    private companion object {
        const val UID = "4141"
        const val RAM_SIZE = 4096
        const val CODE_OFFSET = 128
        const val START_BATCH_OFFSET = 80
        const val NEXT_BATCH_OFFSET = 104
        const val IO = 128
        const val START_RUNS = 1901
        const val NEXT_RUNS = 1902
        const val SERVER_DATA_COPY = 3100
    }
}

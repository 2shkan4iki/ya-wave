package com.yawave.app.ui.shell

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.Density
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.ActiveModal
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.SystemMediaAction
import com.yawave.app.ui.theme.YaWaveTheme
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SystemMediaControlsJvmTest {

    private fun dummyApi(): YaMusicApi = YaMusicApi(
        HttpClient(MockEngine {
            respond(
                content = """{"result":{}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }),
    )

    @Test
    fun awtMediaKeyClassifierHandlesWindowsAndX11MediaCodes() {
        assertEquals(SystemMediaAction.PlayPause, classifyAwtMediaKeyCode(0xB3, 0))
        assertEquals(SystemMediaAction.NextTrack, classifyAwtMediaKeyCode(0xB0, 0))
        assertEquals(SystemMediaAction.PrevTrack, classifyAwtMediaKeyCode(0xB1, 0))
        assertEquals(SystemMediaAction.Stop, classifyAwtMediaKeyCode(0xB2, 0))

        assertEquals(SystemMediaAction.PlayPause, classifyAwtMediaKeyCode(0, 0x1008FF14))
        assertEquals(SystemMediaAction.Pause, classifyAwtMediaKeyCode(0, 0x1008FF31))
        assertEquals(SystemMediaAction.Stop, classifyAwtMediaKeyCode(0, 0x1008FF15))
        assertEquals(SystemMediaAction.NextTrack, classifyAwtMediaKeyCode(0, 0x1008FF17))
        assertEquals(SystemMediaAction.PrevTrack, classifyAwtMediaKeyCode(0, 0x1008FF16))

        assertNull(classifyAwtMediaKeyCode(java.awt.event.KeyEvent.VK_SPACE, 0))
        assertNull(classifyAwtMediaKeyCode(java.awt.event.KeyEvent.VK_N, 0))
    }

    @Test
    fun dbusAddressParsingAndTrackPathSanitizationWorkCorrectly() {
        assertEquals(
            "/run/user/1000/bus",
            parseDbusSessionUnixPath("unix:path=/run/user/1000/bus", null)?.toString(),
        )
        assertEquals(
            "/tmp/my bus/socket",
            parseDbusSessionUnixPath("tcp:host=127.0.0.1;unix:path=/tmp/my%20bus/socket,guid=123", null)?.toString(),
        )
        assertNull(parseDbusSessionUnixPath("unix:abstract=/tmp/dbus-abc", null))

        assertEquals("/org/mpris/MediaPlayer2/TrackList/NoTrack", sanitizeMprisTrackPath(null))
        assertEquals("/org/mpris/MediaPlayer2/TrackList/NoTrack", sanitizeMprisTrackPath("   "))
        assertEquals("/com/yawave/track/12345_678", sanitizeMprisTrackPath("12345:678"))
    }

    @Test
    fun dbusMessageEncodeDecodeRoundtripPreservesFieldsAndBody() {
        val body = DbusWriter().apply {
            writeString("org.mpris.MediaPlayer2.Player")
            writeString("PlaybackStatus")
        }.toByteArray()

        val encoded = DbusMessage.encode(
            type = DbusMessage.TYPE_METHOD_CALL,
            serial = 42,
            flags = 0,
            path = "/org/mpris/MediaPlayer2",
            iface = "org.freedesktop.DBus.Properties",
            member = "Get",
            destination = "org.mpris.MediaPlayer2.yawave",
            signature = "ss",
            body = body,
        )

        val decoded = DbusMessage.decode(encoded)
        assertEquals(DbusMessage.TYPE_METHOD_CALL, decoded.type)
        assertEquals(42, decoded.serial)
        assertEquals("/org/mpris/MediaPlayer2", decoded.path)
        assertEquals("org.freedesktop.DBus.Properties", decoded.iface)
        assertEquals("Get", decoded.member)
        assertEquals("org.mpris.MediaPlayer2.yawave", decoded.destination)
        assertEquals("ss", decoded.signature)

        val r = DbusReader(decoded.body, decoded.littleEndian)
        assertEquals("org.mpris.MediaPlayer2.Player", r.readString())
        assertEquals("PlaybackStatus", r.readString())
    }

    @Test
    fun dbusMessageDecodeRejectsMalformedNegativeLengthsAndInvalidEndianness() {
        val badEndian = ByteArray(16) { 0 }.also { it[0] = 'X'.code.toByte() }
        assertFailsWith<IOException> { DbusMessage.decode(badEndian) }

        val negBody = ByteArray(16) { 0 }.also {
            it[0] = 'l'.code.toByte()
            it[1] = DbusMessage.TYPE_METHOD_CALL.toByte()
            it[3] = 1
            // bodyLen = -1 (0xFFFFFFFF)
            it[4] = 0xFF.toByte()
            it[5] = 0xFF.toByte()
            it[6] = 0xFF.toByte()
            it[7] = 0xFF.toByte()
        }
        assertFailsWith<IOException> { DbusMessage.decode(negBody) }

        val negFields = ByteArray(16) { 0 }.also {
            it[0] = 'l'.code.toByte()
            it[1] = DbusMessage.TYPE_METHOD_CALL.toByte()
            it[3] = 1
            // fieldsLen = -1 (0xFFFFFFFF)
            it[12] = 0xFF.toByte()
            it[13] = 0xFF.toByte()
            it[14] = 0xFF.toByte()
            it[15] = 0xFF.toByte()
        }
        assertFailsWith<IOException> { DbusMessage.decode(negFields) }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun appShellHandlesHardwareMediaKeysEvenWhenModalIsOpen() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope)
        store.playQueue(
            tracks = listOf(
                Track(id = "1", title = "One", artists = "A", durationMs = 200_000L),
                Track(id = "2", title = "Two", artists = "B", durationMs = 200_000L),
            ),
            startIndex = 0,
        )
        // Open Shortcuts modal (which blocks regular hotkeys, but must NOT block hardware media keys)
        store.openModal(ActiveModal.Shortcuts)

        val scene = ImageComposeScene(width = 1000, height = 700, density = Density(1f)) {
            val st by store.state.collectAsState()
            YaWaveTheme(dark = true) {
                AppShell(
                    state = st,
                    store = store,
                    onLogout = {},
                    pageContent = {},
                )
            }
        }
        try {
            scene.render()
            assertTrue(store.state.value.player.isPlaying)
            assertEquals("1", store.state.value.player.currentTrack?.id)

            // MediaPlayPause pauses
            scene.sendKeyEvent(KeyEvent(Key.MediaPlayPause, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.MediaPlayPause, KeyEventType.KeyUp))
            scene.render()
            assertFalse(store.state.value.player.isPlaying, "MediaPlayPause should pause")

            // MediaPlay resumes
            scene.sendKeyEvent(KeyEvent(Key.MediaPlay, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.MediaPlay, KeyEventType.KeyUp))
            scene.render()
            assertTrue(store.state.value.player.isPlaying, "MediaPlay should resume")

            // MediaNext advances to track 2
            scene.sendKeyEvent(KeyEvent(Key.MediaNext, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.MediaNext, KeyEventType.KeyUp))
            scene.render()
            assertEquals("2", store.state.value.player.currentTrack?.id, "MediaNext should switch to next track")

            // MediaPrevious returns to track 1
            scene.sendKeyEvent(KeyEvent(Key.MediaPrevious, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.MediaPrevious, KeyEventType.KeyUp))
            scene.render()
            assertEquals("1", store.state.value.player.currentTrack?.id, "MediaPrevious should switch to previous track")

            // MediaPause pauses
            scene.sendKeyEvent(KeyEvent(Key.MediaPause, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.MediaPause, KeyEventType.KeyUp))
            scene.render()
            assertFalse(store.state.value.player.isPlaying, "MediaPause should pause")
        } finally {
            scene.close()
        }

        scope.cancel()
        api.close()
    }

    @Test
    fun mprisControllerHandlesLiveSessionDbusCommandsWhenAvailable() {
        val isLinux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
        val socketPath = parseDbusSessionUnixPath()
        val dbusSend = File("/usr/bin/dbus-send")
        if (!isLinux || socketPath == null || !Files.exists(socketPath) || !dbusSend.canExecute()) {
            return
        }

        val events = CopyOnWriteArrayList<String>()
        val latch = CountDownLatch(6)
        val testBusName = "org.mpris.MediaPlayer2.yawave_test_${ProcessHandle.current().pid()}_${System.nanoTime()}"

        val controller = MprisMediaController(
            callbacks = MprisCallbacks(
                onPlay = { events.add("play"); latch.countDown() },
                onPause = { events.add("pause"); latch.countDown() },
                onPlayPause = { events.add("play_pause"); latch.countDown() },
                onStop = { events.add("stop"); latch.countDown() },
                onNext = { events.add("next"); latch.countDown() },
                onPrevious = { events.add("previous"); latch.countDown() },
            ),
            busNamePrefix = testBusName,
            socketPath = socketPath,
        )

        try {
            val initialMeta = PlatformMediaMetadata(
                trackId = "777",
                title = "Кино — Группа крови",
                artists = listOf("Виктор Цой", "Кино"),
                album = "Группа крови",
                coverUrl = "https://example.com/cover.jpg",
                durationMs = 240_000L,
                positionMs = 15_000L,
                isPlaying = true,
                canGoNext = true,
                canGoPrevious = true,
            )
            // Calling updateMetadata before start() must not poison lastSnapshot
            controller.updateMetadata(initialMeta)

            assertTrue(controller.start(), "MprisMediaController should connect to session D-Bus")
            val busName = controller.ownedBusName ?: error("Expected owned bus name")

            controller.updateMetadata(initialMeta)

            val statusOut = runDbusSend(
                "--session", "--print-reply", "--dest=$busName",
                "/org/mpris/MediaPlayer2",
                "org.freedesktop.DBus.Properties.Get",
                "string:org.mpris.MediaPlayer2.Player",
                "string:PlaybackStatus",
            )
            assertTrue(statusOut.contains("\"Playing\""), "Expected Playing status, got: $statusOut")

            val metaOut = runDbusSend(
                "--session", "--print-reply", "--dest=$busName",
                "/org/mpris/MediaPlayer2",
                "org.freedesktop.DBus.Properties.Get",
                "string:org.mpris.MediaPlayer2.Player",
                "string:Metadata",
            )
            assertTrue(metaOut.contains("Кино — Группа крови"), "Expected Cyrillic track title in Metadata, got: $metaOut")
            assertTrue(metaOut.contains("Виктор Цой"), "Expected Cyrillic artist in Metadata, got: $metaOut")

            // GetAll with empty interface name should return both root and player properties
            val allEmptyOut = runDbusSend(
                "--session", "--print-reply", "--dest=$busName",
                "/org/mpris/MediaPlayer2",
                "org.freedesktop.DBus.Properties.GetAll",
                "string:",
            )
            assertTrue(allEmptyOut.contains("Identity"), "Expected Identity in GetAll(\"\"), got: $allEmptyOut")
            assertTrue(allEmptyOut.contains("PlaybackStatus"), "Expected PlaybackStatus in GetAll(\"\"), got: $allEmptyOut")

            listOf("PlayPause", "Play", "Pause", "Stop", "Next", "Previous").forEach { method ->
                runDbusSend(
                    "--session", "--print-reply", "--dest=$busName",
                    "/org/mpris/MediaPlayer2",
                    "org.mpris.MediaPlayer2.Player.$method",
                )
            }

            assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for MPRIS callbacks, got: $events")
            assertEquals(listOf("play_pause", "play", "pause", "stop", "next", "previous"), events.toList())

            controller.updateMetadata(
                initialMeta.copy(
                    coverUrl = null,
                    isPlaying = false,
                    canGoNext = false,
                    canGoPrevious = true,
                ),
            )
            val pausedOut = runDbusSend(
                "--session", "--print-reply", "--dest=$busName",
                "/org/mpris/MediaPlayer2",
                "org.freedesktop.DBus.Properties.Get",
                "string:org.mpris.MediaPlayer2.Player",
                "string:PlaybackStatus",
            )
            assertTrue(pausedOut.contains("\"Paused\""), "Expected Paused status, got: $pausedOut")

            val playerctl = File("/usr/bin/playerctl")
            if (playerctl.canExecute()) {
                val playerName = busName.removePrefix("org.mpris.MediaPlayer2.")
                val pStatus = runTool("/usr/bin/playerctl", "-p", playerName, "status").trim()
                assertEquals("Paused", pStatus)
                val pTitle = runTool("/usr/bin/playerctl", "-p", playerName, "metadata", "xesam:title").trim()
                assertEquals("Кино — Группа крови", pTitle)
            }
        } finally {
            controller.close()
        }
    }

    private fun runDbusSend(vararg args: String): String =
        runTool("/usr/bin/dbus-send", *args)

    private fun runTool(binary: String, vararg args: String): String {
        val proc = ProcessBuilder(listOf(binary) + args)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        assertTrue(proc.waitFor(5, TimeUnit.SECONDS), "$binary timed out: ${args.joinToString(" ")}")
        assertEquals(0, proc.exitValue(), "$binary failed (${proc.exitValue()}): $output")
        return output
    }
}

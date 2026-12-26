package com.yawave.app.ui.shell

import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.awt.EventQueue
import java.awt.SystemTray
import java.awt.image.BufferedImage
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class DesktopTrayTest {
    private val track = Track(id = "1", title = "Свет", artists = "Группа")
    private val player = PlayerUiState(queue = listOf(track), index = 0, isPlaying = true)

    @Test
    fun signedOutDisablesPlaybackAndClearsMetadata() {
        val menu = desktopTrayState(null, "en")
        assertEquals("YaWave", menu.tooltip)
        assertEquals("Show window", menu.show)
        assertEquals("Volume: 80%", menu.volume)
        assertEquals("Exit", menu.exit)
        assertFalse(menu.canPlay)
        assertFalse(menu.hasTrack)
        assertFalse(menu.canGoNext)
    }

    @Test
    fun playCanStartWaveWhenSignedInWithEmptyQueue() {
        val menu = desktopTrayState(AppUiState())
        assertEquals("Играть", menu.playPause)
        assertTrue(menu.canPlay)
        assertFalse(menu.hasTrack)
        assertFalse(menu.canGoNext)
    }

    @Test
    fun startingWaveCanBeStoppedBeforeAQueueIsAvailable() {
        val initial = AppUiState()
        val loading = desktopTrayState(initial.copy(wave = initial.wave.copy(loading = true, activeStation = "user:onyourwave")))
        assertTrue(loading.canStop)
        assertFalse(loading.hasTrack)
        assertFalse(desktopTrayState(initial).canStop)
        assertFalse(desktopTrayState(initial.copy(wave = initial.wave.copy(loading = true))).canStop)
    }

    @Test
    fun playerChangesUpdateLabelsWhilePositionTicksLeaveMenuAlone() {
        val state = AppUiState(player = player, likedTrackIds = setOf(track.id))
        val menu = desktopTrayState(state)
        assertEquals("Пауза", menu.playPause)
        assertEquals("Убрать лайк", menu.like)
        assertEquals("Не нравится", menu.dislike)
        assertEquals("Громкость: 80%", menu.volume)
        assertTrue(menu.tooltip.contains("Группа — Свет"))
        assertTrue(menu.hasTrack)
        assertFalse(menu.canGoNext)
        assertEquals(menu, desktopTrayState(state.copy(player = player.copy(positionSec = 5f))))
        assertEquals("Громкость: 65%", desktopTrayState(state.copy(player = player.copy(volume = 0.65f))).volume)
        assertEquals("Громкость: без звука", desktopTrayState(state.copy(player = player.copy(muted = true))).volume)
        assertEquals("Громкость: без звука", desktopTrayState(state.copy(player = player.copy(volume = 0f))).volume)

        val paused = desktopTrayState(AppUiState(
            player = player.copy(isPlaying = false, volume = 0.4f, muted = true),
            lang = "en",
            dislikedTrackIds = setOf(track.id),
        ))
        assertEquals("Play", paused.playPause)
        assertEquals("Like", paused.like)
        assertEquals("Volume: muted", paused.volume)
        assertEquals(com.yawave.app.ui.i18n.EnStrings.removeFromDisliked, paused.dislike)
    }

    @Test
    fun nextIsAvailableForQueuedTracksRepeatAndWave() {
        for (p in listOf(
            player.copy(queue = listOf(track, track.copy(id = "2"))),
            player.copy(repeatMode = RepeatMode.All),
            player.copy(isWaveQueue = true),
        )) {
            assertTrue(desktopTrayState(AppUiState(player = p)).canGoNext)
        }
    }

    @Test
    fun everyTrayUsesTheSameCommandsAndAvailability() {
        val signedOut = desktopTrayState(null).menuEntries()
        assertEquals(TrayAction.entries.toList(), signedOut.mapNotNull { it.action })
        assertEquals(listOf(TrayAction.Show, TrayAction.Exit), signedOut.filter { it.enabled }.mapNotNull { it.action })
        val playing = desktopTrayState(AppUiState(player = player)).menuEntries()
        assertEquals(listOf(TrayAction.Next), playing.filterNot { it.enabled }.mapNotNull { it.action })
        assertEquals("Пауза", playing.single { it.action == TrayAction.PlayPause }.label)
    }

    @Test
    fun pendingNativeRegistrationDoesNotEnableHidingAndCanBeDisposedTwice() {
        if (SystemTray.isSupported()) return
        val dir = Files.createTempDirectory("yawave-tray")
        try {
            EventQueue.invokeAndWait {
                val tray = DesktopTray(onShow = {}, onExit = {})
                tray.bind(null, "ru")
                val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
                assertFalse(tray.install(image, dir.resolve("bus")))
                tray.dispose()
                tray.dispose()
                assertFalse(tray.isAvailable)
            }
        } finally {
            Files.delete(dir)
        }
    }

    @Test
    fun trayScrollAdjustsVolumeClampsAndUnmutes() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = YaMusicApi(
            HttpClient(MockEngine {
                respond(
                    content = """{"result":{}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }),
        )
        val store = AppStore(api = api, scope = scope)
        val tray = DesktopTray(onShow = {}, onExit = {})
        try {
            tray.bind(store, "ru")
            store.setVolume(0.50f)

            tray.scroll(-120, "vertical")
            assertEquals(0.55f, store.state.value.player.volume, 0.0001f)
            assertFalse(store.state.value.player.muted)

            tray.scroll(120, "vertical")
            assertEquals(0.50f, store.state.value.player.volume, 0.0001f)

            tray.scroll(-1, "vertical")
            assertEquals(0.55f, store.state.value.player.volume, 0.0001f)

            tray.scroll(-120, "horizontal")
            assertEquals(0.55f, store.state.value.player.volume, 0.0001f)

            tray.scroll(0, "vertical")
            assertEquals(0.55f, store.state.value.player.volume, 0.0001f)

            // Multi-notch clamp & bounds clamping
            tray.scroll(-240, "vertical")
            assertEquals(0.65f, store.state.value.player.volume, 0.0001f)

            store.setVolume(0.95f)
            tray.scroll(-1200, "vertical")
            assertEquals(1f, store.state.value.player.volume, 0.0001f)

            store.setVolume(0.02f)
            tray.scroll(120, "vertical")
            assertEquals(0f, store.state.value.player.volume, 0.0001f)
            assertTrue(store.state.value.player.muted)

            // Unmute on scroll up (negative delta), ignore scroll down (positive delta) while muted
            store.setVolume(0.40f)
            store.toggleMute()
            assertTrue(store.state.value.player.muted)

            tray.scroll(120, "vertical")
            assertTrue(store.state.value.player.muted)
            assertEquals(0.40f, store.state.value.player.volume, 0.0001f)

            tray.scroll(-120, "vertical")
            assertFalse(store.state.value.player.muted)
            assertEquals(0.05f, store.state.value.player.volume, 0.0001f)
        } finally {
            tray.dispose()
            store.release()
            api.close()
            scope.cancel()
        }
    }

    @Test
    fun windowsWheelDeltaMapsToTrayVolumeScroll() {
        assertEquals(-120, windowsWheelDeltaToTrayScrollDelta(120))
        assertEquals(120, windowsWheelDeltaToTrayScrollDelta(-120))
        assertEquals(0, windowsWheelDeltaToTrayScrollDelta(0))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = YaMusicApi(
            HttpClient(MockEngine {
                respond(
                    content = """{"result":{}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }),
        )
        val store = AppStore(api = api, scope = scope)
        val tray = DesktopTray(onShow = {}, onExit = {})
        try {
            tray.bind(store, "ru")
            store.setVolume(0.50f)

            tray.scroll(windowsWheelDeltaToTrayScrollDelta(120), "vertical")
            assertEquals(0.55f, store.state.value.player.volume, 0.0001f)

            tray.scroll(windowsWheelDeltaToTrayScrollDelta(-120), "vertical")
            assertEquals(0.50f, store.state.value.player.volume, 0.0001f)

            store.toggleMute()
            assertTrue(store.state.value.player.muted)
            tray.scroll(windowsWheelDeltaToTrayScrollDelta(120), "vertical")
            assertFalse(store.state.value.player.muted)
            assertEquals(0.05f, store.state.value.player.volume, 0.0001f)
        } finally {
            tray.dispose()
            store.release()
            api.close()
            scope.cancel()
        }
    }

    @Test
    fun windowsTrayWheelHitMatchesOnlyTaskbarAndOverflowInsideIconRect() {
        val rect = TrayRect(left = 1700, top = 1040, right = 1724, bottom = 1080)

        for (trayClass in listOf(
            "Shell_TrayWnd",
            "Shell_SecondaryTrayWnd",
            "NotifyIconOverflowWindow",
            "TopLevelWindowForOverflowXamlIsland",
            "Xaml_WindowedPopupClass",
        )) {
            assertTrue(isTrayWheelHit(1712, 1060, rect, trayClass), "Expected hit for $trayClass")
            assertTrue(isTrayWheelHit(1700, 1040, rect, trayClass), "Expected top-left edge hit for $trayClass")
            assertFalse(isTrayWheelHit(1724, 1060, rect, trayClass), "Right edge is exclusive for $trayClass")
            assertFalse(isTrayWheelHit(1712, 1080, rect, trayClass), "Bottom edge is exclusive for $trayClass")
            assertFalse(isTrayWheelHit(1699, 1060, rect, trayClass), "Outside left for $trayClass")
        }

        for (appClass in listOf("Chrome_WidgetWin_1", "SunAwtFrame", "ApplicationFrameWindow", "", null)) {
            assertFalse(isTrayWheelHit(1712, 1060, rect, appClass), "Expected rejection for $appClass")
        }
    }

    @Test
    fun windowsTrayWin32StructuresHaveValidLayout() {
        val nid = NotifyIconDataW()
        val id = NotifyIconIdentifier()
        val hook = MsllHookStruct()
        val wc = TrayWndClassExW()
        val guid = WinGuid()

        assertTrue(nid.size() > 0)
        assertTrue(id.size() > 0)
        assertTrue(hook.size() > 0)
        assertTrue(wc.size() > 0)
        assertEquals(16, guid.size())

        val packed = packWinPoint(-120, 1050)
        assertEquals(-120, (packed and 0xFFFFFFFFL).toInt())
        assertEquals(1050, (packed ushr 32).toInt())
    }
}

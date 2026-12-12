package com.yawave.app.ui.state

import androidx.compose.ui.input.key.Key
import com.yawave.app.network.YaMusicApi
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class HotkeysTest {

    private class MemorySettingsStorage(var saved: PersistedSettings = PersistedSettings()) : AppSettingsStorage {
        override fun load(): PersistedSettings = saved
        override fun save(settings: PersistedSettings) {
            saved = settings.normalized()
        }
    }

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
    fun defaultsMatchExpectedKeysAndEscapeIsNotBindable() {
        val defaults = defaultHotkeyBindings()
        assertEquals(HotkeyAction.TogglePlay, findHotkeyActionForKey(defaults, Key.Spacebar))
        assertEquals(HotkeyAction.NextTrack, findHotkeyActionForKey(defaults, Key.N))
        assertEquals(HotkeyAction.PrevTrack, findHotkeyActionForKey(defaults, Key.P))
        assertEquals(HotkeyAction.ToggleLike, findHotkeyActionForKey(defaults, Key.L))
        assertEquals(HotkeyAction.ToggleMute, findHotkeyActionForKey(defaults, Key.M))
        assertEquals(HotkeyAction.ToggleFullscreen, findHotkeyActionForKey(defaults, Key.F))
        assertNull(HotkeyKeyCatalog.nameForKey(Key.Escape))
        assertEquals("Пробел", HotkeyKeyCatalog.labelForName("Space"))
        assertEquals("—", HotkeyKeyCatalog.labelForName(null))
        assertEquals("—", HotkeyKeyCatalog.labelForName("UnknownKey"))
    }

    @Test
    fun assigningKeyStealsItFromPreviousActionAndSurvivesSerialization() {
        val initial = defaultHotkeyBindings()
        // Rebind TogglePlay from Space to KeyN (which belongs to NextTrack by default)
        val updated = assignHotkeyBinding(initial, HotkeyAction.TogglePlay, 0, "KeyN")
        assertEquals(listOf("KeyN"), updated[HotkeyAction.TogglePlay])
        assertEquals(listOf<String?>(null), updated[HotkeyAction.NextTrack])
        assertEquals(HotkeyAction.TogglePlay, findHotkeyActionForKey(updated, Key.N))
        assertNull(findHotkeyActionForKey(updated, Key.Spacebar))

        // Persist through JSON roundtrip
        val encoded = PersistedSettings.encode(PersistedSettings(hotkeys = serializeHotkeyBindings(updated)))
        val decoded = PersistedSettings.decodeOrDefault(encoded)
        val restored = resolveHotkeyBindings(decoded.hotkeys)
        assertEquals(updated, restored)
    }

    @Test
    fun invalidKeyNamesAndOutOfBoundsSlotsAreIgnored() {
        val initial = defaultHotkeyBindings()
        assertEquals(initial, assignHotkeyBinding(initial, HotkeyAction.TogglePlay, 0, "Escape"))
        assertEquals(initial, assignHotkeyBinding(initial, HotkeyAction.TogglePlay, 0, "NonExistent"))
        assertEquals(initial, assignHotkeyBinding(initial, HotkeyAction.TogglePlay, 5, "KeyK"))
        assertEquals(initial, assignHotkeyBinding(initial, HotkeyAction.TogglePlay, -1, "KeyK"))
    }

    @Test
    fun storeRebindsPersistsCancelsAndResetsHotkeys() {
        val storage = MemorySettingsStorage()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val api = dummyApi()
        val store = AppStore(api = api, scope = scope, settingsStorage = storage)

        store.openModal(ActiveModal.Shortcuts)
        store.startHotkeyCapture(HotkeyAction.TogglePlay, 0)
        assertEquals(HotkeyAction.TogglePlay to 0, store.state.value.capturingHotkey)

        // Clicking same slot again toggles capture off
        store.startHotkeyCapture(HotkeyAction.TogglePlay, 0)
        assertNull(store.state.value.capturingHotkey)

        // Start capture and assign KeyK
        store.startHotkeyCapture(HotkeyAction.TogglePlay, 0)
        store.assignHotkey(HotkeyAction.TogglePlay, 0, "KeyK")
        assertNull(store.state.value.capturingHotkey)
        assertEquals(listOf("KeyK"), store.state.value.hotkeys[HotkeyAction.TogglePlay])
        assertTrue(storage.saved.hotkeys.isNotEmpty())

        // Closing modal clears capture
        store.startHotkeyCapture(HotkeyAction.ToggleMute, 0)
        store.closeModal()
        assertNull(store.state.value.capturingHotkey)

        // New store loads persisted hotkeys
        val store2 = AppStore(api = api, scope = scope, settingsStorage = storage)
        assertEquals(listOf("KeyK"), store2.state.value.hotkeys[HotkeyAction.TogglePlay])

        // Reset restores defaults and clears persisted map
        store2.resetHotkeys()
        assertEquals(defaultHotkeyBindings(), store2.state.value.hotkeys)
        assertTrue(storage.saved.hotkeys.isEmpty())

        scope.cancel()
        api.close()
    }
}

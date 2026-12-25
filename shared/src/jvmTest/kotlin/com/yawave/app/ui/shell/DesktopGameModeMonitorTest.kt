package com.yawave.app.ui.shell

import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.resolveEffectiveLightMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopGameModeMonitorTest {

    private fun buildVariantReply(
        variantSig: String,
        value: Int,
        messageType: Int = DbusMessage.TYPE_METHOD_RETURN,
        messageSig: String? = "v",
    ): DbusMessage {
        val body = DbusWriter().apply {
            writeVariant(variantSig) {
                writeUint32(value)
            }
        }.toByteArray()
        return DbusMessage(
            type = messageType,
            flags = 0,
            serial = 10,
            replySerial = 1,
            signature = messageSig,
            body = body,
            littleEndian = true,
        )
    }

    @Test
    fun parseGameModeClientCountReplyHandlesInt32Uint32AndErrors() {
        assertEquals(0, parseGameModeClientCountReply(buildVariantReply("i", 0)))
        assertEquals(2, parseGameModeClientCountReply(buildVariantReply("i", 2)))
        assertEquals(1, parseGameModeClientCountReply(buildVariantReply("u", 1)))

        val serviceUnknownError = DbusMessage(
            type = DbusMessage.TYPE_ERROR,
            flags = 0,
            serial = 11,
            replySerial = 1,
            errorName = "org.freedesktop.DBus.Error.ServiceUnknown",
            signature = "s",
            body = DbusWriter().apply { writeString("not running") }.toByteArray(),
        )
        assertNull(parseGameModeClientCountReply(serviceUnknownError))

        val nameHasNoOwnerError = DbusMessage(
            type = DbusMessage.TYPE_ERROR,
            flags = 0,
            serial = 14,
            replySerial = 1,
            errorName = "org.freedesktop.DBus.Error.NameHasNoOwner",
            signature = "s",
            body = DbusWriter().apply { writeString("no owner") }.toByteArray(),
        )
        assertNull(parseGameModeClientCountReply(nameHasNoOwnerError))

        val stringVariant = DbusMessage(
            type = DbusMessage.TYPE_METHOD_RETURN,
            flags = 0,
            serial = 12,
            replySerial = 1,
            signature = "v",
            body = DbusWriter().apply { writeVariant("s") { writeString("invalid") } }.toByteArray(),
        )
        assertNull(parseGameModeClientCountReply(stringVariant))

        val emptyBody = DbusMessage(
            type = DbusMessage.TYPE_METHOD_RETURN,
            flags = 0,
            serial = 13,
            replySerial = 1,
            signature = "v",
            body = byteArrayOf(),
        )
        assertNull(parseGameModeClientCountReply(emptyBody))
    }

    @Test
    fun windowsGameModeClassifierHandlesD3dBusyBrowsersAndDisabledSetting() {
        assertTrue(
            isWindowsGameModeActive(
                qunsState = QUNS_RUNNING_D3D_FULL_SCREEN,
                windowsGameModeSettingEnabled = true,
            ),
        )
        assertFalse(
            isWindowsGameModeActive(
                qunsState = QUNS_RUNNING_D3D_FULL_SCREEN,
                windowsGameModeSettingEnabled = false,
            ),
        )
        assertTrue(
            isWindowsGameModeActive(
                qunsState = QUNS_BUSY,
                windowsGameModeSettingEnabled = true,
                isForegroundFullScreenGameWindow = true,
            ),
        )
        assertFalse(
            isWindowsGameModeActive(
                qunsState = QUNS_BUSY,
                windowsGameModeSettingEnabled = true,
                isForegroundFullScreenGameWindow = false,
            ),
        )
        assertFalse(
            isWindowsGameModeActive(
                qunsState = 5, // QUNS_ACCEPTS_NOTIFICATIONS
                windowsGameModeSettingEnabled = true,
                isForegroundFullScreenGameWindow = true,
            ),
        )

        assertTrue(
            isForegroundProcessLikelyGame(
                processCommand = "C:\\Program Files\\Steam\\steamapps\\common\\Cyberpunk 2077\\bin\\x64\\Cyberpunk2077.exe",
                foregroundPid = 4242L,
                currentPid = 1000L,
            ),
        )
        assertFalse(
            isForegroundProcessLikelyGame(
                processCommand = "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
                foregroundPid = 4242L,
                currentPid = 1000L,
            ),
        )
        assertFalse(
            isForegroundProcessLikelyGame(
                processCommand = "C:\\Users\\user\\AppData\\Local\\YaWave\\YaWave.exe",
                foregroundPid = 1000L,
                currentPid = 1000L,
            ),
        )
        assertFalse(
            isForegroundProcessLikelyGame(
                processCommand = "C:\\Program Files\\VideoLAN\\VLC\\vlc.exe",
                foregroundPid = 4242L,
                currentPid = 1000L,
            ),
        )
        assertFalse(
            isForegroundProcessLikelyGame(
                processCommand = "C:\\Users\\user\\AppData\\Local\\Programs\\Microsoft VS Code\\Code.exe",
                foregroundPid = 4242L,
                currentPid = 1000L,
            ),
        )
        assertFalse(
            isForegroundProcessLikelyGame(
                processCommand = "C:\\Program Files\\WindowsApps\\Microsoft.WindowsTerminal\\WindowsTerminal.exe",
                foregroundPid = 4242L,
                currentPid = 1000L,
            ),
        )
        assertFalse(
            isForegroundProcessLikelyGame(
                processCommand = "C:\\Program Files\\obs-studio\\bin\\64bit\\obs64.exe",
                foregroundPid = 4242L,
                currentPid = 1000L,
            ),
        )
        assertFalse(
            isForegroundProcessLikelyGame(
                processCommand = "C:\\Windows\\System32\\mstsc.exe",
                foregroundPid = 4242L,
                currentPid = 1000L,
            ),
        )
        assertTrue(
            isForegroundProcessLikelyGame(
                processCommand = "D:\\Games\\SteamLibrary\\steamapps\\common\\ELDEN RING\\Game\\eldenring.exe",
                foregroundPid = 4242L,
                currentPid = 1000L,
            ),
        )
    }

    @Test
    fun dbusNoAutoStartFlagRoundTripsInHeader() {
        val encoded = DbusMessage.encode(
            type = DbusMessage.TYPE_METHOD_CALL,
            serial = 7,
            flags = DbusMessage.FLAG_NO_AUTO_START,
            path = "/com/feralinteractive/GameMode",
            iface = "org.freedesktop.DBus.Properties",
            member = "Get",
            destination = "com.feralinteractive.GameMode",
        )
        assertEquals(DbusMessage.FLAG_NO_AUTO_START, encoded[2].toInt() and 0xFF)
        val decoded = DbusMessage.decode(encoded)
        assertEquals(DbusMessage.FLAG_NO_AUTO_START, decoded.flags)
    }

    @Test
    fun effectiveLightModeCombinations() {
        assertFalse(resolveEffectiveLightMode(lightMode = false, autoLightModeInGameMode = true, gameModeActive = false, isDesktop = true))
        assertTrue(resolveEffectiveLightMode(lightMode = true, autoLightModeInGameMode = false, gameModeActive = false, isDesktop = true))
        assertTrue(resolveEffectiveLightMode(lightMode = false, autoLightModeInGameMode = true, gameModeActive = true, isDesktop = true))
        assertFalse(resolveEffectiveLightMode(lightMode = false, autoLightModeInGameMode = false, gameModeActive = true, isDesktop = true))
        assertTrue(resolveEffectiveLightMode(lightMode = true, autoLightModeInGameMode = true, gameModeActive = true, isDesktop = true))

        // On mobile (isDesktop = false), Game Mode MUST never enable Light Mode automatically.
        assertFalse(resolveEffectiveLightMode(lightMode = false, autoLightModeInGameMode = true, gameModeActive = true, isDesktop = false))
        assertFalse(resolveEffectiveLightMode(lightMode = false, autoLightModeInGameMode = true, gameModeActive = false, isDesktop = false))
        assertTrue(resolveEffectiveLightMode(lightMode = true, autoLightModeInGameMode = true, gameModeActive = true, isDesktop = false))
        assertTrue(resolveEffectiveLightMode(lightMode = true, autoLightModeInGameMode = false, gameModeActive = false, isDesktop = false))

        assertFalse(AppUiState(lightMode = false, autoLightModeInGameMode = true, gameModeActive = false).effectiveLightMode)
        assertTrue(AppUiState(lightMode = true, autoLightModeInGameMode = false, gameModeActive = false).effectiveLightMode)
        assertTrue(AppUiState(lightMode = false, autoLightModeInGameMode = true, gameModeActive = true).effectiveLightMode)
        assertFalse(AppUiState(lightMode = false, autoLightModeInGameMode = false, gameModeActive = true).effectiveLightMode)
        assertTrue(AppUiState(lightMode = true, autoLightModeInGameMode = true, gameModeActive = true).effectiveLightMode)
    }
}

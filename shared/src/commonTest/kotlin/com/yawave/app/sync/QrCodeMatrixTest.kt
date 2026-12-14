package com.yawave.app.sync

import com.yawave.app.sync.discovery.QrCodeEncoder
import com.yawave.app.sync.discovery.QrCodeMatrix
import com.yawave.app.sync.protocol.InviteTransportMode
import com.yawave.app.sync.protocol.SyncInvitePayload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QrCodeMatrixTest {

    @Test
    fun encodesSyncInviteUriDeterministicallyWithValidFinderPatterns() {
        val invite = SyncInvitePayload(
            protocolVersion = 1,
            roomId = "room-42",
            hostPlatform = "Android 15",
            transportMode = InviteTransportMode.LOCAL_HOTSPOT,
            wifiSsid = "YaWave-Room-42",
            wifiPassphrase = "secret-password-123",
            hostIp = "192.168.43.1",
            port = 48123,
            sessionToken = "tok-abc-xyz-789",
        )
        val uri = invite.toUri()

        val first = QrCodeEncoder.encode(uri)
        val second = QrCodeEncoder.encode(uri)

        assertEquals(first, second)
        assertValidQrStructure(first)
        assertTrue(first.size in 21..57)
    }

    @Test
    fun encodesWifiQrPayloadDeterministicallyWithValidStructure() {
        val wifiQr = SyncInvitePayload.buildWifiQrString(
            ssid = "YaWave;Home:Test",
            passphrase = "pass\\word,1\"2",
        )
        val matrix = QrCodeEncoder.encode(wifiQr)

        assertEquals(matrix, QrCodeEncoder.encode(wifiQr))
        assertValidQrStructure(matrix)
        assertTrue(matrix.size >= 25)
    }

    @Test
    fun enforcesVersion1To10SizingAndByteCapacityLimit() {
        val v1 = QrCodeEncoder.encode("HELLO")
        assertEquals(21, v1.size)
        assertValidQrStructure(v1)

        val maxPayload = "a".repeat(271)
        val v10 = QrCodeEncoder.encode(maxPayload)
        assertEquals(57, v10.size)
        assertValidQrStructure(v10)

        assertFailsWith<IllegalArgumentException> {
            QrCodeEncoder.encode("a".repeat(272))
        }
    }

    private fun assertValidQrStructure(matrix: QrCodeMatrix) {
        val size = matrix.size
        assertTrue(size >= 21)
        assertEquals(0, (size - 17) % 4)
        assertEquals(size * size, matrix.modules.size)

        // Three 7x7 finder patterns
        assertFinderPattern(matrix, originX = 0, originY = 0)
        assertFinderPattern(matrix, originX = size - 7, originY = 0)
        assertFinderPattern(matrix, originX = 0, originY = size - 7)

        // Separators adjacent to finder patterns
        for (i in 0..7) {
            assertFalse(matrix.get(7, i))
            assertFalse(matrix.get(i, 7))
            assertFalse(matrix.get(size - 8, i))
            assertFalse(matrix.get(size - 1 - i, 7))
            assertFalse(matrix.get(7, size - 1 - i))
            assertFalse(matrix.get(i, size - 8))
        }

        // Dark module
        assertTrue(matrix.get(8, size - 8))

        // Timing patterns
        for (i in 8..size - 9) {
            val expected = (i % 2) == 0
            assertEquals(expected, matrix.get(i, 6))
            assertEquals(expected, matrix.get(6, i))
        }
    }

    private fun assertFinderPattern(matrix: QrCodeMatrix, originX: Int, originY: Int) {
        for (dy in 0..6) {
            for (dx in 0..6) {
                val expectedDark =
                    dx == 0 || dx == 6 || dy == 0 || dy == 6 ||
                        (dx in 2..4 && dy in 2..4)
                assertEquals(
                    expectedDark,
                    matrix.get(originX + dx, originY + dy),
                    "Finder mismatch at (${originX + dx}, ${originY + dy})",
                )
            }
        }
    }
}

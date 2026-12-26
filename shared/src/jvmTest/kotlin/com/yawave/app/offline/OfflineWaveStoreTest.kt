package com.yawave.app.offline

import com.yawave.app.network.OfflineTrackOwner
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest

class OfflineWaveStoreTest {
    @Test
    fun persistsAccountStateInSafeIndependentFiles() = runTest {
        val directory = Files.createTempDirectory("offline-wave-store")
        try {
            val store = DesktopOfflineWaveStore(directory)
            val snapshot = OfflineWaveSnapshot(
                settings = OfflineWaveSettings(autoLikesEnabled = true),
                ownership = mapOf("123" to setOf(OfflineTrackOwner.Manual, OfflineTrackOwner.AutoLikes)),
                shuffle = OfflineWaveShuffleState(listOf("123"), listOf("123", "456"), "456"),
            )
            store.save("../42", snapshot)
            assertEquals(snapshot, DesktopOfflineWaveStore(directory).load("../42"))
            assertEquals(OfflineWaveSnapshot(), store.load("42"))
            Files.list(directory).use { paths -> assertTrue(paths.allMatch { it.parent == directory }) }
            assertFailsWith<IllegalArgumentException> { store.save("", snapshot) }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun persistsLargeIntArraysInBinarySidecarsAndMigratesLegacyJson() = runTest {
        val directory = Files.createTempDirectory("offline-wave-sidecars")
        try {
            val uid = "user-42"
            val key = offlineWaveAccountKey(uid)
            val legacyJson = """
                {
                  "schemaVersion": 1,
                  "program": [1, -2, 305419896],
                  "machineState": [42, -99, 2147483647, -2147483648],
                  "serverData": [7, 8, 9]
                }
            """.trimIndent()
            Files.writeString(directory.resolve("$key.json"), legacyJson)

            val store = DesktopOfflineWaveStore(directory)
            val loadedLegacy = store.load(uid)
            assertEquals(listOf(1, -2, 305419896), loadedLegacy.program)
            assertEquals(listOf(42, -99, Int.MAX_VALUE, Int.MIN_VALUE), loadedLegacy.machineState)
            assertEquals(listOf(7, 8, 9), loadedLegacy.serverData)

            // Updating an unrelated field migrates legacy arrays into binary sidecars.
            store.update(uid) { it.copy(serverDataSessionId = "session-1") }
            assertTrue(Files.exists(directory.resolve("$key.program.bin")))
            assertTrue(Files.exists(directory.resolve("$key.ram.bin")))
            assertTrue(Files.exists(directory.resolve("$key.server.bin")))
            val migratedJson = Files.readString(directory.resolve("$key.json"))
            assertTrue(!migratedJson.contains("305419896"))

            val reloaded = DesktopOfflineWaveStore(directory).load(uid)
            assertEquals(loadedLegacy.copy(serverDataSessionId = "session-1"), reloaded)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun updateSerializesConcurrentWriters() = runTest {
        val store = InMemoryOfflineWaveStore()
        (1..20).map { index ->
            async {
                store.update("42") { snapshot ->
                    snapshot.copy(ownership = snapshot.ownership + ("$index" to setOf(OfflineTrackOwner.Manual)))
                }
            }
        }.awaitAll()
        assertEquals(20, store.load("42").ownership.size)
    }

    @Test
    fun settingsDefaultToOptInFalseAndCooldownFieldsPersistWithBackwardsCompat() = runTest {
        val defaults = OfflineWaveSettings()
        assertEquals(false, defaults.autoWaveEnabled)
        assertEquals(false, defaults.autoLikesEnabled)

        val directory = Files.createTempDirectory("offline-wave-cooldown")
        try {
            val uid = "user-99"
            val key = offlineWaveAccountKey(uid)
            Files.writeString(directory.resolve("$key.json"), """{"schemaVersion":1}""")
            val store = DesktopOfflineWaveStore(directory)
            val legacy = store.load(uid)
            assertEquals(0L, legacy.apiCooldownUntilMs)
            assertEquals("", legacy.apiCooldownKind)

            store.update(uid) {
                it.copy(apiCooldownUntilMs = 123_456L, apiCooldownKind = "RateLimited")
            }
            val reloaded = DesktopOfflineWaveStore(directory).load(uid)
            assertEquals(123_456L, reloaded.apiCooldownUntilMs)
            assertEquals("RateLimited", reloaded.apiCooldownKind)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}

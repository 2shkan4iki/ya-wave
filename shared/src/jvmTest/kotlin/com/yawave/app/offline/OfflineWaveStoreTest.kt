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
}

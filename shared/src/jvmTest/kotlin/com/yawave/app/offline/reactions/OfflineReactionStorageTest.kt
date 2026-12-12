package com.yawave.app.offline.reactions

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class OfflineReactionStorageTest {
    @Test
    fun committedSnapshotRestoresFromDiskWithoutTemporaryFiles() = runTest {
        val directory = Files.createTempDirectory("yawave-reactions-test")
        try {
            val storage = DesktopOfflineReactionStorage(directory)
            val snapshot = OfflineReactionSnapshot(likedIds = setOf("7"))
            storage.save("../../42", snapshot)

            assertEquals(snapshot, DesktopOfflineReactionStorage(directory).load("../../42"))
            assertTrue(DesktopOfflineReactionStorage(directory).load("43").likedIds.isEmpty())
            Files.list(directory).use { files ->
                assertEquals(1L, files.count())
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}

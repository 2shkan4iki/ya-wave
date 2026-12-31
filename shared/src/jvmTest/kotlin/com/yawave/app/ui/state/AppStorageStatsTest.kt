package com.yawave.app.ui.state

import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppStorageStatsTest {
    @Test
    fun computeStorageBarSegmentsHandlesEmptyBreakdown() {
        assertTrue(computeStorageBarSegments(AppStorageBreakdown()).isEmpty())
        assertTrue(
            computeStorageBarSegments(
                AppStorageBreakdown(
                    audioBytes = 0L,
                    photoBytes = -10L,
                    textBytes = 0L,
                    otherBytes = 0L,
                    scanned = true,
                ),
            ).isEmpty(),
        )
    }

    @Test
    fun computeStorageBarSegmentsHandlesSingleCategory() {
        val segments = computeStorageBarSegments(
            AppStorageBreakdown(audioBytes = 4096L, audioFileCount = 1, scanned = true),
        )
        assertEquals(1, segments.size)
        assertEquals(AppStorageCategory.Audio, segments[0].category)
        assertEquals(4096L, segments[0].bytes)
        assertTrue(abs(segments[0].fraction - 1.0f) < 1e-4f)
    }

    @Test
    fun computeStorageBarSegmentsHandlesBalancedCategories() {
        val segments = computeStorageBarSegments(
            AppStorageBreakdown(
                audioBytes = 1000L,
                photoBytes = 1000L,
                textBytes = 1000L,
                aiModelBytes = 1000L,
                otherBytes = 1000L,
                scanned = true,
            ),
        )
        assertEquals(5, segments.size)
        segments.forEach { segment ->
            assertTrue(abs(segment.fraction - 0.20f) < 1e-4f, "Expected 0.20 for ${segment.category}, got ${segment.fraction}")
        }
        val sum = segments.sumOf { it.fraction.toDouble() }.toFloat()
        assertTrue(abs(sum - 1.0f) < 1e-4f)
    }

    @Test
    fun computeStorageBarSegmentsBoostsTinyCategoryUnderExtremeSkew() {
        val audio = 500L * 1024L * 1024L
        val text = 100L * 1024L
        val minVisible = 0.03f
        val segments = computeStorageBarSegments(
            AppStorageBreakdown(
                audioBytes = audio,
                textBytes = text,
                scanned = true,
            ),
            minVisibleFraction = minVisible,
        )
        assertEquals(2, segments.size)
        val audioSeg = segments.first { it.category == AppStorageCategory.Audio }
        val textSeg = segments.first { it.category == AppStorageCategory.Text }

        val rawTextFraction = text.toFloat() / (audio + text).toFloat()
        val expectedTextFraction = minVisible / (audio.toFloat() / (audio + text).toFloat() + minVisible)
        assertTrue(textSeg.fraction > rawTextFraction * 50f, "Expected text segment to be boosted above raw fraction")
        assertTrue(abs(textSeg.fraction - expectedTextFraction) < 1e-4f, "Expected ~$expectedTextFraction, got ${textSeg.fraction}")
        assertTrue(abs((audioSeg.fraction + textSeg.fraction) - 1.0f) < 1e-4f)
    }

    @Test
    fun scanAndGranularClearRespectCategoryBoundaries() {
        val root = Files.createTempDirectory("yawave-storage-test").toFile()
        try {
            val configRoot = File(root, "config").apply { mkdirs() }
            val cacheRoot = File(root, "cache").apply { mkdirs() }
            val tmpRoot = File(root, "tmp").apply { mkdirs() }

            // Audio
            val offlineTrack = writeSizedFile(File(configRoot, "offline/tracks/track1.mp3"), 1000)
            val fckTrack = writeSizedFile(File(configRoot, "fckcensor/tracks/track2.mp3"), 500)
            val syncChunk = writeSizedFile(File(tmpRoot, "yawave-sync/session1/chunk.mp3"), 300)
            val reservePart = writeSizedFile(File(tmpRoot, "yawave-reserve-123.part"), 200)
            val unrelatedTmp = writeSizedFile(File(tmpRoot, "unrelated.tmp"), 999)

            // Photos
            val offlineArtwork = writeSizedFile(File(configRoot, "offline/artwork/cover1.jpg"), 400)
            val cachedAsset = writeSizedFile(File(cacheRoot, "assets/sprites/icon.png"), 250)
            val cacheImage = writeSizedFile(File(cacheRoot, "image_cache/img1.bin"), 150)
            val coilDisk = writeSizedFile(File(tmpRoot, "coil3_disk_cache/img2.bin"), 100)

            // Text
            val indexJson = writeSizedFile(File(configRoot, "offline/index.json"), 60)
            val collectionsJson = writeSizedFile(File(configRoot, "offline/offline_collections.json"), 40)
            val waveSnapshot = writeSizedFile(File(configRoot, "offline-wave/42.json"), 120)
            val pendingReactions = writeSizedFile(File(configRoot, "offline-wave/reactions/pending.json"), 55)
            val configJson = writeSizedFile(File(configRoot, "config.json"), 80)
            val errorsLog = writeSizedFile(File(configRoot, "errors.log"), 90)

            // AI models
            val aiModelFile = writeSizedFile(File(configRoot, "models/spleeter-2stems/vocals.fp16.onnx"), 600)

            // Other
            val updatePkg = writeSizedFile(File(tmpRoot, "yawave-updates/yawave.AppImage"), 700)

            val initial = scanJvmStorageDirectories(configRoot, cacheRoot, tmpRoot)
            assertTrue(initial.scanned)
            assertFalse(initial.loading)
            assertEquals(2000L, initial.audioBytes)
            assertEquals(4, initial.audioFileCount)
            assertEquals(900L, initial.photoBytes)
            assertEquals(4, initial.photoFileCount)
            assertEquals(445L, initial.textBytes)
            assertEquals(6, initial.textFileCount)
            assertEquals(600L, initial.aiModelBytes)
            assertEquals(1, initial.aiModelFileCount)
            assertEquals(700L, initial.otherBytes)
            assertEquals(1, initial.otherFileCount)

            // Clear audio temp caches -> downloaded tracks & fckcensor & unrelated tmp preserved
            val freedAudioTemp = clearJvmAudioTempCaches(tmpRoot)
            assertEquals(500L, freedAudioTemp)
            assertTrue(offlineTrack.isFile)
            assertTrue(fckTrack.isFile)
            assertTrue(unrelatedTmp.isFile)
            assertTrue(aiModelFile.isFile)
            assertFalse(syncChunk.exists())
            assertFalse(reservePart.exists())

            val afterAudioClear = scanJvmStorageDirectories(configRoot, cacheRoot, tmpRoot)
            assertEquals(1500L, afterAudioClear.audioBytes)
            assertEquals(2, afterAudioClear.audioFileCount)
            assertEquals(900L, afterAudioClear.photoBytes)
            assertEquals(445L, afterAudioClear.textBytes)
            assertEquals(600L, afterAudioClear.aiModelBytes)
            assertEquals(700L, afterAudioClear.otherBytes)

            // Clear photo caches -> offline artwork preserved
            val freedPhotos = clearJvmPhotoCaches(cacheRoot, tmpRoot)
            assertEquals(500L, freedPhotos)
            assertTrue(offlineArtwork.isFile)
            assertTrue(aiModelFile.isFile)
            assertFalse(cachedAsset.exists())
            assertFalse(cacheImage.exists())
            assertFalse(coilDisk.exists())

            val afterPhotoClear = scanJvmStorageDirectories(configRoot, cacheRoot, tmpRoot)
            assertEquals(400L, afterPhotoClear.photoBytes)
            assertEquals(1, afterPhotoClear.photoFileCount)
            assertEquals(1500L, afterPhotoClear.audioBytes)
            assertEquals(445L, afterPhotoClear.textBytes)
            assertEquals(600L, afterPhotoClear.aiModelBytes)
            assertEquals(700L, afterPhotoClear.otherBytes)

            // Clear text & log caches -> config.json, offline JSON indexes, and pending reactions preserved
            val freedText = clearJvmTextAndLogCaches(configRoot)
            assertEquals(210L, freedText)
            assertTrue(configJson.isFile)
            assertTrue(indexJson.isFile)
            assertTrue(collectionsJson.isFile)
            assertTrue(pendingReactions.isFile)
            assertTrue(aiModelFile.isFile)
            assertFalse(waveSnapshot.exists())
            assertFalse(errorsLog.exists())

            val afterTextClear = scanJvmStorageDirectories(configRoot, cacheRoot, tmpRoot)
            assertEquals(235L, afterTextClear.textBytes)
            assertEquals(4, afterTextClear.textFileCount)
            assertEquals(1500L, afterTextClear.audioBytes)
            assertEquals(400L, afterTextClear.photoBytes)
            assertEquals(600L, afterTextClear.aiModelBytes)
            assertEquals(700L, afterTextClear.otherBytes)

            // Clear other caches -> updates deleted, core data & AI models preserved
            val freedOther = clearJvmOtherCaches(tmpRoot)
            assertEquals(700L, freedOther)
            assertFalse(updatePkg.exists())
            assertTrue(configJson.isFile)
            assertTrue(offlineTrack.isFile)
            assertTrue(offlineArtwork.isFile)
            assertTrue(aiModelFile.isFile)

            val afterOtherClear = scanJvmStorageDirectories(configRoot, cacheRoot, tmpRoot)
            assertEquals(0L, afterOtherClear.otherBytes)
            assertEquals(0, afterOtherClear.otherFileCount)
            assertEquals(600L, afterOtherClear.aiModelBytes)
            assertEquals(1, afterOtherClear.aiModelFileCount)

            // Clear AI model files -> models/ cleared, core data preserved
            val freedAiModels = clearJvmAiModelFiles(configRoot)
            assertEquals(600L, freedAiModels)
            assertFalse(aiModelFile.exists())
            assertTrue(configJson.isFile)
            assertTrue(offlineTrack.isFile)
            assertTrue(offlineArtwork.isFile)

            val finalScan = scanJvmStorageDirectories(configRoot, cacheRoot, tmpRoot)
            assertEquals(0L, finalScan.otherBytes)
            assertEquals(0, finalScan.otherFileCount)
            assertEquals(0L, finalScan.aiModelBytes)
            assertEquals(0, finalScan.aiModelFileCount)
            assertEquals(1500L, finalScan.audioBytes)
            assertEquals(400L, finalScan.photoBytes)
            assertEquals(235L, finalScan.textBytes)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun scanMissingDirectoriesReturnsEmptyBreakdownWithoutThrowing() {
        val root = Files.createTempDirectory("yawave-storage-empty").toFile()
        try {
            val missing = File(root, "does-not-exist")
            val breakdown = scanJvmStorageDirectories(
                configRoot = File(missing, "config"),
                cacheRoot = File(missing, "cache"),
                tmpRoot = File(missing, "tmp"),
            )
            assertTrue(breakdown.scanned)
            assertEquals(0L, breakdown.totalBytes)
            assertEquals(0L, clearDirectoryContents(File(missing, "dir")))
            assertEquals(0L, clearJvmAudioTempCaches(File(missing, "tmp")))
            assertEquals(0L, clearJvmPhotoCaches(File(missing, "cache"), File(missing, "tmp")))
            assertEquals(0L, clearJvmTextAndLogCaches(File(missing, "config")))
            assertEquals(0L, clearJvmAiModelFiles(File(missing, "config")))
            assertEquals(0L, clearJvmOtherCaches(File(missing, "tmp")))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun writeSizedFile(file: File, size: Int): File {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(size) { 1 })
        return file
    }
}

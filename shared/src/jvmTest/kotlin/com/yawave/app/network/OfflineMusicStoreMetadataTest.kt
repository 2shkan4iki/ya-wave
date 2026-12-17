package com.yawave.app.network

import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.createYaWaveImageLoader
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class OfflineMusicStoreMetadataTest {
    @Test
    fun offlineTrackMetadataRoundTripsLyricsArtistCoversAndLocalArtwork() = runTest {
        val id = "offline-metadata-" + UUID.randomUUID()
        val artistId = "artist-" + UUID.randomUUID()
        val key = OfflineArtwork.artistKey(artistId)
        val track = Track(
            id = id,
            title = "Offline song",
            artists = "Offline artist",
            artistList = listOf(Named(artistId, "Offline artist", cover = "https://example.test/avatar.jpg")),
            cover = "https://example.test/cover.jpg",
        )
        val lyrics = Lyrics(
            synced = listOf(SyncLine(from = 1.5f, to = 2.5f, text = "Saved line")),
            source = "LRCLIB",
            text = listOf("Saved plain lyric"),
            writers = "Writer",
        )
        val imageBytes = ByteArrayOutputStream().also { output ->
            ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", output)
        }.toByteArray()
        val artworkPath = OfflineMusicStore.baseDir().resolve("artwork")
            .resolve(OfflineIndexCodec.sanitizeTrackId(key) + ".img")
        try {
            OfflineMusicStore.saveTrack(
                OfflineTrackMeta.fromTrack(track, id + ".mp3", "MP3", 3L, 1L, lyrics = lyrics),
                byteArrayOf(1, 2, 3),
            ).getOrThrow()
            assertTrue(OfflineMusicStore.saveArtwork(key, imageBytes))

            val saved = OfflineMusicStore.loadIndex().single { it.id == id }
            assertEquals(lyrics, saved.lyrics?.toLyrics())
            assertEquals("https://example.test/avatar.jpg", saved.artistCovers.single())
            val localTrack = saved.toTrack()
            val localAvatar = assertNotNull(localTrack.artistList.single().cover)
            assertTrue(localAvatar.startsWith("file:"))

            val offlineArtists = buildDownloadedArtists(listOf(saved))
            assertEquals(1, offlineArtists.size)
            assertEquals(localAvatar, offlineArtists.single().fallbackCover)

            val client = HttpClientFactory.create()
            try {
                val loader = createYaWaveImageLoader(PlatformContext.INSTANCE, client)
                val result = loader.execute(
                    ImageRequest.Builder(PlatformContext.INSTANCE).data(localAvatar).size(24, 24).build(),
                )
                assertTrue(result is SuccessResult, "Coil should load cached artwork from $localAvatar; got $result")
                assertTrue(result.image.width > 0 && result.image.height > 0)
            } finally {
                client.close()
            }
        } finally {
            OfflineMusicStore.removeTrack(id)
            Files.deleteIfExists(artworkPath)
        }
    }

    @Test
    fun legacyOfflineMetadataWithoutLyricsOrArtistCoversStillDecodes() {
        val raw = """
            [{"id":"old-track","title":"Old","fileName":"old.mp3","formatLabel":"MP3","sizeBytes":3,"savedAtMs":1}]
        """.trimIndent()

        val decoded = OfflineIndexCodec.decode(raw).single()

        assertEquals(emptyList(), decoded.artistCovers)
        assertEquals(null, decoded.lyrics)
        assertEquals(setOf(OfflineTrackOwner.Manual), decoded.owners)
        assertTrue(decoded.hasManualOwnership)
        assertTrue(decoded.visibleTo("another-account"))
    }

    @Test
    fun automaticMetadataRequiresItsAccountAndLegacyAutomaticOwnershipIsPreserved() {
        val legacy = OfflineIndexCodec.decode("""[{"id":"auto","title":"Auto","isAutoDownloaded":true}]""").single()
        assertEquals(setOf(OfflineTrackOwner.AutoWave), legacy.owners)
        assertTrue(legacy.isAutomaticOnly)
        assertFalse(legacy.visibleTo(""))
        assertFalse(legacy.visibleTo("other"))
        assertTrue(legacy.copy(accountUid = "owner").visibleTo("owner"))
        assertFalse(legacy.copy(accountUid = "owner").visibleTo("other"))
    }

    @Test
    fun blankAccountScopedReadsExcludeUnclaimedAutomaticAudioAndKeepLegacyManualAudio() {
        val suffix = UUID.randomUUID().toString()
        val automaticId = "unclaimed-automatic-$suffix"
        val manualId = "legacy-manual-$suffix"
        val accountId = "account-automatic-$suffix"
        val uid = "owner-$suffix"
        var manualLease: String? = null
        var accountLease: String? = null
        try {
            val automaticPath = OfflineMusicStore.saveTrack(
                OfflineTrackMeta(automaticId, "Unclaimed", isAutoDownloaded = true), byteArrayOf(1),
            ).getOrThrow()
            val manualPath = OfflineMusicStore.saveTrack(
                OfflineTrackMeta(manualId, "Manual"), byteArrayOf(2),
            ).getOrThrow()
            val accountPath = OfflineMusicStore.saveTrack(
                OfflineTrackMeta(accountId, "Account", isAutoDownloaded = true, accountUid = uid), byteArrayOf(3),
            ).getOrThrow()

            assertFalse(OfflineMusicStore.loadIndex("").any { it.id == automaticId || it.id == accountId })
            assertEquals(null, OfflineMusicStore.localFilePath(automaticId, ""))
            assertFalse(OfflineMusicStore.isDownloaded(automaticId, ""))
            assertEquals(null, OfflineMusicStore.acquireTrack(automaticId, ""))
            assertTrue(Files.isRegularFile(java.nio.file.Path.of(automaticPath)))
            assertTrue(OfflineMusicStore.loadIndex().any { it.id == automaticId })

            assertTrue(OfflineMusicStore.loadIndex("").any { it.id == manualId })
            assertEquals(manualPath, OfflineMusicStore.localFilePath(manualId, ""))
            assertTrue(OfflineMusicStore.isDownloaded(manualId, ""))
            manualLease = assertNotNull(OfflineMusicStore.acquireTrack(manualId, ""))
            assertEquals(manualPath, manualLease)

            assertEquals(null, OfflineMusicStore.localFilePath(accountId, ""))
            assertFalse(OfflineMusicStore.isDownloaded(accountId, ""))
            assertEquals(null, OfflineMusicStore.acquireTrack(accountId, ""))
            assertEquals(accountPath, OfflineMusicStore.localFilePath(accountId, uid))
            accountLease = assertNotNull(OfflineMusicStore.acquireTrack(accountId, uid))
            assertEquals(accountPath, accountLease)
        } finally {
            manualLease?.let(OfflineMusicStore::releaseTrack)
            accountLease?.let(OfflineMusicStore::releaseTrack)
            OfflineMusicStore.removeTrack(automaticId, "")
            OfflineMusicStore.removeTrack(manualId, "")
            OfflineMusicStore.removeTrack(accountId, uid)
        }
    }

    @Test
    fun automaticEvictionPreservesManuallyPinnedAudioAndOtherOwners() {
        val id = "offline-owners-" + UUID.randomUUID()
        try {
            OfflineMusicStore.saveTrack(
                OfflineTrackMeta(id, "Shared", fileName = "$id.mp3", isAutoDownloaded = true, accountUid = "owner"),
                byteArrayOf(1, 2, 3),
            ).getOrThrow()
            assertTrue(OfflineMusicStore.addOwner(id, OfflineTrackOwner.Manual))
            assertTrue(OfflineMusicStore.addOwner(id, OfflineTrackOwner.AutoLikes))
            assertTrue(OfflineMusicStore.removeOwner(id, OfflineTrackOwner.AutoWave))
            assertTrue(OfflineMusicStore.removeOwner(id, OfflineTrackOwner.AutoLikes))
            val saved = OfflineMusicStore.loadIndex().single { it.id == id }
            assertEquals(setOf(OfflineTrackOwner.Manual), saved.owners)
            assertFalse(saved.isAutoDownloaded)
            assertTrue(OfflineMusicStore.isDownloaded(id))
            assertTrue(OfflineMusicStore.removeOwner(id, OfflineTrackOwner.Manual))
            assertFalse(OfflineMusicStore.isDownloaded(id))
        } finally {
            OfflineMusicStore.removeTrack(id)
        }
    }

    @Test
    fun staleMetadataUpdatesPreserveCurrentOwnershipWithoutRestoringRemovedOwners() {
        val id = "offline-stale-metadata-" + UUID.randomUUID()
        val uid = "owner-" + UUID.randomUUID()
        try {
            OfflineMusicStore.saveTrack(
                OfflineTrackMeta(id, "Automatic", fileName = "$id.mp3", isAutoDownloaded = true, accountUid = uid),
                byteArrayOf(1),
            ).getOrThrow()
            val stale = OfflineMusicStore.loadIndex(uid).single { it.id == id }
            assertTrue(OfflineMusicStore.addOwner(id, OfflineTrackOwner.Manual, uid))
            assertTrue(OfflineMusicStore.updateTrackMetadata(stale.copy(title = "With lyrics")))
            assertEquals(
                setOf(OfflineTrackOwner.Manual, OfflineTrackOwner.AutoWave),
                OfflineMusicStore.loadIndex(uid).single { it.id == id }.owners,
            )
            assertTrue(OfflineMusicStore.removeAutomaticOwners(id, uid))
            assertTrue(OfflineMusicStore.updateTrackMetadata(stale.copy(title = "Later lyrics")))
            val updated = OfflineMusicStore.loadIndex(uid).single { it.id == id }
            assertEquals("Later lyrics", updated.title)
            assertEquals(setOf(OfflineTrackOwner.Manual), updated.owners)
            assertFalse(updated.isAutoDownloaded)
        } finally {
            OfflineMusicStore.removeTrack(id, uid)
        }
    }

    @Test
    fun stagedImportRetainsSourceAndFailedReplacementRetainsPreviousAudio() {
        val id = "offline-import-" + UUID.randomUUID()
        val stage = Files.createTempFile("yawave-offline-import", ".part")
        try {
            Files.write(stage, byteArrayOf(4, 5, 6, 7))
            val meta = OfflineTrackMeta(id, "Imported", fileName = "$id.mp3")
            val imported = OfflineMusicStore.importTrack(meta, stage.toString()).getOrThrow()
            assertEquals(listOf<Byte>(4, 5, 6, 7), Files.readAllBytes(java.nio.file.Path.of(imported)).toList())
            assertTrue(Files.isRegularFile(stage))
            val failed = OfflineMusicStore.importTrack(meta.copy(title = "Broken"), stage.resolveSibling("missing-$id").toString())
            assertTrue(failed.isFailure)
            assertEquals(imported, OfflineMusicStore.localFilePath(id))
            assertEquals("Imported", OfflineMusicStore.loadIndex().single { it.id == id }.title)
        } finally {
            OfflineMusicStore.removeTrack(id)
            Files.deleteIfExists(stage)
        }
    }

    @Test
    fun playbackLeaseKeepsEvictedAudioUntilItIsReleased() {
        val id = "offline-lease-" + UUID.randomUUID()
        var leased: String? = null
        try {
            OfflineMusicStore.saveTrack(OfflineTrackMeta(id, "Leased", fileName = "$id.mp3"), byteArrayOf(1)).getOrThrow()
            leased = assertNotNull(OfflineMusicStore.acquireTrack(id))
            assertTrue(OfflineMusicStore.removeOwner(id, OfflineTrackOwner.Manual))
            assertFalse(OfflineMusicStore.isDownloaded(id))
            assertTrue(Files.isRegularFile(java.nio.file.Path.of(leased)))
            OfflineMusicStore.releaseTrack(leased)
            assertFalse(Files.exists(java.nio.file.Path.of(leased)))
        } finally {
            leased?.let(OfflineMusicStore::releaseTrack)
            OfflineMusicStore.removeTrack(id)
        }
    }

    @Test
    fun replacementPreservesManualOwnershipAndSameIdAccountsStayIsolated() {
        val id = "offline-replace-" + UUID.randomUUID()
        try {
            val manual = OfflineTrackMeta(id, "Manual", fileName = "$id.mp3", accountUid = "owner")
            val first = OfflineMusicStore.saveTrack(manual, byteArrayOf(1)).getOrThrow()
            val replacement = OfflineMusicStore.saveTrack(
                manual.copy(title = "Auto refresh", owners = setOf(OfflineTrackOwner.AutoWave), isAutoDownloaded = true),
                byteArrayOf(2),
            ).getOrThrow()
            assertTrue(first != replacement)
            assertFalse(Files.exists(java.nio.file.Path.of(first)))
            val saved = OfflineMusicStore.loadIndex().single { it.id == id }
            assertEquals(setOf(OfflineTrackOwner.Manual, OfflineTrackOwner.AutoWave), saved.owners)
            assertFalse(saved.isAutoDownloaded)
            val other = OfflineMusicStore.saveTrack(manual.copy(accountUid = "other"), byteArrayOf(3)).getOrThrow()
            assertTrue(other != replacement)
            assertEquals(replacement, OfflineMusicStore.localFilePath(id, "owner"))
            assertEquals(other, OfflineMusicStore.localFilePath(id, "other"))
            assertEquals(null, OfflineMusicStore.localFilePath(id))
            assertEquals(1L, OfflineMusicStore.totalSizeBytes("other"))
            assertTrue(OfflineMusicStore.removeAutomaticOwners(id, "owner"))
            assertEquals(setOf(OfflineTrackOwner.Manual), OfflineMusicStore.loadIndex("owner").single { it.id == id }.owners)
            assertTrue(OfflineMusicStore.removeTrack(id, "owner"))
            assertTrue(OfflineMusicStore.isDownloaded(id, "other"))
            assertTrue(OfflineMusicStore.clearAccount("other"))
            assertFalse(OfflineMusicStore.isDownloaded(id, "other"))
        } finally {
            OfflineMusicStore.removeTrack(id, "owner")
            OfflineMusicStore.removeTrack(id, "other")
        }
    }

    @Test
    fun legacyManualMigrationBindsOnceAndLeavesUnknownAutomaticFilesUnclaimed() {
        val legacy = OfflineTrackMeta("manual", "Legacy")
        val automatic = OfflineTrackMeta("auto", "Auto", isAutoDownloaded = true)
        val first = OfflineIndexCodec.bindLegacy(listOf(legacy, automatic), "account-one")
        assertEquals("account-one", first.single { it.id == "manual" }.accountUid)
        assertEquals("", first.single { it.id == "auto" }.accountUid)
        val second = OfflineIndexCodec.bindLegacy(first, "account-two")
        assertEquals(first.toSet(), second.toSet())
    }

    @Test
    fun legacyMigrationMergesOwnersIntoExistingAccountAudio() {
        val legacy = OfflineTrackMeta("same-track", "Legacy", fileName = "legacy.mp3")
        val existing = OfflineTrackMeta(
            "same-track", "Automatic", fileName = "current.mp3",
            isAutoDownloaded = true, accountUid = "owner",
        )
        val merged = OfflineIndexCodec.bindLegacy(listOf(legacy, existing), "owner").single()
        assertEquals("owner", merged.accountUid)
        assertEquals("current.mp3", merged.fileName)
        assertEquals(setOf(OfflineTrackOwner.Manual, OfflineTrackOwner.AutoWave), merged.owners)
        assertFalse(merged.isAutoDownloaded)
    }

    @Test
    fun metadataPreservesNonMusicKindSoOfflineWaveCanExcludeIt() {
        val podcast = Track(id = "podcast", title = "Episode", kind = "podcast")
        val meta = OfflineTrackMeta.fromTrack(podcast, "podcast.mp3", "MP3", 1L, 1L)
        val restored = OfflineIndexCodec.decode(OfflineIndexCodec.encode(listOf(meta))).single().toTrack()
        assertEquals("podcast", restored.kind)
        assertEquals(podcast.isNonMusic(), restored.isNonMusic())
    }

    @Test
    fun collectionsWithSameIdsStayScopedToTheirAccounts() {
        val suffix = UUID.randomUUID().toString()
        val firstUid = "first-$suffix"
        val secondUid = "second-$suffix"
        val target = "playlist-$suffix"
        val albumId = "album-$suffix"
        try {
            OfflineCollectionsStore.upsertPlaylist(OfflinePlaylistMeta(target, "First playlist"), firstUid)
            OfflineCollectionsStore.upsertPlaylist(OfflinePlaylistMeta(target, "Second playlist"), secondUid)
            OfflineCollectionsStore.upsertAlbum(OfflineAlbumMeta(albumId, "First album"), firstUid)
            OfflineCollectionsStore.upsertAlbum(OfflineAlbumMeta(albumId, "Second album"), secondUid)
            OfflineCollectionsStore.upsertArtist(OfflineArtistMeta("art-$suffix", "First artist"), firstUid)
            OfflineCollectionsStore.upsertArtist(OfflineArtistMeta("art-$suffix", "Second artist"), secondUid)
            assertEquals("First playlist", OfflineCollectionsStore.load(firstUid).playlists.single().title)
            assertEquals("Second album", OfflineCollectionsStore.load(secondUid).albums.single().title)
            assertEquals("First artist", OfflineCollectionsStore.load(firstUid).artists.single().name)
            assertEquals("Second artist", OfflineCollectionsStore.load(secondUid).artists.single().name)
            OfflineCollectionsStore.clear(firstUid)
            assertEquals(emptyList(), OfflineCollectionsStore.load(firstUid).playlists)
            assertEquals(emptyList(), OfflineCollectionsStore.load(firstUid).albums)
            assertEquals(emptyList(), OfflineCollectionsStore.load(firstUid).artists)
            assertEquals("Second playlist", OfflineCollectionsStore.load(secondUid).playlists.single().title)
            assertEquals("Second album", OfflineCollectionsStore.load(secondUid).albums.single().title)
            assertEquals("Second artist", OfflineCollectionsStore.load(secondUid).artists.single().name)
            OfflineCollectionsStore.removeArtist("art-$suffix", secondUid)
            assertEquals(emptyList(), OfflineCollectionsStore.load(secondUid).artists)
        } finally {
            OfflineCollectionsStore.clear(firstUid)
            OfflineCollectionsStore.clear(secondUid)
        }
    }

    @Test
    fun buildDownloadedArtistsIncludesExplicitlySavedArtistsWithAlbumCountsWhileTracksPending() {
        val savedArtist = OfflineArtistMeta(
            id = "explicit-artist",
            name = "Saved Artist",
            cover = "https://example.test/artist.jpg",
            trackIds = listOf("t1", "t2"),
            studioAlbumIds = listOf("a1", "a2"),
            compilationAlbumIds = listOf("c1"),
            savedAtMs = 42L,
        )
        val pendingOnly = buildDownloadedArtists(
            metas = emptyList(),
            savedArtists = listOf(savedArtist),
            downloadedAlbums = emptyList(),
        ).single()
        assertEquals("explicit-artist", pendingOnly.id)
        assertEquals("Saved Artist", pendingOnly.name)
        assertEquals("https://example.test/artist.jpg", pendingOnly.fallbackCover)
        assertEquals(emptyList(), pendingOnly.trackIds)
        assertEquals(0, pendingOnly.albumCount)
        assertTrue(pendingOnly.isExplicitlySaved)

        val partial = buildDownloadedArtists(
            metas = listOf(OfflineTrackMeta(id = "t1", title = "Track 1", durationMs = 1500L)),
            savedArtists = listOf(savedArtist),
            downloadedAlbums = listOf(OfflineAlbumMeta(id = "a1", title = "Album 1", trackIds = listOf("t1"))),
        ).single()
        assertEquals(listOf("t1"), partial.trackIds)
        assertEquals(1, partial.albumCount)
        assertEquals(1500L, partial.totalDurationMs)
        assertTrue(partial.isExplicitlySaved)
    }
}

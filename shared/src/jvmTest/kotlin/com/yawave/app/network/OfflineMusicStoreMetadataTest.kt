package com.yawave.app.network

import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.yawave.app.network.model.Lyrics
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.SyncLine
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.createYaWaveImageLoader
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID
import javax.imageio.ImageIO
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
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
    }
}

package com.yawave.app.ui.screens

import com.yawave.app.network.JsonParsers
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.formatCutoutUrl
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WaveCutoutAndSwipeTest {

    @Test
    fun trackCutoutUrlsCollectsUpToThreeUniqueArtistCutouts() {
        val track = Track(
            id = "t1",
            title = "Collab",
            cutout = "avatars.yandex.net/track-fallback/%%",
            artistList = listOf(
                Named(id = "a1", name = "One", cutout = "avatars.yandex.net/a1/%%"),
                Named(id = "a2", name = "Two", cutout = "https://avatars.yandex.net/a1/%%"), // duplicate of a1
                Named(id = "a3", name = "Three", cutout = "avatars.yandex.net/a3/%%"),
                Named(id = "a4", name = "Four", cutout = "avatars.yandex.net/a4/%%"),
                Named(id = "a5", name = "Five", cutout = "avatars.yandex.net/a5/%%"),
            ),
        )

        assertEquals(
            listOf(
                "https://avatars.yandex.net/a1/orig",
                "https://avatars.yandex.net/a3/orig",
                "https://avatars.yandex.net/a4/orig",
            ),
            track.cutoutUrls(),
        )
        assertEquals(
            listOf(
                "https://avatars.yandex.net/a1/orig",
                "https://avatars.yandex.net/a3/orig",
            ),
            track.cutoutUrls(maxCount = 2),
        )
    }

    @Test
    fun trackCutoutUrlsFallsBackToTrackCutoutAndHandlesEmptyArtists() {
        val trackFallback = Track(
            id = "t2",
            title = "Solo",
            cutout = "avatars.yandex.net/track/%%",
            artistList = listOf(
                Named(id = "a1", name = "NoCutout", cover = "avatars.yandex.net/square/%%"),
            ),
        )
        assertEquals(
            listOf("https://avatars.yandex.net/track/orig"),
            trackFallback.cutoutUrls(),
        )

        val emptyArtistsNoCutout = Track(id = "t3", title = "Empty")
        assertEquals(emptyList(), emptyArtistsNoCutout.cutoutUrls())
        assertNull(emptyArtistsNoCutout.cutoutUrl())

        val emptyArtistsWithTrackCutout = Track(
            id = "t4",
            title = "TrackOnly",
            cutout = "avatars.yandex.net/only/%%",
        )
        assertEquals(
            listOf("https://avatars.yandex.net/only/orig"),
            emptyArtistsWithTrackCutout.cutoutUrls(),
        )
    }

    @Test
    fun parseArtistExtractsCutoutCoverUri() {
        val payload = Json.parseToJsonElement(
            """
            {
              "id": 42,
              "name": "Test Artist",
              "cover": { "uri": "avatars.yandex.net/cover/%%" },
              "cutoutCover": { "uri": "avatars.yandex.net/cutout/%%" }
            }
            """.trimIndent(),
        )
        val artist = assertNotNull(JsonParsers.parseArtist(payload))
        assertEquals("42", artist.id)
        assertEquals("avatars.yandex.net/cutout/%%", artist.cutout)
        assertEquals("https://avatars.yandex.net/cutout/orig", artist.cutoutUrl())
    }

    @Test
    fun resolveWaveArtistCutoutUrlsMergesInlineAndResolvedBriefCutoutsWithoutSquareCoverFallback() {
        val track = Track(
            id = "t5",
            title = "Trio",
            artistList = listOf(
                Named(id = "a1", name = "Inline", cutout = "avatars.yandex.net/a1/%%"),
                Named(id = "a2", name = "BriefOnly", cover = "avatars.yandex.net/a2-square/%%"),
                Named(id = "a3", name = "NoCutout", cover = "avatars.yandex.net/a3-square/%%"),
            ),
        )
        val urls = resolveWaveArtistCutoutUrls(
            track = track,
            resolvedByArtistId = mapOf(
                "a2" to formatCutoutUrl("avatars.yandex.net/a2-cutout/%%"),
                "a3" to null,
            ),
        )
        assertEquals(
            listOf(
                "https://avatars.yandex.net/a1/orig",
                "https://avatars.yandex.net/a2-cutout/orig",
            ),
            urls,
        )
    }

    @Test
    fun computeWaveSilhouetteSlotsReturnsExpectedLayoutsForOneTwoAndThreeArtists() {
        assertEquals(emptyList(), computeWaveSilhouetteSlots(0))

        val single = computeWaveSilhouetteSlots(1)
        assertEquals(1, single.size)
        assertEquals(0f, single[0].offsetXFraction)
        assertEquals(1.0f, single[0].scale)
        assertEquals(1.0f, single[0].alpha)

        val duo = computeWaveSilhouetteSlots(2)
        assertEquals(2, duo.size)
        assertEquals(-0.20f, duo[0].offsetXFraction)
        assertEquals(0.20f, duo[1].offsetXFraction)
        assertEquals(0.02f, duo[0].offsetYFraction)
        assertEquals(0.02f, duo[1].offsetYFraction)
        assertEquals(0.88f, duo[0].scale)
        assertEquals(duo[0].scale, duo[1].scale)
        assertEquals(1.0f, duo[0].alpha)
        assertEquals(1.0f, duo[1].alpha)

        val trio = computeWaveSilhouetteSlots(3)
        assertEquals(3, trio.size)
        // Center primary artist is in front
        assertEquals(0f, trio[0].offsetXFraction)
        assertEquals(1.0f, trio[0].alpha)
        assertTrue(trio[0].zIndex > trio[1].zIndex)
        assertTrue(trio[0].zIndex > trio[2].zIndex)
        assertTrue(trio[0].scale > trio[1].scale)
        // Flanking artists are symmetric
        assertEquals(-0.28f, trio[1].offsetXFraction)
        assertEquals(0.28f, trio[2].offsetXFraction)
        assertEquals(0.05f, trio[1].offsetYFraction)
        assertEquals(trio[1].offsetYFraction, trio[2].offsetYFraction)
        assertTrue(trio[1].offsetYFraction > trio[0].offsetYFraction)
        assertEquals(0.78f, trio[1].scale)
        assertEquals(0.78f, trio[2].scale)
        assertEquals(0.94f, trio[1].alpha)
        assertEquals(0.94f, trio[2].alpha)

        // Clamped to max 3
        assertEquals(trio, computeWaveSilhouetteSlots(5))
    }

    @Test
    fun evaluateWaveSwipeSlotTransformHandlesRestLeftRightAndClamping() {
        val pageWidth = 400f

        // At rest (offset = 0)
        val restCur = evaluateWaveSwipeSlotTransform(0, 0f, pageWidth)
        assertTrue(restCur.visible)
        assertEquals(0f, restCur.translationXPx)
        assertEquals(1f, restCur.scale, 1e-4f)
        assertEquals(1f, restCur.alpha, 1e-4f)

        val restNext = evaluateWaveSwipeSlotTransform(+1, 0f, pageWidth)
        assertFalse(restNext.visible)
        assertEquals(pageWidth, restNext.translationXPx)
        assertEquals(0.94f, restNext.scale, 1e-4f)
        assertEquals(0.50f, restNext.alpha, 1e-4f)

        val restPrev = evaluateWaveSwipeSlotTransform(-1, 0f, pageWidth)
        assertFalse(restPrev.visible)
        assertEquals(-pageWidth, restPrev.translationXPx)
        assertEquals(0.94f, restPrev.scale, 1e-4f)
        assertEquals(0.50f, restPrev.alpha, 1e-4f)

        // Swiping left halfway (-200px) reveals next wave UI slot (+1)
        val halfLeftCur = evaluateWaveSwipeSlotTransform(0, -200f, pageWidth)
        assertTrue(halfLeftCur.visible)
        assertEquals(-200f, halfLeftCur.translationXPx)
        assertEquals(0.97f, halfLeftCur.scale, 1e-4f)
        assertEquals(0.84f, halfLeftCur.alpha, 1e-4f)

        val halfLeftNext = evaluateWaveSwipeSlotTransform(+1, -200f, pageWidth)
        assertTrue(halfLeftNext.visible)
        assertEquals(200f, halfLeftNext.translationXPx)
        assertEquals(0.97f, halfLeftNext.scale, 1e-4f)
        assertEquals(0.75f, halfLeftNext.alpha, 1e-4f)

        val halfLeftPrev = evaluateWaveSwipeSlotTransform(-1, -200f, pageWidth)
        assertFalse(halfLeftPrev.visible)

        // Swiping right halfway (+200px) reveals prev wave UI slot (-1)
        val halfRightPrev = evaluateWaveSwipeSlotTransform(-1, 200f, pageWidth)
        assertTrue(halfRightPrev.visible)
        assertEquals(-200f, halfRightPrev.translationXPx)
        assertEquals(0.97f, halfRightPrev.scale, 1e-4f)
        assertEquals(0.75f, halfRightPrev.alpha, 1e-4f)

        val halfRightNext = evaluateWaveSwipeSlotTransform(+1, 200f, pageWidth)
        assertFalse(halfRightNext.visible)

        // Over-drag beyond page width clamps scale/alpha safely and guards zero pageWidth
        val overDrag = evaluateWaveSwipeSlotTransform(+1, -900f, pageWidth)
        assertTrue(overDrag.visible)
        assertEquals(1f, overDrag.scale, 1e-4f)
        assertEquals(1f, overDrag.alpha, 1e-4f)

        val zeroWidth = evaluateWaveSwipeSlotTransform(0, 50f, 0f)
        assertTrue(zeroWidth.visible)
        assertEquals(0.94f, zeroWidth.scale, 1e-4f)
        assertEquals(0.68f, zeroWidth.alpha, 1e-4f)
    }
}

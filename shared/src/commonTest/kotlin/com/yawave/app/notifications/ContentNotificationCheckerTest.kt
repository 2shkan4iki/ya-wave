package com.yawave.app.notifications

import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.BlockDef
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.LCard
import com.yawave.app.network.model.Skeleton
import com.yawave.app.network.model.Track
import com.yawave.app.ui.state.PersistedSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeNotificationDataSource : ContentNotificationDataSource {
    var releases: List<Card> = emptyList()
    var artists: List<Artist> = emptyList()
    var concerts: Skeleton = Skeleton()
    var episodes: List<Track> = emptyList()
    var likedShows: List<Card> = emptyList()
    var home: Skeleton = Skeleton()
    var blocks: Map<String, LBlock> = emptyMap()

    override suspend fun newReleases(): Result<List<Card>> = Result.success(releases)
    override suspend fun likedArtists(uid: String): Result<List<Artist>> = Result.success(artists)
    override suspend fun concertsSkeleton(): Result<Skeleton> = Result.success(concerts)
    override suspend fun newEpisodes(): Result<Pair<String, List<Track>>> = Result.success("New episodes" to episodes)
    override suspend fun likedNonMusic(uid: String): Result<List<Card>> = Result.success(likedShows)
    override suspend fun homeSkeleton(): Result<Skeleton> = Result.success(home)
    override suspend fun landingBlock(kind: String, uri: String): Result<LBlock> =
        Result.success(blocks[uri] ?: LBlock())
}

class ContentNotificationCheckerTest {

    @Test
    fun firstRunSeedsBaselineWithoutSpam() = runTest {
        val source = FakeNotificationDataSource().apply {
            releases = listOf(
                Card(title = "Album A", subtitle = "Artist One", target = "album:101"),
            )
            artists = listOf(Artist(id = "1", name = "Artist One"))
            concerts = Skeleton(
                head = listOf(BlockDef(id = "personal_concerts", kind = "CONCERTS", title = "Concerts", desc = "")),
                inline = mapOf(
                    "personal_concerts" to LBlock(
                        cards = listOf(LCard(title = "Artist One Live", subtitle = "Moscow", target = "concert:501")),
                    ),
                ),
            )
            episodes = listOf(
                Track(id = "ep1", albumId = "pod1", title = "Episode 1", albumTitle = "Tech Podcast"),
            )
            likedShows = listOf(Card(title = "Tech Podcast", target = "album:pod1"))
        }
        val store = InMemoryNotificationSeenStore()
        val delivered = mutableListOf<LocalNotificationPayload>()
        val checker = ContentNotificationChecker(
            dataSource = source,
            seenStore = store,
            deliver = { delivered.add(it); true },
            nowMs = { 1_000L },
        )

        val settings = PersistedSettings(
            notificationsEnabled = true,
            notifyNewReleases = true,
            notifyReleasesFavoriteArtistsOnly = true,
            notifyConcerts = true,
            notifyPodcasts = true,
            notifyRecommendations = false,
            lang = "en",
        )

        val firstResult = checker.check(uid = "42", settings = settings)
        assertTrue(firstResult.seededBaseline)
        assertEquals(0, firstResult.deliveredCount)
        assertTrue(delivered.isEmpty())

        val persisted = store.load("42")
        assertTrue(persisted.initialized)
        assertEquals(listOf("101"), persisted.seenReleaseIds)
        assertEquals(listOf("concert:501"), persisted.seenConcertIds)
        assertEquals(listOf("ep1"), persisted.seenEpisodeIds)
    }

    @Test
    fun secondRunDetectsNewItemsAcrossAllEnabledCategories() = runTest {
        val source = FakeNotificationDataSource().apply {
            releases = listOf(
                Card(title = "Old Album", subtitle = "Artist One", target = "album:101"),
            )
            artists = listOf(Artist(id = "1", name = "Artist One"))
            concerts = Skeleton(
                head = listOf(BlockDef(id = "c1", kind = "CONCERTS", title = "Concerts", desc = "")),
                inline = mapOf("c1" to LBlock(cards = listOf(LCard(title = "Old Gig", target = "concert:1")))),
            )
            episodes = listOf(Track(id = "ep1", albumId = "pod1", title = "Ep 1", albumTitle = "Show A"))
            likedShows = listOf(Card(title = "Show A", target = "album:pod1"))
            home = Skeleton(
                head = listOf(BlockDef(id = "personal_playlists", kind = "PERSONAL_PLAYLISTS", title = "For you", desc = "")),
                inline = mapOf("personal_playlists" to LBlock(cards = listOf(LCard(title = "Daily Mix", target = "playlist:42:1")))),
            )
        }
        val store = InMemoryNotificationSeenStore()
        val delivered = mutableListOf<LocalNotificationPayload>()
        var clock = 1_000L
        val checker = ContentNotificationChecker(
            dataSource = source,
            seenStore = store,
            deliver = { delivered.add(it); true },
            nowMs = { clock },
        )
        val settings = PersistedSettings(
            notificationsEnabled = true,
            notifyNewReleases = true,
            notifyReleasesFavoriteArtistsOnly = true,
            notifyConcerts = true,
            notifyPodcasts = true,
            notifyRecommendations = true,
            lang = "en",
        )

        // Seed baseline
        checker.check(uid = "42", settings = settings)
        assertTrue(delivered.isEmpty())

        // Add new release + new concert + new podcast (3 items -> all 3 delivered)
        clock = 2_000L
        source.releases = source.releases + Card(title = "Fresh Single", subtitle = "Artist One", target = "album:102")
        source.concerts = Skeleton(
            head = listOf(BlockDef(id = "c1", kind = "CONCERTS", title = "Concerts", desc = "")),
            inline = mapOf(
                "c1" to LBlock(
                    cards = listOf(
                        LCard(title = "Old Gig", target = "concert:1"),
                        LCard(title = "New Stadium Tour", subtitle = "SPb", target = "concert:2"),
                    ),
                ),
            ),
        )
        source.episodes = source.episodes + Track(id = "ep2", albumId = "pod1", title = "Ep 2", albumTitle = "Show A")

        val secondResult = checker.check(uid = "42", settings = settings)
        assertFalse(secondResult.seededBaseline)
        assertEquals(3, secondResult.newItemCount)
        assertEquals(3, secondResult.deliveredCount)
        assertEquals(3, delivered.size)
        assertEquals("yandexmusic://album/102", delivered[0].deepLinkUrl)
        assertEquals("yandexmusic://concerts", delivered[1].deepLinkUrl)
        assertEquals("yandexmusic://album/pod1", delivered[2].deepLinkUrl)
    }

    @Test
    fun favoriteArtistsOnlyFiltersNonFavoriteReleases() = runTest {
        val source = FakeNotificationDataSource().apply {
            artists = listOf(Artist(id = "1", name = "Daft Punk"))
            releases = emptyList()
        }
        val store = InMemoryNotificationSeenStore()
        store.save("42", NotificationSeenState(initialized = true, releasesInitialized = true))
        val delivered = mutableListOf<LocalNotificationPayload>()
        val checker = ContentNotificationChecker(
            dataSource = source,
            seenStore = store,
            deliver = { delivered.add(it); true },
            nowMs = { 5_000L },
        )

        source.releases = listOf(
            Card(title = "Random Album", subtitle = "Unknown Artist", target = "album:201"),
            Card(title = "Discovery Remastered", subtitle = "Daft Punk, Pharrell", target = "album:202"),
        )

        val result = checker.check(
            uid = "42",
            settings = PersistedSettings(
                notificationsEnabled = true,
                notifyNewReleases = true,
                notifyReleasesFavoriteArtistsOnly = true,
                notifyConcerts = false,
                notifyPodcasts = false,
                notifyRecommendations = false,
            ),
        )
        assertEquals(1, result.newItemCount)
        assertEquals(1, delivered.size)
        assertTrue(delivered.single().body.contains("Discovery Remastered"))
    }

    @Test
    fun perCheckCapLimitsDeliveryToThreeWithSummary() = runTest {
        val source = FakeNotificationDataSource().apply {
            releases = (1..5).map { idx ->
                Card(title = "Album $idx", subtitle = "Artist $idx", target = "album:$idx")
            }
        }
        val store = InMemoryNotificationSeenStore()
        store.save(
            "42",
            NotificationSeenState(
                initialized = true,
                releasesInitialized = true,
                releasesAllInitialized = true,
            ),
        )
        val delivered = mutableListOf<LocalNotificationPayload>()
        val checker = ContentNotificationChecker(
            dataSource = source,
            seenStore = store,
            deliver = { delivered.add(it); true },
            nowMs = { 9_000L },
        )

        val result = checker.check(
            uid = "42",
            settings = PersistedSettings(
                notificationsEnabled = true,
                notifyNewReleases = true,
                notifyReleasesFavoriteArtistsOnly = false,
                notifyConcerts = false,
                notifyPodcasts = false,
                notifyRecommendations = false,
                lang = "ru",
            ),
        )
        assertEquals(5, result.newItemCount)
        assertEquals(3, result.deliveredCount)
        assertEquals(3, delivered.size)
        assertTrue(delivered.last().body.contains("3"))
        // All 5 IDs must be marked seen so they won't re-notify next run
        assertEquals(5, store.load("42").seenReleaseIds.size)
    }

    @Test
    fun skipsWhenOfflineOrDisabledOrCategoryOff() = runTest {
        val source = FakeNotificationDataSource().apply {
            releases = listOf(Card(title = "A", subtitle = "B", target = "album:1"))
        }
        val store = InMemoryNotificationSeenStore()
        store.save("42", NotificationSeenState(initialized = true))
        val delivered = mutableListOf<LocalNotificationPayload>()
        val checker = ContentNotificationChecker(
            dataSource = source,
            seenStore = store,
            deliver = { delivered.add(it); true },
            nowMs = { 10_000L },
        )

        val offlineRes = checker.check(
            uid = "42",
            settings = PersistedSettings(notificationsEnabled = true, notifyNewReleases = true),
            isOffline = true,
        )
        assertEquals("offline", offlineRes.skippedReason)
        assertTrue(delivered.isEmpty())

        val disabledRes = checker.check(
            uid = "42",
            settings = PersistedSettings(notificationsEnabled = false, notifyNewReleases = true),
        )
        assertEquals("disabled", disabledRes.skippedReason)

        val noCatRes = checker.check(
            uid = "42",
            settings = PersistedSettings(
                notificationsEnabled = true,
                notifyNewReleases = false,
                notifyConcerts = false,
                notifyPodcasts = false,
                notifyRecommendations = false,
            ),
        )
        assertEquals("no-categories", noCatRes.skippedReason)
        assertTrue(delivered.isEmpty())
    }

    @Test
    fun seenStateSerializationAndBoundLimit() {
        val largeList = (1..650).map { "id-$it" }
        val original = NotificationSeenState(
            initialized = true,
            lastCheckEpochMs = 123_456L,
            seenReleaseIds = largeList,
            seenConcertIds = listOf("c1", "c1", "c2"),
        )
        val encoded = NotificationSeenState.encode(original)
        val decoded = NotificationSeenState.decodeOrDefault(encoded)
        assertTrue(decoded.initialized)
        assertEquals(123_456L, decoded.lastCheckEpochMs)
        assertEquals(NotificationSeenState.MAX_SEEN_IDS_PER_CATEGORY, decoded.seenReleaseIds.size)
        assertEquals("id-650", decoded.seenReleaseIds.last())
        assertEquals(listOf("c1", "c2"), decoded.seenConcertIds)
        assertEquals(NotificationSeenState(), NotificationSeenState.decodeOrDefault("{invalid"))
    }

    @Test
    fun enablingCategoryLaterSeedsSilentlyBeforeDeliveringNewItems() = runTest {
        val source = FakeNotificationDataSource().apply {
            releases = listOf(Card(title = "Album A", subtitle = "Artist One", target = "album:101"))
            artists = listOf(Artist(id = "1", name = "Artist One"))
            home = Skeleton(
                head = listOf(BlockDef(id = "personal_playlists", kind = "PERSONAL_PLAYLISTS", title = "For you", desc = "")),
                inline = mapOf(
                    "personal_playlists" to LBlock(
                        cards = listOf(
                            LCard(title = "Daily Mix", subtitle = "Mix", target = "playlist:42:1"),
                            LCard(title = "Deja Vu", subtitle = "Mix", target = "playlist:42:2"),
                        ),
                    ),
                ),
            )
        }
        val store = InMemoryNotificationSeenStore()
        val delivered = mutableListOf<LocalNotificationPayload>()
        var clock = 1_000L
        val checker = ContentNotificationChecker(
            dataSource = source,
            seenStore = store,
            deliver = { delivered.add(it); true },
            nowMs = { clock },
        )

        // Initial check with notifyRecommendations = false
        val initialSettings = PersistedSettings(
            notificationsEnabled = true,
            notifyNewReleases = true,
            notifyReleasesFavoriteArtistsOnly = true,
            notifyConcerts = false,
            notifyPodcasts = false,
            notifyRecommendations = false,
            lang = "en",
        )
        val first = checker.check(uid = "42", settings = initialSettings)
        assertTrue(first.seededBaseline)
        assertTrue(delivered.isEmpty())
        assertTrue(store.load("42").releasesInitialized)
        assertFalse(store.load("42").recommendationsInitialized)

        // Enable recommendations later -> must seed silently without spamming existing mixes
        clock = 2_000L
        val withRecs = initialSettings.copy(notifyRecommendations = true)
        val second = checker.check(uid = "42", settings = withRecs)
        assertTrue(second.seededBaseline)
        assertEquals(0, second.deliveredCount)
        assertTrue(delivered.isEmpty())
        assertTrue(store.load("42").recommendationsInitialized)
        assertEquals(listOf("playlist:42:1", "playlist:42:2"), store.load("42").seenRecommendationIds)

        // Subsequent check with a new recommendation -> must deliver it
        clock = 3_000L
        source.home = Skeleton(
            head = listOf(BlockDef(id = "personal_playlists", kind = "PERSONAL_PLAYLISTS", title = "For you", desc = "")),
            inline = mapOf(
                "personal_playlists" to LBlock(
                    cards = listOf(
                        LCard(title = "Daily Mix", subtitle = "Mix", target = "playlist:42:1"),
                        LCard(title = "Deja Vu", subtitle = "Mix", target = "playlist:42:2"),
                        LCard(title = "Premiere", subtitle = "Fresh picks", target = "playlist:42:3"),
                    ),
                ),
            ),
        )
        val third = checker.check(uid = "42", settings = withRecs)
        assertFalse(third.seededBaseline)
        assertEquals(1, third.newItemCount)
        assertEquals(1, third.deliveredCount)
        assertEquals(1, delivered.size)
        assertEquals(NotificationCategory.Recommendations, delivered.single().category)
        assertTrue(delivered.single().body.contains("Premiere"))
    }

    @Test
    fun defaultCheckIntervalIsSixHours() {
        assertEquals(360, DEFAULT_NOTIFICATION_CHECK_INTERVAL_MINUTES)
        assertEquals(360, normalizeNotificationCheckIntervalMinutes(999))
        assertEquals(60, normalizeNotificationCheckIntervalMinutes(60))
    }
}

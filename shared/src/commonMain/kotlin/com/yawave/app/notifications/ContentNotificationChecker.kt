package com.yawave.app.notifications

import com.yawave.app.auth.TokenStorage
import com.yawave.app.auth.createTokenStorage
import com.yawave.app.auth.currentEpochMillis
import com.yawave.app.auth.currentEpochSeconds
import com.yawave.app.network.HttpClientFactory
import com.yawave.app.network.YaMusicApi
import com.yawave.app.network.landingBlock
import com.yawave.app.network.landingSkeleton
import com.yawave.app.network.likedArtists
import com.yawave.app.network.likedNonMusic
import com.yawave.app.network.model.Artist
import com.yawave.app.network.model.Card
import com.yawave.app.network.model.LBlock
import com.yawave.app.network.model.LCard
import com.yawave.app.network.model.Skeleton
import com.yawave.app.network.model.Track
import com.yawave.app.network.newEpisodes
import com.yawave.app.network.newReleases
import com.yawave.app.ui.i18n.stringsForLang
import com.yawave.app.ui.state.AppSettingsStorage
import com.yawave.app.ui.state.Bypass451Mode
import com.yawave.app.ui.state.PersistedSettings
import com.yawave.app.ui.state.createAppSettingsStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface ContentNotificationDataSource {
    suspend fun newReleases(): Result<List<Card>>
    suspend fun likedArtists(uid: String): Result<List<Artist>>
    suspend fun concertsSkeleton(): Result<Skeleton>
    suspend fun newEpisodes(): Result<Pair<String, List<Track>>>
    suspend fun likedNonMusic(uid: String): Result<List<Card>>
    suspend fun homeSkeleton(): Result<Skeleton>
    suspend fun landingBlock(kind: String, uri: String): Result<LBlock>
}

class YaMusicNotificationDataSource(
    private val api: YaMusicApi,
) : ContentNotificationDataSource {
    override suspend fun newReleases(): Result<List<Card>> = api.newReleases()
    override suspend fun likedArtists(uid: String): Result<List<Artist>> = api.likedArtists(uid)
    override suspend fun concertsSkeleton(): Result<Skeleton> = api.landingSkeleton("concerts")
    override suspend fun newEpisodes(): Result<Pair<String, List<Track>>> = api.newEpisodes()
    override suspend fun likedNonMusic(uid: String): Result<List<Card>> = api.likedNonMusic(uid)
    override suspend fun homeSkeleton(): Result<Skeleton> = api.landingSkeleton("home")
    override suspend fun landingBlock(kind: String, uri: String): Result<LBlock> = api.landingBlock(kind, uri)
}

class ContentNotificationChecker(
    private val dataSource: ContentNotificationDataSource,
    private val seenStore: NotificationSeenStore,
    private val deliver: (LocalNotificationPayload) -> Boolean = PlatformLocalNotifications::show,
    private val nowMs: () -> Long = ::currentEpochMillis,
) {
    suspend fun check(
        uid: String,
        settings: PersistedSettings,
        isOffline: Boolean = false,
    ): NotificationCheckResult {
        val now = nowMs()
        val normalized = settings.normalized()
        if (uid.isBlank()) {
            return NotificationCheckResult(checkedAtMs = now, skippedReason = "no-account")
        }
        if (!normalized.notificationsEnabled) {
            return NotificationCheckResult(checkedAtMs = now, skippedReason = "disabled")
        }
        if (!normalized.hasAnyNotificationCategoryEnabled()) {
            return NotificationCheckResult(checkedAtMs = now, skippedReason = "no-categories")
        }
        if (isOffline || normalized.offlineMode) {
            return NotificationCheckResult(checkedAtMs = now, skippedReason = "offline")
        }

        val strings = stringsForLang(normalized.lang)
        val previous = seenStore.load(uid)
        val isLegacyInitialized = previous.initialized &&
            !previous.releasesInitialized &&
            !previous.releasesAllInitialized &&
            !previous.concertsInitialized &&
            !previous.podcastsInitialized &&
            !previous.recommendationsInitialized
        val wasReleasesInitialized = previous.releasesInitialized ||
            (isLegacyInitialized && previous.seenReleaseIds.isNotEmpty())
        val wasReleasesAllInitialized = previous.releasesAllInitialized
        val wasConcertsInitialized = previous.concertsInitialized ||
            (isLegacyInitialized && previous.seenConcertIds.isNotEmpty())
        val wasPodcastsInitialized = previous.podcastsInitialized ||
            (isLegacyInitialized && previous.seenEpisodeIds.isNotEmpty())
        val wasRecommendationsInitialized = previous.recommendationsInitialized ||
            (isLegacyInitialized && previous.seenRecommendationIds.isNotEmpty())

        var nextReleasesInitialized = wasReleasesInitialized
        var nextReleasesAllInitialized = wasReleasesAllInitialized
        var nextConcertsInitialized = wasConcertsInitialized
        var nextPodcastsInitialized = wasPodcastsInitialized
        var nextRecommendationsInitialized = wasRecommendationsInitialized
        var seededAnyCategory = false

        val seenReleases = previous.seenReleaseIds.toMutableSet()
        val seenConcerts = previous.seenConcertIds.toMutableSet()
        val seenEpisodes = previous.seenEpisodeIds.toMutableSet()
        val seenRecommendations = previous.seenRecommendationIds.toMutableSet()

        val discoveredReleaseIds = mutableListOf<String>()
        val discoveredConcertIds = mutableListOf<String>()
        val discoveredEpisodeIds = mutableListOf<String>()
        val discoveredRecommendationIds = mutableListOf<String>()
        val newPayloads = mutableListOf<LocalNotificationPayload>()

        // 1. New releases
        if (normalized.notifyNewReleases) {
            val releasesResult = dataSource.newReleases()
            val releases = releasesResult.getOrNull()
            val likedResult = if (releases != null && normalized.notifyReleasesFavoriteArtistsOnly) {
                dataSource.likedArtists(uid)
            } else {
                null
            }
            val fetchSucceeded = releases != null &&
                (!normalized.notifyReleasesFavoriteArtistsOnly || likedResult?.isSuccess == true)
            if (fetchSucceeded) {
                val canEmitReleases = if (normalized.notifyReleasesFavoriteArtistsOnly) {
                    wasReleasesInitialized
                } else {
                    wasReleasesInitialized && wasReleasesAllInitialized
                }
                val filteredReleases = if (normalized.notifyReleasesFavoriteArtistsOnly) {
                    val liked = likedResult?.getOrNull().orEmpty()
                    val likedNames = liked.mapNotNull { it.name.trim().lowercase().takeIf { n -> n.isNotEmpty() } }.toSet()
                    if (likedNames.isEmpty()) {
                        emptyList()
                    } else {
                        releases.filter { card -> matchesFavoriteArtist(card.subtitle, likedNames) }
                    }
                } else {
                    releases
                }
                for (card in filteredReleases) {
                    val releaseId = extractReleaseId(card) ?: continue
                    discoveredReleaseIds.add(releaseId)
                    if (canEmitReleases && releaseId !in seenReleases) {
                        val body = listOf(card.subtitle.trim(), card.title.trim())
                            .filter { it.isNotEmpty() }
                            .joinToString(" — ")
                            .ifBlank { card.title }
                        val albumId = card.target.removePrefix("album:").takeIf {
                            card.target.startsWith("album:") && it.isNotBlank()
                        }
                        val deepLink = if (albumId != null) "yandexmusic://album/$albumId" else "yandexmusic://new-releases"
                        newPayloads.add(
                            LocalNotificationPayload(
                                id = "yawave-release-$releaseId",
                                category = NotificationCategory.NewReleases,
                                title = strings.notifTitleNewRelease,
                                body = body,
                                deepLinkUrl = deepLink,
                            ),
                        )
                    }
                }
                nextReleasesInitialized = true
                if (!normalized.notifyReleasesFavoriteArtistsOnly) {
                    nextReleasesAllInitialized = true
                }
                if (!canEmitReleases) {
                    seededAnyCategory = true
                }
            }
        }

        // 2. Concerts
        if (normalized.notifyConcerts) {
            val skeleton = dataSource.concertsSkeleton().getOrNull()
            if (skeleton != null) {
                val canEmitConcerts = wasConcertsInitialized
                val concertCards = collectConcertCards(skeleton)
                for (card in concertCards) {
                    val concertId = extractLCardId(card) ?: continue
                    discoveredConcertIds.add(concertId)
                    if (canEmitConcerts && concertId !in seenConcerts) {
                        val body = listOf(card.title.trim(), card.subtitle.trim(), card.sub2.trim())
                            .filter { it.isNotEmpty() }
                            .joinToString(" · ")
                            .ifBlank { card.title }
                        newPayloads.add(
                            LocalNotificationPayload(
                                id = "yawave-concert-$concertId",
                                category = NotificationCategory.Concerts,
                                title = strings.notifTitleConcert,
                                body = body,
                                deepLinkUrl = "yandexmusic://concerts",
                            ),
                        )
                    }
                }
                nextConcertsInitialized = true
                if (!canEmitConcerts) {
                    seededAnyCategory = true
                }
            }
        }

        // 3. Podcasts & audiobooks
        if (normalized.notifyPodcasts) {
            val episodesResult = dataSource.newEpisodes()
            val episodes = episodesResult.getOrNull()?.second
            if (episodes != null) {
                val canEmitPodcasts = wasPodcastsInitialized
                val likedNonMusic = dataSource.likedNonMusic(uid).getOrNull().orEmpty()
                val filteredEpisodes = if (likedNonMusic.isNotEmpty()) {
                    val likedAlbumIds = likedNonMusic.mapNotNull { card ->
                        card.target.removePrefix("album:").takeIf {
                            card.target.startsWith("album:") && it.isNotBlank()
                        }
                    }.toSet()
                    val likedTitles = likedNonMusic.mapNotNull { it.title.trim().lowercase().takeIf { t -> t.isNotEmpty() } }.toSet()
                    episodes.filter { ep ->
                        (ep.albumId != null && ep.albumId in likedAlbumIds) ||
                            (ep.albumTitle.isNotBlank() && ep.albumTitle.trim().lowercase() in likedTitles)
                    }
                } else {
                    episodes
                }
                for (episode in filteredEpisodes) {
                    val epId = episode.id.trim().takeIf { it.isNotEmpty() } ?: continue
                    discoveredEpisodeIds.add(epId)
                    if (canEmitPodcasts && epId !in seenEpisodes) {
                        val showName = episode.albumTitle.ifBlank { episode.artists }.trim()
                        val body = listOf(showName, episode.title.trim())
                            .filter { it.isNotEmpty() }
                            .joinToString(" — ")
                            .ifBlank { episode.title }
                        val deepLink = episode.albumId?.takeIf { it.isNotBlank() }?.let {
                            "yandexmusic://album/$it"
                        } ?: "yandexmusic://non-music"
                        newPayloads.add(
                            LocalNotificationPayload(
                                id = "yawave-episode-$epId",
                                category = NotificationCategory.Podcasts,
                                title = strings.notifTitlePodcast,
                                body = body,
                                deepLinkUrl = deepLink,
                            ),
                        )
                    }
                }
                nextPodcastsInitialized = true
                if (!canEmitPodcasts) {
                    seededAnyCategory = true
                }
            }
        }

        // 4. Recommendations & mixes
        if (normalized.notifyRecommendations) {
            val skeleton = dataSource.homeSkeleton().getOrNull()
            if (skeleton != null) {
                val canEmitRecommendations = wasRecommendationsInitialized
                val recCards = collectRecommendationCards(skeleton)
                for (card in recCards) {
                    val recId = extractLCardId(card) ?: continue
                    discoveredRecommendationIds.add(recId)
                    if (canEmitRecommendations && recId !in seenRecommendations) {
                        val body = listOf(card.title.trim(), card.subtitle.trim())
                            .filter { it.isNotEmpty() }
                            .joinToString(" — ")
                            .ifBlank { card.title }
                        newPayloads.add(
                            LocalNotificationPayload(
                                id = "yawave-rec-$recId",
                                category = NotificationCategory.Recommendations,
                                title = strings.notifTitleRecommendation,
                                body = body,
                                deepLinkUrl = targetToDeepLink(card.target, fallback = "yandexmusic://trends"),
                            ),
                        )
                    }
                }
                nextRecommendationsInitialized = true
                if (!canEmitRecommendations) {
                    seededAnyCategory = true
                }
            }
        }

        val updatedState = NotificationSeenState(
            initialized = true,
            releasesInitialized = nextReleasesInitialized,
            releasesAllInitialized = nextReleasesAllInitialized,
            concertsInitialized = nextConcertsInitialized,
            podcastsInitialized = nextPodcastsInitialized,
            recommendationsInitialized = nextRecommendationsInitialized,
            lastCheckEpochMs = now,
            seenReleaseIds = (previous.seenReleaseIds + discoveredReleaseIds).distinct(),
            seenConcertIds = (previous.seenConcertIds + discoveredConcertIds).distinct(),
            seenEpisodeIds = (previous.seenEpisodeIds + discoveredEpisodeIds).distinct(),
            seenRecommendationIds = (previous.seenRecommendationIds + discoveredRecommendationIds).distinct(),
        ).bounded()
        seenStore.save(uid, updatedState)

        if (!previous.initialized) {
            return NotificationCheckResult(
                checkedAtMs = now,
                deliveredCount = 0,
                newItemCount = 0,
                seededBaseline = true,
            )
        }

        if (newPayloads.isEmpty()) {
            return NotificationCheckResult(
                checkedAtMs = now,
                deliveredCount = 0,
                newItemCount = 0,
                seededBaseline = seededAnyCategory,
            )
        }

        val toDeliver = if (newPayloads.size <= MAX_DELIVERED_PER_CHECK) {
            newPayloads
        } else {
            val remaining = newPayloads.size - (MAX_DELIVERED_PER_CHECK - 1)
            val summary = LocalNotificationPayload(
                id = "yawave-summary-$now",
                category = newPayloads[MAX_DELIVERED_PER_CHECK - 1].category,
                title = strings.notifTitleSummary,
                body = strings.notifMoreItemsBody(remaining),
                deepLinkUrl = "yandexmusic://new-releases",
            )
            newPayloads.take(MAX_DELIVERED_PER_CHECK - 1) + summary
        }

        var deliveredCount = 0
        for (payload in toDeliver) {
            if (runCatching { deliver(payload) }.getOrDefault(false)) {
                deliveredCount++
            }
        }

        return NotificationCheckResult(
            checkedAtMs = now,
            deliveredCount = deliveredCount,
            newItemCount = newPayloads.size,
            seededBaseline = false,
        )
    }

    private suspend fun collectConcertCards(skeleton: Skeleton): List<LCard> {
        val allDefs = skeleton.head + skeleton.tabs.flatMap { it.blocks }
        val orderedDefs = allDefs.sortedByDescending { def ->
            val key = "${def.id} ${def.kind} ${def.title}".lowercase()
            when {
                "personal" in key || "your" in key || "любим" in key -> 2
                "concert" in key -> 1
                else -> 0
            }
        }
        val out = mutableListOf<LCard>()
        val inlineMatchedIds = mutableSetOf<String>()
        for (def in orderedDefs) {
            val inlineBlock = skeleton.inline[def.id]
            if (inlineBlock != null && inlineBlock.cards.isNotEmpty()) {
                out.addAll(inlineBlock.cards)
                inlineMatchedIds.add(def.id)
            }
        }
        if (out.isEmpty()) {
            for ((_, block) in skeleton.inline) {
                out.addAll(block.cards)
            }
        }
        if (out.isEmpty()) {
            val remoteDefs = orderedDefs.filter { !it.uri.isNullOrBlank() && it.id !in inlineMatchedIds }.take(2)
            for (def in remoteDefs) {
                val uri = def.uri ?: continue
                val block = dataSource.landingBlock(def.kind, uri).getOrNull() ?: continue
                out.addAll(block.cards)
            }
        }
        return out.distinctBy { extractLCardId(it) }.take(MAX_ITEMS_PER_CATEGORY_SCAN)
    }

    private suspend fun collectRecommendationCards(skeleton: Skeleton): List<LCard> {
        val allDefs = skeleton.head + skeleton.tabs.flatMap { it.blocks }
        val candidateDefs = allDefs.filter { def ->
            val key = "${def.id} ${def.kind} ${def.title}".lowercase()
            "personal" in key ||
                "playlist" in key ||
                "mix" in key ||
                "recommend" in key ||
                "smart" in key ||
                "для вас" in key ||
                "подбор" in key
        }
        val targetDefs = if (candidateDefs.isNotEmpty()) candidateDefs else allDefs
        val out = mutableListOf<LCard>()
        val loadedIds = mutableSetOf<String>()
        for (def in targetDefs) {
            val inlineBlock = skeleton.inline[def.id]
            if (inlineBlock != null && inlineBlock.cards.isNotEmpty()) {
                out.addAll(inlineBlock.cards)
                loadedIds.add(def.id)
            }
        }
        if (out.isEmpty()) {
            val remoteDefs = targetDefs.filter { !it.uri.isNullOrBlank() && it.id !in loadedIds }.take(2)
            for (def in remoteDefs) {
                val uri = def.uri ?: continue
                val block = dataSource.landingBlock(def.kind, uri).getOrNull() ?: continue
                out.addAll(block.cards)
            }
        }
        return out.distinctBy { extractLCardId(it) }.take(MAX_ITEMS_PER_CATEGORY_SCAN)
    }

    companion object {
        const val MAX_DELIVERED_PER_CHECK = 3
        private const val MAX_ITEMS_PER_CATEGORY_SCAN = 40
        private val ARTIST_SPLIT_REGEX = Regex("\\s*(?:,|&|;|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bx\\b)\\s*", RegexOption.IGNORE_CASE)

        internal fun matchesFavoriteArtist(subtitle: String, likedArtistNamesLower: Set<String>): Boolean {
            if (subtitle.isBlank() || likedArtistNamesLower.isEmpty()) return false
            val fullLower = subtitle.trim().lowercase()
            if (fullLower in likedArtistNamesLower) return true
            val tokens = subtitle.split(ARTIST_SPLIT_REGEX)
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
            return tokens.any { it in likedArtistNamesLower }
        }

        internal fun extractReleaseId(card: Card): String? {
            val target = card.target.trim()
            if (target.startsWith("album:")) {
                val id = target.removePrefix("album:").trim()
                if (id.isNotEmpty()) return id
            }
            if (target.isNotEmpty()) return target
            val fallback = "${card.subtitle.trim()}:${card.title.trim()}".trim(':')
            return fallback.takeIf { it.isNotEmpty() }
        }

        internal fun extractLCardId(card: LCard): String? {
            val target = card.target.trim()
            if (target.isNotEmpty()) return target
            val fallback = "${card.title.trim()}:${card.subtitle.trim()}:${card.sub2.trim()}".trim(':')
            return fallback.takeIf { it.isNotEmpty() }
        }

        internal fun targetToDeepLink(target: String, fallback: String): String {
            val t = target.trim()
            return when {
                t.startsWith("album:") -> "yandexmusic://album/${t.removePrefix("album:")}"
                t.startsWith("artist:") -> "yandexmusic://artist/${t.removePrefix("artist:")}"
                t.startsWith("playlist:") -> {
                    val parts = t.removePrefix("playlist:").split(':')
                    if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                        "yandexmusic://users/${parts[0]}/playlists/${parts[1]}"
                    } else {
                        fallback
                    }
                }
                t.startsWith("playlist-uuid:") -> "yandexmusic://playlists/${t.removePrefix("playlist-uuid:")}"
                t == "concerts" -> "yandexmusic://concerts"
                t == "nonmusic" -> "yandexmusic://non-music"
                t == "new-releases" -> "yandexmusic://new-releases"
                else -> fallback
            }
        }
    }
}

/** Finite background entry point for Android WorkManager and iOS BGAppRefreshTask. */
suspend fun runContentNotificationsBackgroundWork(
    tokens: TokenStorage = createTokenStorage(),
    settingsStorage: AppSettingsStorage = createAppSettingsStorage(),
    seenStore: NotificationSeenStore = createNotificationSeenStore(),
    createApi: (String, () -> String) -> YaMusicApi = { token, deviceId ->
        YaMusicApi(initialToken = token, deviceIdProvider = deviceId)
    },
    nowMs: () -> Long = ::currentEpochMillis,
): NotificationCheckResult = withContext(Dispatchers.Default) {
    val now = nowMs()
    val settings = settingsStorage.load().normalized()
    if (!settings.notificationsEnabled) {
        return@withContext NotificationCheckResult(checkedAtMs = now, skippedReason = "disabled")
    }
    if (!settings.hasAnyNotificationCategoryEnabled()) {
        return@withContext NotificationCheckResult(checkedAtMs = now, skippedReason = "no-categories")
    }
    if (settings.offlineMode || HttpClientFactory.offlineMode) {
        return@withContext NotificationCheckResult(checkedAtMs = now, skippedReason = "offline")
    }
    val permission = runCatching { PlatformLocalNotifications.permissionState() }
        .getOrDefault(NotificationPermissionState.Denied)
    if (permission != NotificationPermissionState.Granted) {
        return@withContext NotificationCheckResult(checkedAtMs = now, skippedReason = "no-permission")
    }
    val session = tokens.loadSession()
        ?: return@withContext NotificationCheckResult(checkedAtMs = now, skippedReason = "no-account")
    val uid = session.accountStatus?.account?.uid?.takeIf { it > 0L }?.toString()
        ?: return@withContext NotificationCheckResult(checkedAtMs = now, skippedReason = "no-account")
    if (session.accessToken.isBlank() ||
        session.expiresAtEpochSec?.let { it <= currentEpochSeconds() } == true
    ) {
        return@withContext NotificationCheckResult(checkedAtMs = now, skippedReason = "no-account")
    }

    val api = createApi(session.accessToken, tokens::getOrCreateDeviceId)
    try {
        api.setLang(settings.lang)
        session.clientHeader?.takeIf { it.isNotBlank() }?.let(api::setClientHeader)
        api.setSubscriptionTier(session.resolveTruthfulSubscriptionTier())
        if (settings.bypass451) {
            when (settings.parsedBypass451Mode()) {
                Bypass451Mode.BuiltIn -> api.setBypass451(true)
                Bypass451Mode.Custom -> api.setApiProxy(
                    YaMusicApi.normalizeApiProxy(settings.bypass451CustomUrl) ?: YaMusicApi.BYPASS_451_PROXY_URL,
                )
            }
        }
        val checker = ContentNotificationChecker(
            dataSource = YaMusicNotificationDataSource(api),
            seenStore = seenStore,
            deliver = PlatformLocalNotifications::show,
            nowMs = nowMs,
        )
        checker.check(uid = uid, settings = settings, isOffline = false)
    } finally {
        runCatching { api.close() }
    }
}

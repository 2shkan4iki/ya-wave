package com.yawave.app.notifications

import com.yawave.app.ui.state.PersistedSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class NotificationCategory {
    NewReleases,
    Concerts,
    Podcasts,
    Recommendations,
}

enum class NotificationPermissionState {
    Granted,
    Denied,
    NotDetermined,
    Unsupported,
}

const val DEFAULT_NOTIFICATION_CHECK_INTERVAL_MINUTES = 360
val NOTIFICATION_CHECK_INTERVAL_OPTIONS = listOf(60, 180, 360, 720, 1440)

fun normalizeNotificationCheckIntervalMinutes(minutes: Int): Int =
    if (minutes in NOTIFICATION_CHECK_INTERVAL_OPTIONS) minutes else DEFAULT_NOTIFICATION_CHECK_INTERVAL_MINUTES

data class LocalNotificationPayload(
    val id: String,
    val category: NotificationCategory,
    val title: String,
    val body: String,
    val deepLinkUrl: String? = null,
)

@Serializable
data class NotificationSeenState(
    val initialized: Boolean = false,
    val releasesInitialized: Boolean = false,
    val releasesAllInitialized: Boolean = false,
    val concertsInitialized: Boolean = false,
    val podcastsInitialized: Boolean = false,
    val recommendationsInitialized: Boolean = false,
    val lastCheckEpochMs: Long = 0L,
    val seenReleaseIds: List<String> = emptyList(),
    val seenConcertIds: List<String> = emptyList(),
    val seenEpisodeIds: List<String> = emptyList(),
    val seenRecommendationIds: List<String> = emptyList(),
) {
    fun bounded(maxPerCategory: Int = MAX_SEEN_IDS_PER_CATEGORY): NotificationSeenState = copy(
        lastCheckEpochMs = lastCheckEpochMs.coerceAtLeast(0L),
        seenReleaseIds = seenReleaseIds.distinct().takeLast(maxPerCategory),
        seenConcertIds = seenConcertIds.distinct().takeLast(maxPerCategory),
        seenEpisodeIds = seenEpisodeIds.distinct().takeLast(maxPerCategory),
        seenRecommendationIds = seenRecommendationIds.distinct().takeLast(maxPerCategory),
    )

    companion object {
        const val MAX_SEEN_IDS_PER_CATEGORY = 500

        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = true
        }

        fun decodeOrDefault(raw: String?): NotificationSeenState {
            if (raw.isNullOrBlank()) return NotificationSeenState()
            return runCatching {
                json.decodeFromString(serializer(), raw).bounded()
            }.getOrElse { NotificationSeenState() }
        }

        fun encode(state: NotificationSeenState): String =
            json.encodeToString(serializer(), state.bounded())
    }
}

data class NotificationCheckResult(
    val checkedAtMs: Long,
    val deliveredCount: Int = 0,
    val newItemCount: Int = 0,
    val seededBaseline: Boolean = false,
    val skippedReason: String? = null,
)

fun PersistedSettings.hasAnyNotificationCategoryEnabled(): Boolean =
    notifyNewReleases || notifyConcerts || notifyPodcasts || notifyRecommendations

fun PersistedSettings.enabledNotificationCategoryCount(): Int =
    (if (notifyNewReleases) 1 else 0) +
        (if (notifyConcerts) 1 else 0) +
        (if (notifyPodcasts) 1 else 0) +
        (if (notifyRecommendations) 1 else 0)

package com.yawave.app.ui.state

import com.yawave.app.network.model.Card

enum class SettingsSection {
    GeneralPlayback,
    DjMix,
    Appearance,
    Slopless,
    Censorship,
    SidebarSections,
    System,
    Network,
    Storage,
    OfflineRoom,
}

enum class OfflineSection {
    Hub,
    Tracks,
    Playlists,
    Albums,
    Artists,
}

sealed interface AppRoute {
    data object Wave : AppRoute
    data object Search : AppRoute
    data object Trends : AppRoute
    data object Concerts : AppRoute
    data object NonMusic : AppRoute
    data object Collection : AppRoute
    data class CollectionSection(val block: String, val title: String) : AppRoute
    data class ListPage(val target: String, val title: String = "") : AppRoute
    data class Artist(val id: String) : AppRoute
    data object Artists : AppRoute
    data object Settings : AppRoute
    data class SettingsDetail(val section: SettingsSection) : AppRoute
    data class Grid(val title: String, val cards: List<Card> = emptyList(), val target: String = "") : AppRoute
    data object Chart : AppRoute
    data object History : AppRoute
    data class ArtistFamiliar(val artistId: String, val artistName: String) : AppRoute
    data class Landing(val skeletonId: String, val title: String = "") : AppRoute
    data class Offline(val section: OfflineSection = OfflineSection.Hub) : AppRoute
    data object SyncRoom : AppRoute
}

internal fun AppRoute.isSettingsDestination(): Boolean =
    this == AppRoute.Settings || this is AppRoute.SettingsDetail

class AppRouter(initial: AppRoute = AppRoute.Wave) {
    private val history = mutableListOf(initial)
    private var cursor = 0

    val current: AppRoute get() = history[cursor]
    val previousRoute: AppRoute? get() = if (cursor > 0) history[cursor - 1] else null
    val canBack: Boolean get() = cursor > 0
    val canForward: Boolean get() = cursor < history.lastIndex

    fun navigate(route: AppRoute): AppRoute {
        if (history[cursor] == route) return route
        while (history.lastIndex > cursor) {
            history.removeAt(history.lastIndex)
        }
        history.add(route)
        while (history.size > MAX_HISTORY) {
            history.removeAt(0)
        }
        cursor = history.lastIndex
        return route
    }

    fun back(): AppRoute? {
        if (!canBack) return null
        cursor -= 1
        return history[cursor]
    }

    fun forward(): AppRoute? {
        if (!canForward) return null
        cursor += 1
        return history[cursor]
    }

    fun reset(route: AppRoute = AppRoute.Wave): AppRoute {
        history.clear()
        history.add(route)
        cursor = 0
        return route
    }

    companion object {
        const val MAX_HISTORY = 32

        fun routeForTarget(target: String, title: String = ""): AppRoute {
            val t = target.trim()
            return when {
                t.isEmpty() || t == "wave" || t.startsWith("wave:") || t.startsWith("station:") -> AppRoute.Wave
                t == "search" -> AppRoute.Search
                t == "trends" -> AppRoute.Trends
                t == "concerts" -> AppRoute.Concerts
                t == "nonmusic" -> AppRoute.NonMusic
                t == "collection" -> AppRoute.Collection
                t == "liked-clips" -> AppRoute.CollectionSection(block = "liked-clips", title = title)
                t == "new-releases" -> AppRoute.CollectionSection(block = "new-releases", title = title)
                t.startsWith("collection-section:") -> AppRoute.CollectionSection(
                    block = t.removePrefix("collection-section:"),
                    title = title,
                )
                t.startsWith("block-entities:") -> AppRoute.CollectionSection(
                    block = "block:${t.removePrefix("block-entities:")}",
                    title = title,
                )
                t == "artists" -> AppRoute.Artists
                t == "chart" -> AppRoute.Chart
                t == "history" -> AppRoute.History
                t == "settings" -> AppRoute.Settings
                t == "offline" -> AppRoute.Offline(OfflineSection.Hub)
                t == "sync-room" -> AppRoute.SyncRoom
                t.startsWith("artist:") -> AppRoute.Artist(t.removePrefix("artist:"))
                t.startsWith("landing:") -> AppRoute.Landing(t.removePrefix("landing:"), title)
                t.startsWith("tag:") -> AppRoute.Landing(t, title)
                t.startsWith("nm-category:") -> AppRoute.Landing(t, title)
                t.startsWith("album:") ||
                    t.startsWith("playlist:") ||
                    t.startsWith("playlist-uuid:") ||
                    t == "likes" ||
                    t == "dislikes" ||
                    t.startsWith("artist-tracks:") ||
                    t.startsWith("artist-familiar:") -> AppRoute.ListPage(t, title)
                else -> AppRoute.ListPage(t, title)
            }
        }
    }
}

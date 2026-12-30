package com.yawave.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.getPlatform
import com.yawave.app.network.ApiLinks
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.network.model.WaveSettingGroup
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.i18n.localizeWaveText
import com.yawave.app.ui.player.progressiveEdgeBlur
import com.yawave.app.ui.shell.LocalIsMobileLayout
import com.yawave.app.ui.shell.LocalMobileTopBarController
import com.yawave.app.ui.shell.shouldUseDirectSystemShare
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.theme.LocalLightMode
import com.yawave.app.ui.theme.YaWaveTheme

@Immutable
data class TrackMenuDynamicState(
    val likedTrackIds: Set<String> = emptySet(),
    val dislikedTrackIds: Set<String> = emptySet(),
    val downloadedTrackIds: Set<String> = emptySet(),
    val downloadingTrackIds: Set<String> = emptySet(),
    val currentTrackId: String? = null,
    val ownPlaylists: List<Playlist> = emptyList(),
)

@Immutable
class TrackMenuCallbacks(
    likedTrackIds: Set<String> = emptySet(),
    dislikedTrackIds: Set<String> = emptySet(),
    downloadedTrackIds: Set<String> = emptySet(),
    downloadingTrackIds: Set<String> = emptySet(),
    currentTrackId: String? = null,
    ownPlaylists: List<Playlist> = emptyList(),
    val onToggleLike: (Track) -> Unit,
    val onToggleDislike: (Track) -> Unit = {},
    val onStartTrackWave: (Track) -> Unit = {},
    val onPlayNext: (Track) -> Unit,
    val onAppendToQueue: (Track) -> Unit,
    val onOpenQueue: () -> Unit = {},
    val onOpenLyrics: () -> Unit = {},
    val onAddToPlaylist: (Track, Playlist) -> Unit = { _, _ -> },
    val onCreatePlaylist: () -> Unit = {},
    val onCopyLink: (String) -> Unit = {},
    val onCopyHtml: (String) -> Unit = {},
    val onShareTrack: ((Track) -> Unit)? = null,
    val onOpenAlbum: (String, String) -> Unit,
    val onOpenArtist: (String) -> Unit,
    val onOpenTrackAbout: (Track) -> Unit,
    val onDownloadTrack: (Track) -> Unit = {},
    val onRemoveDownloadedTrack: (Track) -> Unit = {},
    val onReplaceTrackAudio: (Track) -> Unit = {},
    val onRemoveLocalAudio: (Track) -> Unit = {},
    val onTrackTitleClick: (Track) -> Unit = {},
    val dynamicState: State<TrackMenuDynamicState>? = null,
) {
    private val _likedTrackIds: Set<String> = likedTrackIds
    private val _dislikedTrackIds: Set<String> = dislikedTrackIds
    private val _downloadedTrackIds: Set<String> = downloadedTrackIds
    private val _downloadingTrackIds: Set<String> = downloadingTrackIds
    private val _currentTrackId: String? = currentTrackId
    private val _ownPlaylists: List<Playlist> = ownPlaylists

    val likedTrackIds: Set<String>
        get() = dynamicState?.value?.likedTrackIds ?: _likedTrackIds
    val dislikedTrackIds: Set<String>
        get() = dynamicState?.value?.dislikedTrackIds ?: _dislikedTrackIds
    val downloadedTrackIds: Set<String>
        get() = dynamicState?.value?.downloadedTrackIds ?: _downloadedTrackIds
    val downloadingTrackIds: Set<String>
        get() = dynamicState?.value?.downloadingTrackIds ?: _downloadingTrackIds
    val currentTrackId: String?
        get() = dynamicState?.value?.currentTrackId ?: _currentTrackId
    val ownPlaylists: List<Playlist>
        get() = dynamicState?.value?.ownPlaylists ?: _ownPlaylists
}

val LocalTrackMenuCallbacks = compositionLocalOf<TrackMenuCallbacks?> { null }
val LocalTrackMenuState = staticCompositionLocalOf<State<TrackMenuDynamicState>?> { null }

/**
 * Track context dropdown menu in the style of the original Yandex Music / yamusic-rs.
 */
@Composable
fun TrackDropdownMenu(
    track: Track,
    expanded: Boolean,
    onDismiss: () -> Unit,
    callbacks: TrackMenuCallbacks,
    preferAbove: Boolean = false,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    fullscreenPlayerSwitchLabel: String? = null,
    onToggleFullscreenPlayerVersion: (() -> Unit)? = null,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val liked = track.id in callbacks.likedTrackIds
    val disliked = track.id in callbacks.dislikedTrackIds
    val isCurrent = callbacks.currentTrackId == track.id
    val artists = remember(track.id, track.artistList) { navigableTrackArtists(track) }
    // 0 = none, 1 = playlists, 2 = share, 3 = artists
    var openSubmenu by remember(expanded, track.id) { mutableStateOf(0) }
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null

    if (isMobile) {
        YaMobileBottomSheetOverlay(
            expanded = expanded,
            onDismissRequest = {
                openSubmenu = 0
                onDismiss()
            },
            backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
            maxHeightFraction = 0.90f,
        ) {
            MobileTrackMenuSheetContent(
                track = track,
                expanded = expanded,
                liked = liked,
                disliked = disliked,
                isCurrent = isCurrent,
                ownPlaylists = callbacks.ownPlaylists,
                onDismiss = {
                    openSubmenu = 0
                    onDismiss()
                },
                onToggleLike = { callbacks.onToggleLike(track) },
                onToggleDislike = { callbacks.onToggleDislike(track) },
                onStartWave = { callbacks.onStartTrackWave(track) },
                onPlayNext = { callbacks.onPlayNext(track) },
                onAppendToQueue = { callbacks.onAppendToQueue(track) },
                onOpenQueue = if (isCurrent) callbacks.onOpenQueue else null,
                onOpenLyrics = if (isCurrent) callbacks.onOpenLyrics else null,
                onAddToPlaylist = { pl -> callbacks.onAddToPlaylist(track, pl) },
                onCreatePlaylist = callbacks.onCreatePlaylist,
                onShare = { callbacks.onShareTrack?.invoke(track) ?: callbacks.onCopyLink(ApiLinks.trackLink(track)) },
                onOpenAlbum = if (!track.albumId.isNullOrBlank()) {
                    { callbacks.onOpenAlbum(ApiTarget.album(track.albumId), track.albumTitle) }
                } else {
                    null
                },
                onOpenArtist = callbacks.onOpenArtist,
                onOpenTrackAbout = { callbacks.onOpenTrackAbout(track) },
                isDownloaded = track.id in callbacks.downloadedTrackIds,
                isDownloading = track.id in callbacks.downloadingTrackIds,
                onDownloadTrack = { callbacks.onDownloadTrack(track) },
                onRemoveDownloadedTrack = { callbacks.onRemoveDownloadedTrack(track) },
                onReplaceTrackAudio = { callbacks.onReplaceTrackAudio(track) },
                onRemoveLocalAudio = { callbacks.onRemoveLocalAudio(track) },
                fullscreenPlayerSwitchLabel = fullscreenPlayerSwitchLabel,
                onToggleFullscreenPlayerVersion = onToggleFullscreenPlayerVersion,
            )
        }
        return
    }

    YaDropdownPopover(
        expanded = expanded,
        onDismissRequest = {
            openSubmenu = 0
            onDismiss()
        },
        preferAbove = preferAbove,
        horizontalAlignment = horizontalAlignment,
        minWidth = 264.dp,
        maxWidth = 300.dp,
    ) {
        YaDropdownMenuItem(
            text = if (liked) strings.removeFromLiked else strings.like,
            icon = if (liked) YaIconId.LikedSmall else YaIconId.LikeSmall,
            onClick = {
                callbacks.onToggleLike(track)
                onDismiss()
            },
        )

        YaDropdownMenuItem(
            text = strings.myWaveByTrack,
            icon = YaIconId.Vibe,
            onClick = {
                callbacks.onStartTrackWave(track)
                onDismiss()
            },
        )

        YaDropdownMenuItem(
            text = strings.playNext,
            icon = YaIconId.PlayNext,
            onClick = {
                callbacks.onPlayNext(track)
                onDismiss()
            },
        )

        YaDropdownMenuItem(
            text = strings.addToQueueEnd,
            icon = YaIconId.PlayLast,
            onClick = {
                callbacks.onAppendToQueue(track)
                onDismiss()
            },
        )

        YaDropdownMenuItem(
            text = if (disliked) strings.removeFromDisliked else strings.dislike,
            icon = if (disliked) YaIconId.Disliked else YaIconId.Dislike,
            onClick = {
                callbacks.onToggleDislike(track)
                onDismiss()
            },
        )

        if (isCurrent) {
            YaDropdownMenuItem(
                text = strings.openQueue,
                icon = YaIconId.Queue,
                onClick = {
                    callbacks.onOpenQueue()
                    onDismiss()
                },
            )
        }

        MenuSubmenuItem(
            text = strings.addToPlaylist,
            icon = YaIconId.AddToPlaylist,
            expanded = openSubmenu == 1,
            onToggle = { openSubmenu = if (openSubmenu == 1) 0 else 1 },
            onHoverOpen = { openSubmenu = 1 },
        ) {
            YaDropdownMenuItem(
                text = strings.createPlaylist,
                icon = YaIconId.Add,
                onClick = {
                    onDismiss()
                    callbacks.onCreatePlaylist()
                },
            )

            PlaylistPickerMenuItems(
                ownPlaylists = callbacks.ownPlaylists,
                onSelect = { pl ->
                    callbacks.onAddToPlaylist(track, pl)
                    onDismiss()
                },
            )
        }

        if (isCurrent) {
            YaDropdownMenuItem(
                text = strings.showLyrics,
                icon = YaIconId.Lyrics,
                onClick = {
                    callbacks.onOpenLyrics()
                    onDismiss()
                },
            )
        }

        val directShare = shouldUseDirectSystemShare(
            isMobilePlatform = getPlatform().isMobile,
            isMobileLayout = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null,
        )
        if (directShare) {
            YaDropdownMenuItem(
                text = strings.share,
                icon = YaIconId.Share,
                onClick = {
                    onDismiss()
                    callbacks.onShareTrack?.invoke(track) ?: callbacks.onCopyLink(ApiLinks.trackLink(track))
                },
            )
        } else {
            MenuSubmenuItem(
                text = strings.share,
                icon = YaIconId.Share,
                expanded = openSubmenu == 2,
                onToggle = { openSubmenu = if (openSubmenu == 2) 0 else 2 },
                onHoverOpen = { openSubmenu = 2 },
            ) {
                YaDropdownMenuItem(
                    text = strings.copyLink,
                    icon = YaIconId.LinkArrow,
                    onClick = {
                        callbacks.onCopyLink(ApiLinks.trackLink(track))
                        onDismiss()
                    },
                )

                YaDropdownMenuItem(
                    text = strings.htmlCode,
                    icon = YaIconId.Code,
                    onClick = {
                        callbacks.onCopyHtml(ApiLinks.trackIframe(track))
                        onDismiss()
                    },
                )
            }
        }

        if (artists.size > 1) {
            MenuSubmenuItem(
                text = strings.goToArtists,
                icon = YaIconId.Artist,
                expanded = openSubmenu == 3,
                onToggle = { openSubmenu = if (openSubmenu == 3) 0 else 3 },
                onHoverOpen = { openSubmenu = 3 },
            ) {
                artists.forEach { artist ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                callbacks.onOpenArtist(artist.id)
                                onDismiss()
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverImage(url = artist.cover, size = 24.dp, round = true, requestPx = 100)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = artist.name,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeLabelS,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else if (artists.size == 1) {
            YaDropdownMenuItem(
                text = strings.goToArtist,
                icon = YaIconId.Artist,
                onClick = {
                    callbacks.onOpenArtist(artists.first().id)
                    onDismiss()
                },
            )
        }

        YaDropdownMenuItem(
            text = strings.aboutTrack,
            icon = YaIconId.Info,
            onClick = {
                onDismiss()
                callbacks.onOpenTrackAbout(track)
            },
        )

        val isDownloaded = track.id in callbacks.downloadedTrackIds
        val isDownloading = track.id in callbacks.downloadingTrackIds
        YaDropdownMenuItem(
            text = when {
                isDownloading -> strings.offlineDownloading
                isDownloaded -> strings.offlineRemoveTrack
                else -> strings.offlineDownloadTrack
            },
            icon = if (isDownloaded) YaIconId.BucketSmall else YaIconId.DownloadSmall,
            onClick = {
                onDismiss()
                if (isDownloaded) {
                    callbacks.onRemoveDownloadedTrack(track)
                } else if (!isDownloading) {
                    callbacks.onDownloadTrack(track)
                }
            },
        )

        YaDropdownMenuItem(
            text = strings.replaceTrackAudio,
            icon = YaIconId.DownloadSmall,
            onClick = {
                onDismiss()
                callbacks.onReplaceTrackAudio(track)
            },
        )

        if (com.yawave.app.network.LocalAudioReplacements.hasLocalAudio(track.id)) {
            YaDropdownMenuItem(
                text = strings.removeLocalReplacement,
                icon = YaIconId.Dislike,
                onClick = {
                    onDismiss()
                    callbacks.onRemoveLocalAudio(track)
                },
            )
        }

        if (fullscreenPlayerSwitchLabel != null && onToggleFullscreenPlayerVersion != null) {
            YaMenuDivider()
            YaDropdownMenuItem(
                text = fullscreenPlayerSwitchLabel,
                icon = YaIconId.Fullscreen,
                onClick = {
                    onDismiss()
                    onToggleFullscreenPlayerVersion()
                },
            )
        }
    }
}

/**
 * Context menu on the 'My Wave' screen (as in the original Yandex Music / yamusic-rs).
 */
@Composable
fun WaveVibeDropdownMenu(
    track: Track,
    expanded: Boolean,
    onDismiss: () -> Unit,
    canPinWave: Boolean,
    isWavePinned: Boolean,
    repeatMode: RepeatMode,
    callbacks: TrackMenuCallbacks,
    onTogglePinWave: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenSoundSettings: () -> Unit,
    preferAbove: Boolean = true,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val artists = remember(track.id, track.artistList) { navigableTrackArtists(track) }
    var openSubmenu by remember(expanded, track.id) { mutableStateOf(0) }

    YaDropdownPopover(
        expanded = expanded,
        onDismissRequest = {
            openSubmenu = 0
            onDismiss()
        },
        preferAbove = preferAbove,
        horizontalAlignment = horizontalAlignment,
        minWidth = 264.dp,
        maxWidth = 300.dp,
    ) {
        if (canPinWave) {
            YaDropdownMenuItem(
                text = if (isWavePinned) strings.unpinWave else strings.pinWave,
                icon = if (isWavePinned) YaIconId.PinFilledSmall else YaIconId.PinSmall,
                onClick = {
                    onTogglePinWave()
                    onDismiss()
                },
            )
        }

        YaDropdownMenuItem(
            text = strings.myWaveByTrack,
            icon = YaIconId.Vibe,
            onClick = {
                callbacks.onStartTrackWave(track)
                onDismiss()
            },
        )

        YaMenuDivider()
        YaDropdownMenuItem(
            text = strings.repeatTrack,
            icon = if (repeatMode == RepeatMode.One) YaIconId.RepeatOneSmall else YaIconId.RepeatSmall,
            checked = repeatMode != RepeatMode.Off,
            onClick = {
                onCycleRepeat()
                onDismiss()
            },
        )

        YaDropdownMenuItem(
            text = strings.showLyrics,
            icon = YaIconId.Lyrics,
            onClick = {
                callbacks.onOpenLyrics()
                onDismiss()
            },
        )

        YaDropdownMenuItem(
            text = strings.openQueue,
            icon = YaIconId.Queue,
            onClick = {
                callbacks.onOpenQueue()
                onDismiss()
            },
        )

        YaDropdownMenuItem(
            text = strings.soundSettings,
            icon = YaIconId.Settings,
            onClick = {
                onDismiss()
                onOpenSoundSettings()
            },
        )

        YaMenuDivider()
        MenuSubmenuItem(
            text = strings.addToPlaylist,
            icon = YaIconId.AddToPlaylist,
            expanded = openSubmenu == 1,
            onToggle = { openSubmenu = if (openSubmenu == 1) 0 else 1 },
            onHoverOpen = { openSubmenu = 1 },
        ) {
            YaDropdownMenuItem(
                text = strings.createPlaylist,
                icon = YaIconId.Add,
                onClick = {
                    onDismiss()
                    callbacks.onCreatePlaylist()
                },
            )

            PlaylistPickerMenuItems(
                ownPlaylists = callbacks.ownPlaylists,
                onSelect = { pl ->
                    callbacks.onAddToPlaylist(track, pl)
                    onDismiss()
                },
            )
        }

        val directShare = shouldUseDirectSystemShare(
            isMobilePlatform = getPlatform().isMobile,
            isMobileLayout = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null,
        )
        if (directShare) {
            YaDropdownMenuItem(
                text = strings.share,
                icon = YaIconId.Share,
                onClick = {
                    onDismiss()
                    callbacks.onShareTrack?.invoke(track) ?: callbacks.onCopyLink(ApiLinks.trackLink(track))
                },
            )
        } else {
            MenuSubmenuItem(
                text = strings.share,
                icon = YaIconId.Share,
                expanded = openSubmenu == 2,
                onToggle = { openSubmenu = if (openSubmenu == 2) 0 else 2 },
                onHoverOpen = { openSubmenu = 2 },
            ) {
                YaDropdownMenuItem(
                    text = strings.copyLink,
                    icon = YaIconId.LinkArrow,
                    onClick = {
                        callbacks.onCopyLink(ApiLinks.trackLink(track))
                        onDismiss()
                    },
                )

                YaDropdownMenuItem(
                    text = strings.htmlCode,
                    icon = YaIconId.Code,
                    onClick = {
                        callbacks.onCopyHtml(ApiLinks.trackIframe(track))
                        onDismiss()
                    },
                )
            }
        }

        if (artists.size > 1) {
            MenuSubmenuItem(
                text = strings.goToArtists,
                icon = YaIconId.Artist,
                expanded = openSubmenu == 3,
                onToggle = { openSubmenu = if (openSubmenu == 3) 0 else 3 },
                onHoverOpen = { openSubmenu = 3 },
            ) {
                artists.forEach { artist ->
                    val mobileArtistRow = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (mobileArtistRow) Modifier.heightIn(min = 48.dp) else Modifier)
                            .clip(RoundedCornerShape(if (mobileArtistRow) 12.dp else 8.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                callbacks.onOpenArtist(artist.id)
                                onDismiss()
                            }
                            .padding(horizontal = 10.dp, vertical = if (mobileArtistRow) 12.dp else 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverImage(url = artist.cover, size = if (mobileArtistRow) 28.dp else 24.dp, round = true, requestPx = 100)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = artist.name,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = if (mobileArtistRow) 15.sp else typo.fontSizeLabelS,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else if (artists.size == 1) {
            YaDropdownMenuItem(
                text = strings.goToArtist,
                icon = YaIconId.Artist,
                onClick = {
                    callbacks.onOpenArtist(artists.first().id)
                    onDismiss()
                },
            )
        }

        YaDropdownMenuItem(
            text = strings.replaceTrackAudio,
            icon = YaIconId.DownloadSmall,
            onClick = {
                onDismiss()
                callbacks.onReplaceTrackAudio(track)
            },
        )

        if (com.yawave.app.network.LocalAudioReplacements.hasLocalAudio(track.id)) {
            YaDropdownMenuItem(
                text = strings.removeLocalReplacement,
                icon = YaIconId.Dislike,
                onClick = {
                    onDismiss()
                    callbacks.onRemoveLocalAudio(track)
                },
            )
        }
    }
}

enum class ListEntityKind { Likes, Playlist, Album }

/**
 * Context menu in the header of the pages 'Like', 'Playlist', and 'Album'.
 */
@Composable
fun ListEntityDropdownMenu(
    kind: ListEntityKind,
    expanded: Boolean,
    onDismiss: () -> Unit,
    isPinned: Boolean,
    isLiked: Boolean,
    isOwnPlaylist: Boolean,
    hasDescription: Boolean,
    ownPlaylists: List<Playlist>,
    shareLink: String,
    shareHtml: String = "",
    onTogglePin: () -> Unit,
    onToggleLike: () -> Unit,
    onPlayTrailer: () -> Unit,
    onStartWave: () -> Unit,
    onAddToPlaylist: (Playlist) -> Unit,
    onCreatePlaylist: () -> Unit,
    onDownload: () -> Unit,
    onCopyLink: (String) -> Unit,
    onCopyHtml: (String) -> Unit = {},
    onEditTitle: () -> Unit,
    onEditDescription: () -> Unit,
    onEditCover: () -> Unit,
    onDeletePlaylist: () -> Unit,
    preferAbove: Boolean = false,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    entityTitle: String = "",
    entitySubtitle: String = "",
    coverUrl: String? = null,
    artists: List<Named> = emptyList(),
    artistDisplayName: String = "",
    artistCover: String? = null,
    isExplicit: Boolean = false,
    onOpenArtist: ((String) -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onAppendToQueue: (() -> Unit)? = null,
) {
    val strings = LocalStrings.current
    // 0 = none, 1 = add to playlist, 2 = share
    var openSubmenu by remember(expanded, kind) { mutableStateOf(0) }
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null

    if (isMobile && (kind == ListEntityKind.Album || kind == ListEntityKind.Playlist)) {
        YaMobileBottomSheetOverlay(
            expanded = expanded,
            onDismissRequest = {
                openSubmenu = 0
                onDismiss()
            },
            backgroundColor = YaWaveTheme.colors.backgroundColorPrimaryEnabledPopover,
            maxHeightFraction = 0.90f,
        ) {
            MobileListEntityMenuSheetContent(
                kind = kind,
                expanded = expanded,
                title = entityTitle,
                subtitle = entitySubtitle,
                coverUrl = coverUrl,
                artists = artists,
                artistDisplayName = artistDisplayName,
                artistCover = artistCover,
                isExplicit = isExplicit,
                isPinned = isPinned,
                isLiked = isLiked,
                isOwnPlaylist = isOwnPlaylist,
                hasDescription = hasDescription,
                ownPlaylists = ownPlaylists,
                shareLink = shareLink,
                onDismiss = {
                    openSubmenu = 0
                    onDismiss()
                },
                onOpenArtist = onOpenArtist,
                onStartWave = onStartWave,
                onPlayNext = onPlayNext,
                onAppendToQueue = onAppendToQueue,
                onTogglePin = onTogglePin,
                onToggleLike = onToggleLike,
                onPlayTrailer = onPlayTrailer,
                onAddToPlaylist = onAddToPlaylist,
                onCreatePlaylist = onCreatePlaylist,
                onShare = if (shareLink.isNotBlank()) {
                    { onCopyLink(shareLink) }
                } else {
                    null
                },
                onEditTitle = onEditTitle,
                onEditDescription = onEditDescription,
                onEditCover = onEditCover,
                onDeletePlaylist = onDeletePlaylist,
            )
        }
        return
    }

    YaDropdownPopover(
        expanded = expanded,
        onDismissRequest = {
            openSubmenu = 0
            onDismiss()
        },
        preferAbove = preferAbove,
        horizontalAlignment = horizontalAlignment,
        minWidth = 264.dp,
        maxWidth = 300.dp,
    ) {
        YaDropdownMenuItem(
            text = if (isPinned) strings.unpin else strings.pin,
            icon = if (isPinned) YaIconId.UnpinSmall else YaIconId.PinSmall,
            onClick = {
                onTogglePin()
                onDismiss()
            },
        )

        if (kind == ListEntityKind.Album || (kind == ListEntityKind.Playlist && !isOwnPlaylist)) {
            val likeLabel = when {
                isLiked -> strings.removeFromCollection
                kind == ListEntityKind.Album -> strings.addToCollection
                else -> strings.like
            }

            YaDropdownMenuItem(
                text = likeLabel,
                icon = if (isLiked) YaIconId.LikedSmall else YaIconId.LikeSmall,
                onClick = {
                    onToggleLike()
                    onDismiss()
                },
            )
        }

        if (kind == ListEntityKind.Playlist || kind == ListEntityKind.Album) {
            YaDropdownMenuItem(
                text = strings.trailer,
                icon = YaIconId.TrailerSmall,
                onClick = {
                    onPlayTrailer()
                    onDismiss()
                },
            )

            YaDropdownMenuItem(
                text = if (kind == ListEntityKind.Album) strings.myWaveByAlbum else strings.myWaveByPlaylist,
                icon = YaIconId.Vibe,
                onClick = {
                    onStartWave()
                    onDismiss()
                },
            )
        }

        MenuSubmenuItem(
            text = strings.addToPlaylist,
            icon = YaIconId.AddToPlaylist,
            expanded = openSubmenu == 1,
            onToggle = { openSubmenu = if (openSubmenu == 1) 0 else 1 },
            onHoverOpen = { openSubmenu = 1 },
        ) {
            YaDropdownMenuItem(
                text = strings.createPlaylist,
                icon = YaIconId.Add,
                onClick = {
                    onDismiss()
                    onCreatePlaylist()
                },
            )

            PlaylistPickerMenuItems(
                ownPlaylists = ownPlaylists,
                onSelect = { pl ->
                    onAddToPlaylist(pl)
                    onDismiss()
                },
            )
        }

        if (kind == ListEntityKind.Playlist || kind == ListEntityKind.Album) {
            YaDropdownMenuItem(
                text = strings.download,
                icon = YaIconId.DownloadSmall,
                onClick = {
                    onDownload()
                    onDismiss()
                },
            )
        }

        if (shareLink.isNotBlank()) {
            val directEntityShare = shouldUseDirectSystemShare(
                isMobilePlatform = getPlatform().isMobile,
                isMobileLayout = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null,
            )
            if (directEntityShare) {
                YaDropdownMenuItem(
                    text = strings.share,
                    icon = YaIconId.Share,
                    onClick = {
                        onCopyLink(shareLink)
                        onDismiss()
                    },
                )
            } else {
                MenuSubmenuItem(
                    text = strings.share,
                    icon = YaIconId.Share,
                    expanded = openSubmenu == 2,
                    onToggle = { openSubmenu = if (openSubmenu == 2) 0 else 2 },
                    onHoverOpen = { openSubmenu = 2 },
                ) {
                    YaDropdownMenuItem(
                        text = strings.copyLink,
                        icon = YaIconId.LinkArrow,
                        onClick = {
                            onCopyLink(shareLink)
                            onDismiss()
                        },
                    )

                    if (shareHtml.isNotBlank()) {
                        YaDropdownMenuItem(
                            text = strings.htmlCode,
                            icon = YaIconId.Code,
                            onClick = {
                                onCopyHtml(shareHtml)
                                onDismiss()
                            },
                        )
                    }
                }
            }
        }

        if (kind == ListEntityKind.Playlist && isOwnPlaylist) {
            YaDropdownMenuItem(
                text = strings.editTitle,
                icon = YaIconId.Pencil,
                onClick = {
                    onDismiss()
                    onEditTitle()
                },
            )

            YaDropdownMenuItem(
                text = if (hasDescription) strings.editDescription else strings.addDescription,
                icon = YaIconId.Pencil,
                onClick = {
                    onDismiss()
                    onEditDescription()
                },
            )

            YaDropdownMenuItem(
                text = strings.changeCover,
                icon = YaIconId.Upload,
                onClick = {
                    onDismiss()
                    onEditCover()
                },
            )

            YaDropdownMenuItem(
                text = strings.deletePlaylist,
                icon = YaIconId.BucketSmall,
                onClick = {
                    onDismiss()
                    onDeletePlaylist()
                },
            )
        }
    }
}

@Composable
private fun PlaylistPickerMenuItems(
    ownPlaylists: List<Playlist>,
    onSelect: (Playlist) -> Unit,
) {
    if (ownPlaylists.isEmpty()) return
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = if (isMobile) 360.dp else 280.dp),
    ) {
        itemsIndexed(
            items = ownPlaylists,
            key = { idx, pl -> "${pl.uid}_${pl.kind}_$idx" },
            contentType = { _, _ -> "playlist_item" },
        ) { _, pl ->
            YaDropdownMenuItem(
                text = pl.title,
                onClick = { onSelect(pl) },
            )
        }
    }
}

@Composable
internal fun MenuSubmenuItem(
    text: String,
    icon: YaIconId,
    expanded: Boolean,
    onToggle: () -> Unit,
    onHoverOpen: () -> Unit = {},
    submenuContent: @Composable ColumnScope.() -> Unit,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    LaunchedEffect(hovered, isMobile) {
        if (hovered && !isMobile) onHoverOpen()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (isMobile) Modifier.heightIn(min = 48.dp) else Modifier.height(36.dp))
                    .clip(RoundedCornerShape(if (isMobile) 12.dp else 8.dp))
                    .background(
                        if (hovered || expanded) colors.surfaceColorPrimaryEnabledList else Color.Transparent,
                    )
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = interaction, indication = null, onClick = onToggle)
                    .padding(horizontal = 12.dp, vertical = if (isMobile) 12.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                YaIcon(
                    icon = icon,
                    size = if (isMobile) 20.dp else 18.dp,
                    tint = if (hovered || expanded) colors.controlsColorPrimaryTextEnabledVariant else colors.controlsColorPrimaryTextEnabled,
                )

                Spacer(Modifier.width(if (isMobile) 14.dp else 12.dp))
                Text(
                    text = text,
                    color = colors.controlsColorPrimaryTextEnabledVariant,
                    fontSize = if (isMobile) 15.sp else typo.fontSizeLabelM,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                Spacer(Modifier.width(6.dp))
                YaIcon(
                    icon = YaIconId.ArrowRightSmall,
                    size = if (isMobile) 16.dp else 14.dp,
                    tint = colors.controlsColorPrimaryTextEnabled,
                )
            }
            if (!isMobile) {
                YaSubmenuPopup(
                    expanded = expanded,
                    content = submenuContent,
                )
            }
        }
        if (isMobile) {
            YaMobileBottomSheetOverlay(
                expanded = expanded,
                onDismissRequest = onToggle,
                backgroundColor = colors.backgroundColorPrimaryEnabledPopover,
                maxHeightFraction = 0.78f,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .padding(bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = text,
                            fontFamily = typo.headlineFontFamily,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeHeadlineXs,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        YaIconButton(
                            icon = YaIconId.CloseSmall,
                            onClick = onToggle,
                            size = 28.dp,
                            iconSize = 16.dp,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    submenuContent()
                }
            }
        }
    }
}

/**
 * Account dropdown menu in the Yandex ID style (identical to `yamusic-rs/ui/account.slint` and the original).
 */
@Composable
fun AccountDropdownMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    accountName: String,
    accountLogin: String,
    avatarUrl: String?,
    darkTheme: Boolean,
    themeMode: com.yawave.app.ui.state.ThemeMode = if (darkTheme) com.yawave.app.ui.state.ThemeMode.Dark else com.yawave.app.ui.state.ThemeMode.Light,
    hasPlus: Boolean = false,
    lang: String = "ru",
    onOpenHistory: () -> Unit,
    onToggleTheme: () -> Unit,
    onSetDarkTheme: ((Boolean) -> Unit)? = null,
    onSetThemeMode: ((com.yawave.app.ui.state.ThemeMode) -> Unit)? = null,
    onSelectLang: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenShortcuts: () -> Unit,
    onLogout: () -> Unit,
    onOpenAvatar: (() -> Unit)? = null,
    preferAbove: Boolean = true,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
) {
    val strings = LocalStrings.current
    val isDark = YaWaveTheme.isDark
    val isWinter = YaWaveTheme.isNewYearTheme
    val ink = when {
        isDark -> Color.White
        isWinter -> Color(0xFF152C44)
        else -> Color(0xFF262633)
    }
    val bg = when {
        isWinter && isDark -> Color(0xFF102236)
        isWinter -> Color(0xFFF5FAFF)
        isDark -> Color(0xFF1F1F24)
        else -> Color.White
    }
    val bgSub = when {
        isWinter && isDark -> Color(0xFF18314D)
        isWinter -> Color(0xFFEAF4FC)
        isDark -> Color(0xFF3A3A42)
        else -> Color.White
    }
    val hoverBg = when {
        isWinter && isDark -> Color(0xFF152C44)
        isWinter -> Color(0xFFD5E9FA)
        isDark -> Color(0x24FAFAFF)
        else -> Color(0x42B4B8CC)
    }
    val subHoverBg = when {
        isWinter && isDark -> Color(0x24B8E2FF)
        isWinter -> Color(0xFFD5E9FA)
        isDark -> Color(0x1AFAFAFF)
        else -> Color(0x33B4B8CC)
    }
    val dividerColor = when {
        isWinter && isDark -> Color(0x478CB4D8)
        isWinter -> Color(0xFFD5E9FA)
        else -> Color(0x47B4B8CC)
    }
    val subtitleColor = when {
        isWinter && isDark -> Color(0xFF8CB4D8)
        isWinter -> Color(0xFF476480)
        else -> Color(0xFF8F8FA3)
    }

    // -1 = закрыто, 0 = подменю языка, 1 = подменю внешнего вида
    var activeSubmenu by remember(expanded) { mutableStateOf(-1) }
    val langLabel = if (lang == "en") "English" else "Русский"
    val cardShape = RoundedCornerShape(24.dp)
    val subShape = RoundedCornerShape(20.dp)
    val avatarClickable = onOpenAvatar != null && !avatarUrl.isNullOrBlank()
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null

    if (isMobile) {
        YaMobileBottomSheetOverlay(
            expanded = expanded,
            onDismissRequest = {
                activeSubmenu = -1
                onDismiss()
            },
            backgroundColor = bg,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    YandexIdLogo(ink = ink)
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                activeSubmenu = -1
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        YaIcon(icon = YaIconId.CloseSmall, size = 18.dp, tint = ink)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverImage(
                        url = avatarUrl,
                        size = 48.dp,
                        round = true,
                        requestPx = 100,
                        modifier = if (avatarClickable) {
                            Modifier
                                .clip(CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    activeSubmenu = -1
                                    onDismiss()
                                    onOpenAvatar()
                                }
                        } else {
                            Modifier
                        },
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = accountName.ifEmpty { accountLogin.ifEmpty { strings.navProfile } },
                            color = ink,
                            fontSize = 18.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val sub = if (accountLogin.isNotEmpty() && accountLogin != accountName) accountLogin else ""
                        if (sub.isNotEmpty()) {
                            Text(
                                text = sub,
                                color = subtitleColor,
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    YandexIdVectorRow(
                        icon = YandexIdIcons.HistoryClock,
                        text = strings.listeningHistory,
                        ink = ink,
                        hoverBg = hoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onDismiss()
                            onOpenHistory()
                        },
                    )
                    YandexIdVectorRow(
                        icon = YandexIdIcons.SettingsGear,
                        text = strings.settings,
                        ink = ink,
                        hoverBg = hoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onDismiss()
                            onOpenSettings()
                        },
                    )
                    YandexIdVectorRow(
                        icon = YandexIdIcons.Language,
                        text = langLabel,
                        ink = ink,
                        hoverBg = hoverBg,
                        active = activeSubmenu == 0,
                        onClick = { activeSubmenu = if (activeSubmenu == 0) -1 else 0 },
                    )
                    YaMobileBottomSheetOverlay(
                        expanded = activeSubmenu == 0,
                        onDismissRequest = { activeSubmenu = -1 },
                        backgroundColor = bgSub,
                        maxHeightFraction = 0.65f,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .padding(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            YandexIdPickRow(
                                code = "ru",
                                icon = null,
                                text = "Русский",
                                selected = lang != "en",
                                ink = ink,
                                hoverBg = subHoverBg,
                                onClick = {
                                    activeSubmenu = -1
                                    onSelectLang("ru")
                                    onDismiss()
                                },
                            )
                            YandexIdPickRow(
                                code = "en",
                                icon = null,
                                text = "English",
                                selected = lang == "en",
                                ink = ink,
                                hoverBg = subHoverBg,
                                onClick = {
                                    activeSubmenu = -1
                                    onSelectLang("en")
                                    onDismiss()
                                },
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                        .height(1.dp)
                        .background(dividerColor),
                )
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    YandexIdVectorRow(
                        icon = YandexIdIcons.Sun,
                        text = strings.appearance,
                        ink = ink,
                        hoverBg = hoverBg,
                        active = activeSubmenu == 1,
                        onClick = { activeSubmenu = if (activeSubmenu == 1) -1 else 1 },
                    )
                    YaMobileBottomSheetOverlay(
                        expanded = activeSubmenu == 1,
                        onDismissRequest = { activeSubmenu = -1 },
                        backgroundColor = bgSub,
                        maxHeightFraction = 0.65f,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .padding(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            YandexIdPickRow(
                                code = null,
                                icon = YandexIdIcons.Sun,
                                text = strings.themeLight,
                                selected = themeMode == com.yawave.app.ui.state.ThemeMode.Light,
                                ink = ink,
                                hoverBg = subHoverBg,
                                onClick = {
                                    activeSubmenu = -1
                                    if (onSetThemeMode != null) onSetThemeMode(com.yawave.app.ui.state.ThemeMode.Light)
                                    else if (onSetDarkTheme != null) onSetDarkTheme(false)
                                    else if (darkTheme) onToggleTheme()
                                    onDismiss()
                                },
                            )
                            YandexIdPickRow(
                                code = null,
                                icon = YandexIdIcons.Moon,
                                text = strings.themeDark,
                                selected = themeMode == com.yawave.app.ui.state.ThemeMode.Dark,
                                ink = ink,
                                hoverBg = subHoverBg,
                                onClick = {
                                    activeSubmenu = -1
                                    if (onSetThemeMode != null) onSetThemeMode(com.yawave.app.ui.state.ThemeMode.Dark)
                                    else if (onSetDarkTheme != null) onSetDarkTheme(true)
                                    else if (!darkTheme) onToggleTheme()
                                    onDismiss()
                                },
                            )
                            YandexIdPickRow(
                                code = null,
                                icon = YandexIdIcons.System,
                                text = strings.themeSystem,
                                selected = themeMode == com.yawave.app.ui.state.ThemeMode.System,
                                ink = ink,
                                hoverBg = subHoverBg,
                                onClick = {
                                    activeSubmenu = -1
                                    onSetThemeMode?.invoke(com.yawave.app.ui.state.ThemeMode.System)
                                    onDismiss()
                                },
                            )
                        }
                    }
                    YandexIdVectorRow(
                        icon = YandexIdIcons.Logout,
                        text = strings.logout,
                        ink = ink,
                        hoverBg = hoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onDismiss()
                            onLogout()
                        },
                    )
                }
            }
        }
        return
    }

    YaAnchoredPopup(
        expanded = expanded,
        onDismissRequest = {
            activeSubmenu = -1
            onDismiss()
        },
        preferAbove = preferAbove,
        horizontalAlignment = horizontalAlignment,
        gap = 8.dp,
    ) {
        BoxWithConstraints {
            val cardWidth = (maxWidth - 16.dp).coerceAtLeast(240.dp).coerceAtMost(320.dp)
            val cardMaxHeight = (maxHeight - 24.dp).coerceAtLeast(220.dp)
            Box(
                modifier = Modifier
                    .width(cardWidth)
                    .heightIn(max = cardMaxHeight)
                    .shadow(24.dp, cardShape, ambientColor = Color(0x55000000), spotColor = Color(0x55000000))
                    .clip(cardShape)
                    .background(bg)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { activeSubmenu = -1 },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 20.dp, bottom = 14.dp),
                ) {
                // Top panel: 'Ya ID' logo and close cross
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    YandexIdLogo(ink = ink)

                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeHovered by closeInteraction.collectIsHoveredAsState()

                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(if (closeHovered) hoverBg else Color.Transparent)
                            .hoverable(closeInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = closeInteraction, indication = null) {
                                activeSubmenu = -1
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        YaIcon(icon = YaIconId.CloseSmall, size = 18.dp, tint = ink)
                    }
                }

                Spacer(Modifier.height(20.dp))

                // Account block: 48dp avatar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverImage(
                        url = avatarUrl,
                        size = 48.dp,
                        round = true,
                        requestPx = 100,
                        modifier = if (avatarClickable) {
                            Modifier
                                .clip(CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    activeSubmenu = -1
                                    onDismiss()
                                    onOpenAvatar()
                                }
                        } else {
                            Modifier
                        },
                    )
                    Spacer(Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = accountName.ifEmpty { accountLogin.ifEmpty { strings.navProfile } },
                            color = ink,
                            fontSize = 18.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        val sub = if (accountLogin.isNotEmpty() && accountLogin != accountName) accountLogin else ""
                        if (sub.isNotEmpty()) {
                            Text(
                                text = sub,
                                color = subtitleColor,
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))

                // Main menu items of Yandex ID
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    YandexIdVectorRow(
                        icon = YandexIdIcons.HistoryClock,
                        text = strings.listeningHistory,
                        ink = ink,
                        hoverBg = hoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onDismiss()
                            onOpenHistory()
                        },
                    )

                    YandexIdVectorRow(
                        icon = YandexIdIcons.SettingsGear,
                        text = strings.settings,
                        ink = ink,
                        hoverBg = hoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onDismiss()
                            onOpenSettings()
                        },
                    )

                    YandexIdVectorRow(
                        icon = YandexIdIcons.Keyboard,
                        text = strings.hotkeys,
                        ink = ink,
                        hoverBg = hoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onDismiss()
                            onOpenShortcuts()
                        },
                    )

                    YandexIdVectorRow(
                        icon = YandexIdIcons.Language,
                        text = langLabel,
                        ink = ink,
                        hoverBg = hoverBg,
                        active = activeSubmenu == 0,
                        onClick = { activeSubmenu = if (activeSubmenu == 0) -1 else 0 },
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                        .height(1.dp)
                        .background(dividerColor),
                )

                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    YandexIdVectorRow(
                        icon = YandexIdIcons.Sun,
                        text = strings.appearance,
                        ink = ink,
                        hoverBg = hoverBg,
                        active = activeSubmenu == 1,
                        onClick = { activeSubmenu = if (activeSubmenu == 1) -1 else 1 },
                    )

                    YandexIdVectorRow(
                        icon = YandexIdIcons.Logout,
                        text = strings.logout,
                        ink = ink,
                        hoverBg = hoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onDismiss()
                            onLogout()
                        },
                    )
                }
            }

            // Language pop-up submenu (above the language line, like in Yandex ID)
            if (activeSubmenu == 0) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 12.dp, end = 12.dp, bottom = 171.dp)
                        .fillMaxWidth()
                        .shadow(16.dp, subShape, ambientColor = Color(0x44000000), spotColor = Color(0x44000000))
                        .clip(subShape)
                        .background(bgSub)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {},
                ) {
                    YandexIdPickRow(
                        code = "ru",
                        icon = null,
                        text = "Русский",
                        selected = lang != "en",
                        ink = ink,
                        hoverBg = subHoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onSelectLang("ru")
                            onDismiss()
                        },
                    )

                    YandexIdPickRow(
                        code = "en",
                        icon = null,
                        text = "English",
                        selected = lang == "en",
                        ink = ink,
                        hoverBg = subHoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onSelectLang("en")
                            onDismiss()
                        },
                    )
                }
            }

            // Theme pop-up submenu (Always light / Always dark / As in system)
            if (activeSubmenu == 1) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 12.dp, end = 12.dp, bottom = 104.dp)
                        .fillMaxWidth()
                        .shadow(16.dp, subShape, ambientColor = Color(0x44000000), spotColor = Color(0x44000000))
                        .clip(subShape)
                        .background(bgSub)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {},
                ) {
                    YandexIdPickRow(
                        code = null,
                        icon = YandexIdIcons.Sun,
                        text = strings.themeLight,
                        selected = themeMode == com.yawave.app.ui.state.ThemeMode.Light,
                        ink = ink,
                        hoverBg = subHoverBg,
                        onClick = {
                            activeSubmenu = -1
                            if (onSetThemeMode != null) {
                                onSetThemeMode(com.yawave.app.ui.state.ThemeMode.Light)
                            } else if (onSetDarkTheme != null) {
                                onSetDarkTheme(false)
                            } else if (darkTheme) {
                                onToggleTheme()
                            }
                            onDismiss()
                        },
                    )

                    YandexIdPickRow(
                        code = null,
                        icon = YandexIdIcons.Moon,
                        text = strings.themeDark,
                        selected = themeMode == com.yawave.app.ui.state.ThemeMode.Dark,
                        ink = ink,
                        hoverBg = subHoverBg,
                        onClick = {
                            activeSubmenu = -1
                            if (onSetThemeMode != null) {
                                onSetThemeMode(com.yawave.app.ui.state.ThemeMode.Dark)
                            } else if (onSetDarkTheme != null) {
                                onSetDarkTheme(true)
                            } else if (!darkTheme) {
                                onToggleTheme()
                            }
                            onDismiss()
                        },
                    )

                    YandexIdPickRow(
                        code = null,
                        icon = YandexIdIcons.System,
                        text = strings.themeSystem,
                        selected = themeMode == com.yawave.app.ui.state.ThemeMode.System,
                        ink = ink,
                        hoverBg = subHoverBg,
                        onClick = {
                            activeSubmenu = -1
                            onSetThemeMode?.invoke(com.yawave.app.ui.state.ThemeMode.System)
                            onDismiss()
                        },
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun YandexIdVectorRow(
    icon: ImageVector,
    text: String,
    ink: Color,
    hoverBg: Color,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (hovered || active) hoverBg else Color.Transparent)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(
            text = text,
            color = ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun YandexIdPickRow(
    code: String?,
    icon: ImageVector?,
    text: String,
    selected: Boolean,
    ink: Color,
    hoverBg: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected || hovered) hoverBg else Color.Transparent)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (code != null) {
            Text(
                text = code,
                color = Color(0xFF8F8FA3),
                fontSize = 15.sp,
                modifier = Modifier.width(24.dp),
            )
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
        }

        Text(
            text = text,
            color = ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (selected) {
            Spacer(Modifier.width(8.dp))
            YaIcon(icon = YaIconId.Check, size = 18.dp, tint = ink)
        }
    }
}

/**
 * Dropdown popover 'Customize My Wave' (410 dp, as in the original Y.Music).
 */
@Composable
fun WaveTuneDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    settingGroups: List<WaveSettingGroup>,
    selectedSettings: Set<String>,
    onToggleSetting: (String) -> Unit,
    onApply: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onClear: () -> Unit,
    onSelectOption: ((groupIndex: Int, optionIndex: Int) -> Unit)? = null,
    loading: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
    preferAbove: Boolean = true,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    openToRight: Boolean = false,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val shape = RoundedCornerShape(16.dp)
    val popoverBg = colors.backgroundColorPrimaryEnabledPopover
    val popoverBorder = colors.outlineColorPrimaryDisabled
    val desktopPrimaryInk = colors.controlsColorPrimaryTextEnabledVariant
    val desktopSecondaryInk = colors.controlsColorPrimaryTextEnabled
    val isMobile = LocalIsMobileLayout.current || LocalMobileTopBarController.current != null

    if (isMobile) {
        val sheetBg = colors.backgroundColorPrimaryEnabledPopover
        val primaryInk = colors.controlsColorPrimaryTextEnabledVariant
        val secondaryInk = colors.controlsColorPrimaryTextEnabled
        val lightMode = LocalLightMode.current
        YaMobileBottomSheetOverlay(
            expanded = expanded,
            onDismissRequest = onDismiss,
            backgroundColor = sheetBg,
            maxHeightFraction = 0.90f,
            edgeToEdgeContent = true,
        ) {
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val scrollState = rememberScrollState()
            val showTopBlur by remember(scrollState) {
                derivedStateOf { scrollState.value > 2 }
            }
            val showBottomBlur by remember(scrollState) {
                derivedStateOf { scrollState.maxValue > 0 && scrollState.value < scrollState.maxValue - 2 }
            }
            val topBlurFactorState = animateFloatAsState(
                targetValue = if (settingGroups.isNotEmpty() && showTopBlur) 1f else 0f,
                animationSpec = tween(durationMillis = 160),
                label = "waveTuneTopBlur",
            )
            val bottomBlurFactorState = animateFloatAsState(
                targetValue = if (settingGroups.isNotEmpty() && showBottomBlur) 1f else 0f,
                animationSpec = tween(durationMillis = 160),
                label = "waveTuneBottomBlur",
            )

            Box(modifier = Modifier.fillMaxWidth()) {
                if (settingGroups.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 82.dp, bottom = navBottom + 28.dp, start = 20.dp, end = 20.dp)
                            .height(120.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (error != null && !loading) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = error,
                                    color = colors.messageColorErrorTextEnabled,
                                    fontSize = typo.fontSizeLabelS,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (onRetry != null) {
                                    YaPillButton(
                                        text = strings.retry,
                                        height = 34.dp,
                                        onClick = onRetry,
                                    )
                                }
                            }
                        } else {
                            YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .progressiveEdgeBlur(
                                topHeight = 92.dp,
                                bottomHeight = navBottom + 44.dp,
                                topMaxRadius = 20.dp,
                                bottomMaxRadius = 20.dp,
                                enabled = !lightMode,
                                topStrengthProvider = { topBlurFactorState.value },
                                bottomStrengthProvider = { bottomBlurFactorState.value },
                            )
                            .verticalScroll(scrollState)
                            .padding(horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        Spacer(Modifier.height(60.dp))

                        settingGroups.forEachIndexed { groupIdx, group ->
                            val groupHasSelected = group.options.any { !it.any && it.seed in selectedSettings }
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = localizeWaveText(group.name, strings.langCode),
                                    color = secondaryInk,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                )
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    group.options.chunked(2).forEachIndexed { rowIdx, rowOptions ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            rowOptions.forEachIndexed { colIdx, opt ->
                                                val optionIdx = rowIdx * 2 + colIdx
                                                val active = if (opt.any) !groupHasSelected else opt.seed in selectedSettings
                                                val hasImg = !opt.image.isNullOrBlank()
                                                Row(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(44.dp)
                                                        .clip(RoundedCornerShape(22.dp))
                                                        .background(
                                                            if (active) primaryInk else colors.controlsColorSecondaryDefaultEnabled,
                                                        )
                                                        .clickable {
                                                            if (onSelectOption != null) {
                                                                onSelectOption(groupIdx, optionIdx)
                                                            } else {
                                                                onToggleSetting(opt.seed)
                                                                onApply()
                                                            }
                                                        }
                                                        .padding(start = if (hasImg) 8.dp else 14.dp, end = 14.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.Center,
                                                ) {
                                                    if (hasImg) {
                                                        CoverImage(
                                                            url = opt.image,
                                                            size = 26.dp,
                                                            round = true,
                                                            requestPx = 100,
                                                        )
                                                        Spacer(Modifier.width(8.dp))
                                                    }
                                                    Text(
                                                        text = localizeWaveText(opt.name, strings.langCode),
                                                        color = if (active) sheetBg else primaryInk,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            if (rowOptions.size == 1) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val hasSelection = selectedSettings.isNotEmpty()
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .then(
                                    if (hasSelection) {
                                        Modifier.clickable {
                                            onClear()
                                            onApply()
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = strings.reset,
                                color = if (hasSelection) primaryInk else colors.controlsColorPrimaryTextDisabled,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }

                        Spacer(Modifier.height(navBottom + 6.dp))
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0.00f to sheetBg.copy(alpha = if (lightMode) 0.96f else 0.80f),
                                0.65f to sheetBg.copy(alpha = if (lightMode) 0.85f else 0.45f),
                                1.00f to Color.Transparent,
                            ),
                        )
                        .padding(top = 34.dp, bottom = 18.dp, start = 20.dp, end = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.tuneWave,
                        fontFamily = typo.headlineFontFamily,
                        color = primaryInk,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(navBottom + 42.dp)
                        .graphicsLayer { alpha = bottomBlurFactorState.value }
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                0.45f to sheetBg.copy(
                                    alpha = if (lightMode) 0.60f else 0.36f,
                                ),
                                1.00f to sheetBg.copy(
                                    alpha = if (lightMode) 0.92f else 0.72f,
                                ),
                            ),
                        ),
                )
            }
        }
        return
    }

    YaAnchoredPopup(
        expanded = expanded,
        onDismissRequest = onDismiss,
        preferAbove = preferAbove,
        horizontalAlignment = horizontalAlignment,
        openToRight = openToRight,
        gap = if (openToRight) 12.dp else 8.dp,
    ) {
        BoxWithConstraints {
            val popupWidth = (maxWidth - 16.dp).coerceAtLeast(260.dp).coerceAtMost(410.dp)
            val popupMaxHeight = (maxHeight - 24.dp).coerceAtLeast(200.dp).coerceAtMost(480.dp)
            Column(
                modifier = Modifier
                    .width(popupWidth)
                    .heightIn(max = popupMaxHeight)
                    .shadow(20.dp, shape, ambientColor = Color(0x88000000), spotColor = Color(0x88000000))
                    .clip(shape)
                    .background(popoverBg)
                    .border(1.dp, popoverBorder, shape)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
            Text(
                text = strings.tuneWave,
                fontFamily = typo.headlineFontFamily,
                color = desktopPrimaryInk,
                fontSize = typo.fontSizeHeadlineXs,
                fontWeight = FontWeight.Bold,
            )

            if (settingGroups.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                    if (error != null && !loading) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = error,
                                color = colors.messageColorErrorTextEnabled,
                                fontSize = typo.fontSizeLabelS,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )

                            if (onRetry != null) {
                                YaPillButton(
                                    text = strings.retry,
                                    height = 32.dp,
                                    onClick = onRetry,
                                )
                            }
                        }
                    } else {
                        YaSpinner(color = colors.controlsColorPrimaryDefaultEnabled)
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    settingGroups.forEachIndexed { groupIdx, group ->
                        val groupHasSelected = group.options.any { !it.any && it.seed in selectedSettings }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = localizeWaveText(group.name, strings.langCode),
                                color = desktopSecondaryInk,
                                fontSize = typo.fontSizeLabelS,
                                fontWeight = FontWeight.Normal,
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.options.chunked(2).forEachIndexed { rowIdx, rowOptions ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        rowOptions.forEachIndexed { colIdx, opt ->
                                            val optionIdx = rowIdx * 2 + colIdx
                                            val active = if (opt.any) !groupHasSelected else opt.seed in selectedSettings
                                            val chipInteraction = remember { MutableInteractionSource() }
                                            val chipHovered by chipInteraction.collectIsHoveredAsState()
                                            val hasImg = !opt.image.isNullOrBlank()

                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(36.dp)
                                                    .clip(RoundedCornerShape(18.dp))
                                                    .background(
                                                        when {
                                                            active -> desktopPrimaryInk
                                                            chipHovered -> colors.controlsColorSecondaryDefaultHovered
                                                            else -> colors.controlsColorSecondaryDefaultEnabled
                                                        },
                                                    )
                                                    .hoverable(chipInteraction)
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .clickable(
                                                        interactionSource = chipInteraction,
                                                        indication = null,
                                                    ) {
                                                        if (onSelectOption != null) {
                                                            onSelectOption(groupIdx, optionIdx)
                                                        } else {
                                                            onToggleSetting(opt.seed)
                                                            onApply()
                                                        }
                                                    }
                                                    .padding(start = if (hasImg) 6.dp else 14.dp, end = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                if (hasImg) {
                                                    CoverImage(
                                                        url = opt.image,
                                                        size = 24.dp,
                                                        round = true,
                                                        requestPx = 100,
                                                    )
                                                }

                                                Text(
                                                    text = localizeWaveText(opt.name, strings.langCode),
                                                    color = if (active) popoverBg else desktopPrimaryInk,
                                                    fontSize = typo.fontSizeLabelM,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }

                                        if (rowOptions.size == 1) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

/**
 * Shared mobile bottom-sheet content for track context menus (used by both
 * [TrackDropdownMenu] and [com.yawave.app.ui.screens.ModalOverlay] `ActiveModal.TrackMenu`).
 */
@Composable
fun MobileTrackMenuSheetContent(
    track: Track,
    expanded: Boolean,
    liked: Boolean,
    disliked: Boolean,
    isCurrent: Boolean,
    ownPlaylists: List<Playlist>,
    onDismiss: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleDislike: (() -> Unit)? = null,
    onStartWave: (() -> Unit)? = null,
    onPlayNext: () -> Unit,
    onAppendToQueue: () -> Unit,
    onOpenQueue: (() -> Unit)? = null,
    onOpenLyrics: (() -> Unit)? = null,
    onAddToPlaylist: (Playlist) -> Unit,
    onCreatePlaylist: () -> Unit,
    onShare: (() -> Unit)? = null,
    onOpenAlbum: (() -> Unit)? = null,
    onOpenArtist: (String) -> Unit,
    onOpenTrackAbout: (() -> Unit)? = null,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false,
    onDownloadTrack: (() -> Unit)? = null,
    onRemoveDownloadedTrack: (() -> Unit)? = null,
    onReplaceTrackAudio: (() -> Unit)? = null,
    onRemoveLocalAudio: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    fullscreenPlayerSwitchLabel: String? = null,
    onToggleFullscreenPlayerVersion: (() -> Unit)? = null,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val primaryInk = colors.controlsColorPrimaryTextEnabledVariant
    val secondaryInk = colors.controlsColorPrimaryTextEnabled
    val artists = remember(track.id, track.artistList) { navigableTrackArtists(track) }
    val primaryArtist = artists.firstOrNull()
    val coverLoader = LocalArtistCoverLoader.current
    var resolvedArtistCover by remember(track.id, primaryArtist?.id, primaryArtist?.cover) {
        mutableStateOf(primaryArtist?.cover?.takeIf { it.isNotBlank() })
    }
    LaunchedEffect(expanded, primaryArtist?.id, primaryArtist?.cover, coverLoader) {
        if (!expanded) return@LaunchedEffect
        val direct = primaryArtist?.cover?.takeIf { it.isNotBlank() }
        if (direct != null) {
            resolvedArtistCover = direct
            return@LaunchedEffect
        }
        val artistId = primaryArtist?.id?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val loaded = coverLoader?.invoke(artistId)?.takeIf { it.isNotBlank() }
        if (loaded != null) {
            resolvedArtistCover = loaded
        }
    }

    var playlistSubmenuOpen by remember(expanded, track.id) { mutableStateOf(false) }
    var headerArtistPickerOpen by remember(expanded, track.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 6.dp)
            .padding(bottom = 18.dp),
    ) {
        // Track Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .then(
                        if (onOpenAlbum != null && !track.albumId.isNullOrBlank()) {
                            Modifier.clickable {
                                onOpenAlbum()
                                onDismiss()
                            }
                        } else {
                            Modifier
                        },
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(url = track.cover, size = 56.dp, cornerRadius = 10.dp, requestPx = 180)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = track.title,
                            fontFamily = typo.headlineFontFamily,
                            color = primaryInk,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (track.explicit) {
                            ExplicitMark(tint = secondaryInk)
                        }
                    }
                    if (track.durationMs > 0L) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = Fmt.mmSs(track.durationMs),
                            color = secondaryInk,
                            fontSize = 13.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (onShare != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable {
                            onDismiss()
                            onShare()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = YaIconId.Share,
                        size = 20.dp,
                        tint = primaryInk,
                        contentDescription = strings.share,
                    )
                }
            }
        }

        // Artist Row
        val artistDisplayName = track.artists.ifBlank { artists.joinToString(", ") { it.name } }
        if (artistDisplayName.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .then(
                        if (artists.isNotEmpty()) {
                            Modifier.clickable {
                                if (artists.size > 1) {
                                    headerArtistPickerOpen = true
                                } else {
                                    onOpenArtist(artists.first().id)
                                    onDismiss()
                                }
                            }
                        } else {
                            Modifier
                        },
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(
                    url = resolvedArtistCover ?: track.cover,
                    size = 32.dp,
                    round = true,
                    requestPx = 120,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = artistDisplayName,
                    color = primaryInk,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (artists.size > 1) {
                    Spacer(Modifier.width(6.dp))
                    YaIcon(
                        icon = YaIconId.ArrowRightSmall,
                        size = 16.dp,
                        tint = secondaryInk,
                    )
                }
            }
            if (artists.size > 1) {
                ArtistPickerMenu(
                    artists = artists,
                    expanded = headerArtistPickerOpen,
                    onDismiss = { headerArtistPickerOpen = false },
                    onSelectArtist = { artistId ->
                        headerArtistPickerOpen = false
                        onOpenArtist(artistId)
                        onDismiss()
                    },
                )
            }
        }

        // "Моя волна по треку" Gradient Banner Card
        if (onStartWave != null) {
            Spacer(Modifier.height(14.dp))
            val bannerShape = RoundedCornerShape(14.dp)
            val isWinter = YaWaveTheme.isNewYearTheme
            val bannerBgStops = if (isWinter && isDark) {
                listOf(
                    Color(0xFF122D48),
                    lerp(Color(0xFF1E4F7A), colors.controlsColorPrimaryDefaultEnabled, 0.16f),
                    Color(0xFF122D48),
                )
            } else if (isDark) {
                listOf(
                    Color(0xFF2B223C),
                    lerp(Color(0xFF42305A), colors.controlsColorPrimaryDefaultEnabled, 0.16f),
                    Color(0xFF282036),
                )
            } else {
                listOf(
                    colors.controlsColorSecondaryDefaultEnabled,
                    colors.controlsColorPrimaryDefaultEnabled.copy(alpha = 0.18f),
                    colors.controlsColorSecondaryDefaultEnabled,
                )
            }
            val bannerBorder = if (isDark) Color.White.copy(alpha = 0.12f) else colors.outlineColorPrimaryDisabled
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .clip(bannerShape)
                    .background(Brush.horizontalGradient(bannerBgStops))
                    .border(1.dp, bannerBorder, bannerShape)
                    .clickable {
                        onDismiss()
                        onStartWave()
                    }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = strings.myWaveByTrack,
                        color = secondaryInk,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        YaIcon(icon = YaIconId.PlaySmall, size = 12.dp, tint = primaryInk)
                        Text(
                            text = track.title,
                            fontFamily = typo.headlineFontFamily,
                            color = primaryInk,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
        }

        // 4 Circular Quick Action Buttons Row
        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Top,
        ) {
            MobileTrackSheetQuickAction(
                icon = if (liked) YaIconId.Liked else YaIconId.Like,
                iconTint = if (liked) Color(0xFFFF3B30) else primaryInk,
                label = if (liked) strings.unlike else strings.like,
                modifier = Modifier.weight(1f),
                onClick = {
                    onToggleLike()
                    onDismiss()
                },
            )
            if (onToggleDislike != null) {
                MobileTrackSheetQuickAction(
                    icon = if (disliked) YaIconId.Disliked else YaIconId.Dislike,
                    iconTint = primaryInk,
                    label = strings.dislike,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onToggleDislike()
                        onDismiss()
                    },
                )
            }
            if (onDownloadTrack != null || onRemoveDownloadedTrack != null) {
                MobileTrackSheetQuickAction(
                    icon = if (isDownloaded) YaIconId.BucketSmall else YaIconId.DownloadSmall,
                    iconTint = primaryInk,
                    label = when {
                        isDownloading -> strings.offlineDownloading
                        isDownloaded -> strings.offlineRemoveTrack
                        else -> strings.offlineDownloadTrack
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !isDownloading,
                    onClick = {
                        onDismiss()
                        if (isDownloaded) {
                            onRemoveDownloadedTrack?.invoke()
                        } else {
                            onDownloadTrack?.invoke()
                        }
                    },
                )
            }
            if (onOpenTrackAbout != null) {
                MobileTrackSheetQuickAction(
                    icon = YaIconId.Info,
                    iconTint = primaryInk,
                    label = strings.aboutTrack,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onDismiss()
                        onOpenTrackAbout()
                    },
                )
            }
        }

        // Action List Items
        Spacer(Modifier.height(16.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onReplaceTrackAudio != null) {
                YaDropdownMenuItem(
                    text = strings.replaceTrackAudio,
                    icon = YaIconId.DownloadSmall,
                    onClick = {
                        onDismiss()
                        onReplaceTrackAudio()
                    },
                )
            }
            MenuSubmenuItem(
                text = strings.addToPlaylist,
                icon = YaIconId.AddToPlaylist,
                expanded = playlistSubmenuOpen,
                onToggle = { playlistSubmenuOpen = !playlistSubmenuOpen },
                onHoverOpen = { playlistSubmenuOpen = true },
            ) {
                YaDropdownMenuItem(
                    text = strings.createPlaylist,
                    icon = YaIconId.Add,
                    onClick = {
                        playlistSubmenuOpen = false
                        onDismiss()
                        onCreatePlaylist()
                    },
                )
                PlaylistPickerMenuItems(
                    ownPlaylists = ownPlaylists,
                    onSelect = { pl ->
                        playlistSubmenuOpen = false
                        onAddToPlaylist(pl)
                        onDismiss()
                    },
                )
            }

            YaDropdownMenuItem(
                text = strings.playNext,
                icon = YaIconId.PlayNext,
                onClick = {
                    onPlayNext()
                    onDismiss()
                },
            )

            YaDropdownMenuItem(
                text = strings.addToQueueEnd,
                icon = YaIconId.PlayLast,
                onClick = {
                    onAppendToQueue()
                    onDismiss()
                },
            )

            if (isCurrent && onOpenLyrics != null) {
                YaDropdownMenuItem(
                    text = strings.showLyrics,
                    icon = YaIconId.Lyrics,
                    onClick = {
                        onOpenLyrics()
                        onDismiss()
                    },
                )
            }

            if (isCurrent && onOpenQueue != null) {
                YaDropdownMenuItem(
                    text = strings.openQueue,
                    icon = YaIconId.Queue,
                    onClick = {
                        onOpenQueue()
                        onDismiss()
                    },
                )
            }

            if (onRemoveFromPlaylist != null) {
                YaDropdownMenuItem(
                    text = strings.removeFromCollection,
                    icon = YaIconId.BucketSmall,
                    onClick = {
                        onRemoveFromPlaylist()
                        onDismiss()
                    },
                )
            }

            if (artistDisplayName.isBlank() && artists.isNotEmpty()) {
                YaDropdownMenuItem(
                    text = strings.goToArtist,
                    icon = YaIconId.Artist,
                    onClick = {
                        onOpenArtist(artists.first().id)
                        onDismiss()
                    },
                )
            }

            if (onRemoveLocalAudio != null && com.yawave.app.network.LocalAudioReplacements.hasLocalAudio(track.id)) {
                YaDropdownMenuItem(
                    text = strings.removeLocalReplacement,
                    icon = YaIconId.Dislike,
                    onClick = {
                        onDismiss()
                        onRemoveLocalAudio()
                    },
                )
            }

            if (fullscreenPlayerSwitchLabel != null && onToggleFullscreenPlayerVersion != null) {
                YaMenuDivider()
                YaDropdownMenuItem(
                    text = fullscreenPlayerSwitchLabel,
                    icon = YaIconId.Fullscreen,
                    onClick = {
                        onDismiss()
                        onToggleFullscreenPlayerVersion()
                    },
                )
            }
        }
    }
}

@Composable
private fun MobileTrackSheetQuickAction(
    icon: YaIconId,
    iconTint: Color,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val circleBg = if (YaWaveTheme.isDark) {
        Color.White.copy(alpha = 0.09f)
    } else {
        colors.controlsColorSecondaryDefaultEnabled
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(circleBg),
            contentAlignment = Alignment.Center,
        ) {
            YaIcon(icon = icon, size = 24.dp, tint = iconTint)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            color = colors.controlsColorPrimaryTextEnabledVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

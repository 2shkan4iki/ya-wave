package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.yawave.app.network.ApiLinks
import com.yawave.app.network.ApiTarget
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.CoverImage
import com.yawave.app.ui.components.ExplicitMark
import com.yawave.app.ui.components.LocalTrackMenuCallbacks
import com.yawave.app.ui.components.TrackDropdownMenu
import com.yawave.app.ui.components.YaIcon
import com.yawave.app.ui.components.YaSwitch
import com.yawave.app.ui.components.resolveCoverUrl
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.state.PlayerSidePanel
import com.yawave.app.ui.state.PlayerUiState
import com.yawave.app.ui.state.RepeatMode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class SleepTimerSheetAction { Start, Stop }

internal fun resolveSleepTimerButtonAction(
    isActive: Boolean,
    edited: Boolean,
): SleepTimerSheetAction = if (isActive && !edited) SleepTimerSheetAction.Stop else SleepTimerSheetAction.Start

internal fun sleepTimerMinutesFromAngle(angleDegFromTop: Float): Int {
    val normalized = ((angleDegFromTop % 360f) + 360f) % 360f
    val rawMinutes = (normalized / 360f) * 60f
    val snapped = ((rawMinutes / 5f).roundToInt() * 5).coerceIn(5, 60)
    return if (snapped == 60) 60 else snapped
}

internal fun formatSleepTimerCountdown(remainingSec: Int): String {
    val clamped = remainingSec.coerceAtLeast(0)
    val mins = clamped / 60
    val secs = clamped % 60
    return "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
}

internal fun formatSpacedNumber(value: Long): String {
    val s = value.toString()
    if (s.length <= 3) return s
    val sb = StringBuilder(s.length + s.length / 3)
    val firstGroup = s.length % 3
    for (i in s.indices) {
        if (i > 0 && (i - firstGroup) % 3 == 0) sb.append(' ')
        sb.append(s[i])
    }
    return sb.toString()
}

@Composable
internal fun MobileFullscreenPlayerView(
    player: PlayerUiState,
    bgColor: Color,
    coverScale: Float,
    displayProgress: Float,
    displayPositionSec: Float,
    likedTrackIds: Set<String>,
    dislikedTrackIds: Set<String>,
    likedArtistIds: Set<String>,
    ownPlaylists: List<Playlist>,
    onDragProgress: (Float) -> Unit,
    onCommitSeek: () -> Unit,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onToggleLike: (Track) -> Unit,
    onToggleDislike: (Track) -> Unit,
    onToggleLikeArtist: (String, String) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSidePanel: (PlayerSidePanel) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onArtistClick: (String) -> Unit,
    onStartTrackWave: (Track) -> Unit,
    onAddToPlaylist: (Track, Playlist) -> Unit,
    onCreatePlaylist: () -> Unit,
    onOpenSoundSettings: () -> Unit,
    onOpenTrackAbout: (Track) -> Unit,
    onShareTrack: (Track) -> Unit,
    onStartSleepTimer: (Int, Boolean) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onFetchArtistBrief: suspend (String) -> ArtistFull?,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val track = player.currentTrack
    val isLiked = track != null && track.id in likedTrackIds
    val isDisliked = track != null && track.id in dislikedTrackIds
    var trackMenuOpen by remember(track?.id) { mutableStateOf(false) }
    var sleepTimerSheetOpen by remember { mutableStateOf(false) }
    val trackMenuCallbacks = LocalTrackMenuCallbacks.current
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val miniPlayerThresholdPx = with(density) { 420.dp.roundToPx() }
    val showStickyMiniPlayer by remember(miniPlayerThresholdPx, player.sidePanel) {
        derivedStateOf {
            player.sidePanel == PlayerSidePanel.None && scrollState.value > miniPlayerThresholdPx
        }
    }

    val trackArtists = remember(track?.id) {
        track?.allArtists()?.filter { it.id.isNotBlank() }.orEmpty()
    }
    val artistCache = remember { mutableStateMapOf<String, ArtistFull>() }
    LaunchedEffect(track?.id, trackArtists) {
        trackArtists.take(4).forEach { artist ->
            if (artist.id !in artistCache) {
                val loaded = onFetchArtistBrief(artist.id)
                if (loaded != null) {
                    artistCache[artist.id] = loaded
                }
            }
        }
    }

    val isSleepTimerActive = player.sleepTimerEndOfTrack || player.sleepTimerRemainingSec != null

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Sticky Top Bar: Chevron Down | Source Context Title | Queue
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            if (player.sidePanel != PlayerSidePanel.None) {
                                onSelectSidePanel(player.sidePanel)
                            } else {
                                onClose()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(icon = YaIconId.ArrowDown, size = 22.dp, tint = Color.White.copy(alpha = 0.85f))
                }
                Text(
                    text = player.sourceTitle.ifBlank { player.sourceHeader.ifBlank { strings.nowPlaying } },
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = typo.fontSizeLabelM,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    textAlign = TextAlign.Center,
                )
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            if (player.sidePanel == PlayerSidePanel.Queue) Color.White.copy(alpha = 0.22f)
                            else Color.Transparent,
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onSelectSidePanel(PlayerSidePanel.Queue) },
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(icon = YaIconId.Queue, size = 21.dp, tint = Color.White.copy(alpha = 0.88f))
                }
            }

            // Main Content: Queue / Lyrics / Scrollable Player
            AnimatedContent(
                targetState = player.sidePanel,
                transitionSpec = {
                    (fadeIn(tween(220, easing = FastOutSlowInEasing)) + scaleIn(tween(220, easing = FastOutSlowInEasing), initialScale = 0.97f))
                        .togetherWith(fadeOut(tween(140, easing = FastOutSlowInEasing)))
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "mobileFullscreenSidePanel",
            ) { side ->
                when (side) {
                    PlayerSidePanel.Queue -> {
                        FullscreenQueuePanel(
                            player = player,
                            likedTrackIds = likedTrackIds,
                            onTogglePlay = onTogglePlay,
                            onToggleLike = onToggleLike,
                            onSelectQueueIndex = onSelectQueueIndex,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }

                    PlayerSidePanel.Lyrics -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.White.copy(alpha = 0.08f)),
                        ) {
                            SyncedLyricsPanel(
                                lyrics = player.lyrics,
                                lyricsLoading = player.lyricsLoading,
                                trackId = track?.id,
                                positionSec = player.positionSec,
                                durationSec = player.durationSec,
                                isPlaying = player.isPlaying,
                                bgColor = bgColor,
                                upperVisible = true,
                                onSeekSec = { targetSec ->
                                    if (player.durationSec > 0f) {
                                        onSeek((targetSec / player.durationSec).coerceIn(0f, 1f))
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .padding(horizontal = 20.dp)
                                .padding(top = 6.dp, bottom = 96.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // 1. Large square cover art
                            Box(
                                modifier = Modifier
                                    .widthIn(max = 360.dp)
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .scale(coverScale)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.White.copy(alpha = 0.06f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                val coverUrl = resolveCoverUrl(track?.cover, 800)
                                if (coverUrl != null) {
                                    AsyncImage(
                                        model = coverUrl,
                                        contentDescription = track?.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    YaIcon(icon = YaIconId.Note, size = 64.dp, tint = Color.White.copy(alpha = 0.35f))
                                }
                            }

                            Spacer(Modifier.height(22.dp))

                            // 2. Overlapping artist avatars + Title/Artist + Share + More
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (trackArtists.isNotEmpty()) {
                                    OverlappingArtistAvatars(
                                        artists = trackArtists.take(2),
                                        artistCache = artistCache,
                                        onArtistClick = { artistId ->
                                            onClose()
                                            onArtistClick(artistId)
                                        },
                                    )
                                    Spacer(Modifier.width(12.dp))
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = track?.title ?: "",
                                            fontFamily = typo.headlineFontFamily,
                                            color = Color.White,
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .weight(1f, fill = false)
                                                .then(if (track != null) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                                                .clickable(enabled = track != null) {
                                                    val albumId = track?.albumId
                                                    onClose()
                                                    onOpenAlbum(
                                                        if (!albumId.isNullOrBlank()) ApiTarget.album(albumId) else "",
                                                        track?.albumTitle.orEmpty(),
                                                    )
                                                },
                                        )
                                        if (track?.explicit == true) {
                                            ExplicitMark(tint = Color.White.copy(alpha = 0.7f))
                                        }
                                    }
                                    Text(
                                        text = track?.artists ?: "",
                                        color = Color.White.copy(alpha = 0.62f),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .then(if (!trackArtists.firstOrNull()?.id.isNullOrBlank()) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                                            .clickable(enabled = trackArtists.isNotEmpty()) {
                                                val artistId = trackArtists.firstOrNull()?.id
                                                if (!artistId.isNullOrBlank()) {
                                                    onClose()
                                                    onArtistClick(artistId)
                                                }
                                            },
                                    )
                                }

                                PosterRoundButton(
                                    icon = YaIconId.Share,
                                    size = 38.dp,
                                    iconSize = 20.dp,
                                    tint = Color.White.copy(alpha = 0.8f),
                                    onClick = { track?.let(onShareTrack) },
                                )
                                Box {
                                    PosterRoundButton(
                                        icon = YaIconId.More,
                                        size = 38.dp,
                                        iconSize = 20.dp,
                                        tint = Color.White.copy(alpha = 0.8f),
                                        onClick = { if (track != null) trackMenuOpen = true },
                                    )
                                    if (track != null && trackMenuCallbacks != null) {
                                        TrackDropdownMenu(
                                            track = track,
                                            expanded = trackMenuOpen,
                                            onDismiss = { trackMenuOpen = false },
                                            callbacks = trackMenuCallbacks,
                                            preferAbove = true,
                                            horizontalAlignment = Alignment.End,
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(16.dp))

                            // 3. Seek bar with timestamps
                            FullscreenSeekBar(
                                progress = displayProgress,
                                positionSec = displayPositionSec,
                                durationSec = player.durationSec,
                                accentColor = Color.White,
                                onDragProgress = onDragProgress,
                                onCommitSeek = onCommitSeek,
                                showTimesAlways = true,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Spacer(Modifier.height(14.dp))

                            // 4. Main transport row: Dislike | Prev | Play/Pause | Next | Like
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PosterRoundButton(
                                    icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                                    size = 44.dp,
                                    iconSize = 22.dp,
                                    tint = if (isDisliked) Color.White else Color.White.copy(alpha = 0.72f),
                                    onClick = { track?.let(onToggleDislike) },
                                )
                                PosterRoundButton(
                                    icon = YaIconId.PrevSmall,
                                    size = 46.dp,
                                    iconSize = 24.dp,
                                    tint = Color.White,
                                    onClick = onPrev,
                                )
                                val mobilePlayInteraction = remember { MutableInteractionSource() }
                                val mobilePlayPressed by mobilePlayInteraction.collectIsPressedAsState()
                                val mobilePlayScale by animateFloatAsState(
                                    targetValue = if (mobilePlayPressed) 0.92f else 1f,
                                    animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                                )
                                Box(
                                    modifier = Modifier
                                        .size(68.dp)
                                        .scale(mobilePlayScale)
                                        .clip(CircleShape)
                                        .background(colors.controlsColorPrimaryDefaultEnabled)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(
                                            interactionSource = mobilePlayInteraction,
                                            indication = null,
                                            onClick = onTogglePlay,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    AnimatedContent(
                                        targetState = player.isPlaying,
                                        transitionSpec = {
                                            (fadeIn(tween(180, easing = FastOutSlowInEasing)) + scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.72f))
                                                .togetherWith(
                                                    fadeOut(tween(140, easing = FastOutSlowInEasing)) + scaleOut(tween(140, easing = FastOutSlowInEasing), targetScale = 0.72f),
                                                )
                                        },
                                        label = "mobileFullscreenPlayPauseIcon",
                                    ) { playing ->
                                        YaIcon(
                                            icon = if (playing) YaIconId.PauseBig else YaIconId.PlayBig,
                                            size = 30.dp,
                                            tint = colors.controlsColorPrimaryOnDefaultEnabled,
                                        )
                                    }
                                }
                                PosterRoundButton(
                                    icon = YaIconId.NextSmall,
                                    size = 46.dp,
                                    iconSize = 24.dp,
                                    tint = Color.White,
                                    onClick = onNext,
                                )
                                PosterRoundButton(
                                    icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                                    size = 44.dp,
                                    iconSize = 22.dp,
                                    tint = if (isLiked) Color(0xFFFF3B30) else Color.White.copy(alpha = 0.85f),
                                    onClick = { track?.let(onToggleLike) },
                                )
                            }

                            Spacer(Modifier.height(22.dp))

                            // 5. Secondary pill buttons: Repeat | Lyrics | Shuffle
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MobilePlayerPillButton(
                                    active = player.repeatMode != RepeatMode.Off,
                                    onClick = onCycleRepeat,
                                ) {
                                    YaIcon(
                                        icon = if (player.repeatMode == RepeatMode.One) YaIconId.RepeatOneSmall else YaIconId.RepeatSmall,
                                        size = 20.dp,
                                        tint = if (player.repeatMode != RepeatMode.Off) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.75f),
                                    )
                                }
                                MobilePlayerPillButton(
                                    active = player.sidePanel == PlayerSidePanel.Lyrics,
                                    onClick = { onSelectSidePanel(PlayerSidePanel.Lyrics) },
                                ) {
                                    YaIcon(
                                        icon = YaIconId.Lyrics,
                                        size = 22.dp,
                                        tint = Color.White.copy(alpha = 0.85f),
                                    )
                                }
                                MobilePlayerPillButton(
                                    active = player.shuffle && !player.isWaveQueue,
                                    enabled = !player.isWaveQueue,
                                    onClick = onToggleShuffle,
                                ) {
                                    YaIcon(
                                        icon = YaIconId.ShuffleSmall,
                                        size = 20.dp,
                                        tint = when {
                                            player.isWaveQueue -> Color.White.copy(alpha = 0.30f)
                                            player.shuffle -> colors.controlsColorPrimaryDefaultEnabled
                                            else -> Color.White.copy(alpha = 0.75f)
                                        },
                                    )
                                }
                            }

                            // 6. "Моя волна по треку" Banner
                            if (track != null) {
                                Spacer(Modifier.height(26.dp))
                                TrackWaveBannerCard(
                                    trackTitle = track.title,
                                    accentColor = colors.controlsColorPrimaryDefaultEnabled,
                                    onClick = { onStartTrackWave(track) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            // 7. Artist Cards Horizontal Carousel
                            if (trackArtists.isNotEmpty()) {
                                Spacer(Modifier.height(22.dp))
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    items(trackArtists, key = { it.id }) { artist ->
                                        val full = artistCache[artist.id]
                                        MobilePlayerArtistCard(
                                            artist = artist,
                                            full = full,
                                            isLiked = artist.id in likedArtistIds,
                                            onToggleLike = { onToggleLikeArtist(artist.id, artist.name) },
                                            onOpenArtist = {
                                                onClose()
                                                onArtistClick(artist.id)
                                            },
                                        )
                                    }
                                }
                            }

                            // 8. "Добавить в плейлист >" Section
                            if (track != null) {
                                Spacer(Modifier.height(26.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable(onClick = onCreatePlaylist)
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = strings.addToPlaylist,
                                        fontFamily = typo.headlineFontFamily,
                                        color = Color.White,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    YaIcon(
                                        icon = YaIconId.ArrowRightSmall,
                                        size = 16.dp,
                                        tint = Color.White.copy(alpha = 0.75f),
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                if (ownPlaylists.isEmpty()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = 0.06f))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable(onClick = onCreatePlaylist)
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color.White.copy(alpha = 0.10f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            YaIcon(icon = YaIconId.Add, size = 20.dp, tint = Color.White)
                                        }
                                        Text(
                                            text = strings.createPlaylist,
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        ownPlaylists.take(5).forEach { playlist ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .clickable { onAddToPlaylist(track, playlist) }
                                                    .padding(vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                CoverImage(
                                                    url = playlist.covers.firstOrNull(),
                                                    size = 48.dp,
                                                    cornerRadius = 10.dp,
                                                    requestPx = 150,
                                                )
                                                Spacer(Modifier.width(12.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = playlist.title,
                                                        color = Color.White,
                                                        fontSize = 15.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    if (playlist.trackCount > 0L) {
                                                        Text(
                                                            text = Fmt.tracksWord(playlist.trackCount),
                                                            color = Color.White.copy(alpha = 0.55f),
                                                            fontSize = 13.sp,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .size(36.dp)
                                                        .clip(CircleShape)
                                                        .pointerHoverIcon(PointerIcon.Hand)
                                                        .clickable { onAddToPlaylist(track, playlist) },
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    YaIcon(
                                                        icon = YaIconId.Add,
                                                        size = 20.dp,
                                                        tint = Color.White.copy(alpha = 0.8f),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // 9. Bottom Utility Pills Row: Sleep Timer | Equalizer/Sound | Info/Check
                            Spacer(Modifier.height(26.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MobilePlayerPillButton(
                                    active = isSleepTimerActive,
                                    width = if (player.sleepTimerRemainingSec != null) 96.dp else 80.dp,
                                    height = 46.dp,
                                    onClick = { sleepTimerSheetOpen = true },
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        StopwatchIcon(
                                            tint = if (isSleepTimerActive) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.8f),
                                            size = 20.dp,
                                        )
                                        val rem = player.sleepTimerRemainingSec
                                        if (rem != null) {
                                            Text(
                                                text = formatSleepTimerCountdown(rem),
                                                color = colors.controlsColorPrimaryDefaultEnabled,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                                MobilePlayerPillButton(
                                    active = false,
                                    width = 80.dp,
                                    height = 46.dp,
                                    onClick = onOpenSoundSettings,
                                ) {
                                    EqualizerSlidersIcon(
                                        tint = Color.White.copy(alpha = 0.8f),
                                        size = 20.dp,
                                    )
                                }
                                MobilePlayerPillButton(
                                    active = false,
                                    width = 80.dp,
                                    height = 46.dp,
                                    onClick = { track?.let(onOpenTrackAbout) },
                                ) {
                                    YaIcon(
                                        icon = YaIconId.Check,
                                        size = 20.dp,
                                        tint = if (isLiked) colors.controlsColorPrimaryDefaultEnabled else Color.White.copy(alpha = 0.8f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Sticky Bottom Mini-Player when scrolled down
        AnimatedVisibility(
            visible = showStickyMiniPlayer && track != null,
            enter = slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (track != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xEB1E1E20))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            coroutineScope.launch { scrollState.animateScrollTo(0) }
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CoverImage(
                        url = track.cover,
                        size = 42.dp,
                        cornerRadius = 8.dp,
                        requestPx = 120,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = track.title,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (track.explicit) {
                                ExplicitMark(tint = Color.White.copy(alpha = 0.6f))
                            }
                        }
                        Text(
                            text = track.artists,
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    PosterRoundButton(
                        icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                        size = 36.dp,
                        iconSize = 19.dp,
                        tint = if (isLiked) Color(0xFFFF3B30) else Color.White.copy(alpha = 0.85f),
                        onClick = { onToggleLike(track) },
                    )
                    PosterRoundButton(
                        icon = if (player.isPlaying) YaIconId.PauseSmall else YaIconId.PlaySmall,
                        size = 36.dp,
                        iconSize = 20.dp,
                        tint = Color.White,
                        onClick = onTogglePlay,
                    )
                }
            }
        }

        // Sleep Timer Bottom Sheet Overlay
        AnimatedVisibility(
            visible = sleepTimerSheetOpen,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize(),
        ) {
            SleepTimerBottomSheet(
                endOfTrackActive = player.sleepTimerEndOfTrack,
                remainingSec = player.sleepTimerRemainingSec,
                onStart = { minutes, endOfTrack ->
                    onStartSleepTimer(minutes, endOfTrack)
                    sleepTimerSheetOpen = false
                },
                onCancel = {
                    onCancelSleepTimer()
                    sleepTimerSheetOpen = false
                },
                onDismiss = { sleepTimerSheetOpen = false },
            )
        }
    }
}

@Composable
private fun OverlappingArtistAvatars(
    artists: List<Named>,
    artistCache: Map<String, ArtistFull>,
    onArtistClick: (String) -> Unit,
) {
    val avatarSize = 40.dp
    val overlap = 12.dp
    val totalWidth = avatarSize + (avatarSize - overlap) * (artists.size - 1).coerceAtLeast(0)
    Box(
        modifier = Modifier
            .width(totalWidth)
            .height(avatarSize),
    ) {
        artists.forEachIndexed { idx, artist ->
            val coverUrl = artist.cover?.takeIf { it.isNotBlank() } ?: artistCache[artist.id]?.cover
            Box(
                modifier = Modifier
                    .offset(x = (avatarSize - overlap) * idx)
                    .size(avatarSize)
                    .clip(CircleShape)
                    .background(Color(0xFF2C2C2E))
                    .border(1.5.dp, Color(0xFF141414), CircleShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onArtistClick(artist.id) },
                contentAlignment = Alignment.Center,
            ) {
                val resolved = resolveCoverUrl(coverUrl, 120)
                if (resolved != null) {
                    AsyncImage(
                        model = resolved,
                        contentDescription = artist.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = artist.name.take(1).uppercase(),
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun MobilePlayerPillButton(
    active: Boolean,
    enabled: Boolean = true,
    width: Dp = 76.dp,
    height: Dp = 42.dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(height / 2)
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(shape)
            .background(Color.White.copy(alpha = if (active) 0.18f else 0.08f))
            .then(
                if (enabled) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun TrackWaveBannerCard(
    trackTitle: String,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .height(72.dp)
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        Color(0xFF232328),
                        accentColor.copy(alpha = 0.24f),
                        Color(0xFF28282E),
                    ),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = strings.myWaveByTrack,
                color = Color.White.copy(alpha = 0.82f),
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
                YaIcon(icon = YaIconId.PlaySmall, size = 14.dp, tint = Color.White)
                Text(
                    text = trackTitle,
                    fontFamily = typo.headlineFontFamily,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MobilePlayerArtistCard(
    artist: Named,
    full: ArtistFull?,
    isLiked: Boolean,
    onToggleLike: () -> Unit,
    onOpenArtist: () -> Unit,
) {
    val strings = LocalStrings.current
    val typo = YaWaveTheme.typography
    val shape = RoundedCornerShape(22.dp)
    val coverUrl = resolveCoverUrl(full?.cover ?: artist.cover, 600)

    Box(
        modifier = Modifier
            .width(300.dp)
            .height(330.dp)
            .clip(shape)
            .background(Color(0xFF242428))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onOpenArtist),
    ) {
        if (coverUrl != null) {
            AsyncImage(
                model = coverUrl,
                contentDescription = artist.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.45f to Color.Black.copy(alpha = 0.18f),
                        1.0f to Color.Black.copy(alpha = 0.82f),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = full?.name?.ifBlank { artist.name } ?: artist.name,
                        fontFamily = typo.headlineFontFamily,
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val listeners = full?.listeners
                    if (listeners != null && listeners > 0L) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = strings.monthlyListeners(formatSpacedNumber(listeners)),
                            color = Color.White.copy(alpha = 0.80f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.18f))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onToggleLike),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(
                        icon = if (isLiked) YaIconId.Liked else YaIconId.Like,
                        size = 20.dp,
                        tint = if (isLiked) Color(0xFFFF3B30) else Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun SleepTimerBottomSheet(
    endOfTrackActive: Boolean,
    remainingSec: Int?,
    onStart: (minutes: Int, endOfTrack: Boolean) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isActive = endOfTrackActive || remainingSec != null
    var endOfTrack by remember { mutableStateOf(endOfTrackActive) }
    var selectedMinutes by remember {
        mutableIntStateOf(
            if (remainingSec != null) ((remainingSec + 59) / 60).coerceIn(5, 60) else 30,
        )
    }
    var edited by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 84.dp.toPx() }
    val buttonAction = resolveSleepTimerButtonAction(isActive = isActive, edited = edited)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(0, dragOffsetPx.roundToInt().coerceAtLeast(0)) }
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(Color(0xFF0A0A0C))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 14.dp)
                .padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dismissThresholdPx) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { change, dragAmount ->
                                if (dragAmount > 0f || dragOffsetPx > 0f) {
                                    change.consume()
                                    dragOffsetPx = (dragOffsetPx + dragAmount).coerceAtLeast(0f)
                                }
                            },
                            onDragEnd = {
                                if (dragOffsetPx >= dismissThresholdPx) {
                                    onDismiss()
                                } else {
                                    dragOffsetPx = 0f
                                }
                            },
                            onDragCancel = { dragOffsetPx = 0f },
                        )
                    }
                    .padding(bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.24f)),
                )
            }

            // Close X row
            Box(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    YaIcon(icon = YaIconId.CloseSmall, size = 16.dp, tint = Color.White.copy(alpha = 0.85f))
                }
            }

            Text(
                text = strings.sleepTimer,
                fontFamily = typo.headlineFontFamily,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            )

            Spacer(Modifier.height(22.dp))

            // End of track toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        endOfTrack = !endOfTrack
                        edited = true
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = strings.sleepTimerEndOfTrack,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
                YaSwitch(
                    checked = endOfTrack,
                    onCheckedChange = {
                        endOfTrack = it
                        edited = true
                    },
                )
            }

            Spacer(Modifier.height(28.dp))

            // Circular Dial (00..55)
            SleepTimerDial(
                minutes = selectedMinutes,
                remainingSec = if (edited) null else remainingSec,
                enabled = !endOfTrack,
                onMinutesChange = {
                    selectedMinutes = it
                    edited = true
                },
                modifier = Modifier.size(276.dp),
            )

            Spacer(Modifier.height(28.dp))

            // Start / Stop button
            val buttonBg = colors.controlsColorPrimaryDefaultEnabled
            val buttonTextColor = colors.controlsColorPrimaryOnDefaultEnabled
            Box(
                modifier = Modifier
                    .widthIn(min = 200.dp, max = 260.dp)
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(buttonBg)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable {
                        when (buttonAction) {
                            SleepTimerSheetAction.Stop -> onCancel()
                            SleepTimerSheetAction.Start -> onStart(selectedMinutes, endOfTrack)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (buttonAction == SleepTimerSheetAction.Stop) strings.sleepTimerStop else strings.sleepTimerStart,
                    color = buttonTextColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun SleepTimerDial(
    minutes: Int,
    remainingSec: Int?,
    enabled: Boolean,
    onMinutesChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val sweepDeg = ((minutes % 60).let { if (it == 0) 60 else it } / 60f) * 360f
    val dialAlpha = if (enabled) 1f else 0.35f

    Box(
        modifier = modifier.alpha(dialAlpha),
        contentAlignment = Alignment.Center,
    ) {
        // Tick labels 00, 5, 10 .. 55 around the circle
        val labelRadiusPx = with(density) { 124.dp.toPx() }
        for (i in 0 until 12) {
            val labelMinutes = i * 5
            val angleRad = (i * 30.0 - 90.0) * PI / 180.0
            val xOff = (cos(angleRad) * labelRadiusPx).roundToInt()
            val yOff = (sin(angleRad) * labelRadiusPx).roundToInt()
            Text(
                text = if (labelMinutes == 0) "00" else labelMinutes.toString(),
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.offset { IntOffset(xOff, yOff) },
            )
        }

        // Interactive circular track + arc + thumb
        Canvas(
            modifier = Modifier
                .size(214.dp)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    fun updateFromOffset(offset: Offset) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val rad = atan2((offset.y - cy).toDouble(), (offset.x - cx).toDouble())
                        val degFromTop = ((rad * 180.0 / PI) + 90.0).toFloat()
                        onMinutesChange(sleepTimerMinutesFromAngle(degFromTop))
                    }
                    detectTapGestures { offset -> updateFromOffset(offset) }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectDragGestures { change, _ ->
                        change.consume()
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val pos = change.position
                        val rad = atan2((pos.y - cy).toDouble(), (pos.x - cx).toDouble())
                        val degFromTop = ((rad * 180.0 / PI) + 90.0).toFloat()
                        onMinutesChange(sleepTimerMinutesFromAngle(degFromTop))
                    }
                },
        ) {
            val strokePx = 4.dp.toPx()
            val radius = (size.minDimension - 22.dp.toPx()) / 2f
            val topLeft = Offset((size.width - radius * 2f) / 2f, (size.height - radius * 2f) / 2f)
            val arcSize = Size(radius * 2f, radius * 2f)

            drawCircle(
                color = Color.White.copy(alpha = 0.14f),
                radius = radius,
                center = center,
                style = Stroke(width = strokePx),
            )
            drawArc(
                color = Color.White,
                startAngle = -90f,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            val thumbAngleRad = ((sweepDeg - 90f) * PI / 180.0)
            val thumbCenter = Offset(
                x = center.x + (cos(thumbAngleRad) * radius).toFloat(),
                y = center.y + (sin(thumbAngleRad) * radius).toFloat(),
            )
            drawCircle(
                color = Color.White,
                radius = 9.dp.toPx(),
                center = thumbCenter,
            )
        }

        // Center big time text
        val centerText = if (remainingSec != null && enabled) {
            formatSleepTimerCountdown(remainingSec)
        } else {
            "${minutes.toString().padStart(2, '0')}:00"
        }
        Text(
            text = centerText,
            fontFamily = YaWaveTheme.typography.headlineFontFamily,
            color = Color.White,
            fontSize = 36.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun StopwatchIcon(
    tint: Color,
    size: Dp = 20.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = (w * 0.09f).coerceAtLeast(1.5f), cap = StrokeCap.Round)
        val cx = w * 0.5f
        val cy = h * 0.56f
        val r = w * 0.34f
        drawCircle(color = tint, radius = r, center = Offset(cx, cy), style = stroke)
        // Top button
        drawLine(tint, Offset(cx - w * 0.14f, h * 0.14f), Offset(cx + w * 0.14f, h * 0.14f), stroke.width, StrokeCap.Round)
        drawLine(tint, Offset(cx, h * 0.14f), Offset(cx, cy - r), stroke.width, StrokeCap.Round)
        // Hand
        drawLine(tint, Offset(cx, cy), Offset(cx + r * 0.45f, cy - r * 0.35f), stroke.width, StrokeCap.Round)
    }
}

@Composable
private fun EqualizerSlidersIcon(
    tint: Color,
    size: Dp = 20.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = (w * 0.09f).coerceAtLeast(1.5f)
        val r = w * 0.12f
        val y1 = h * 0.30f
        val y2 = h * 0.70f
        // Top track + knob
        drawLine(tint, Offset(w * 0.14f, y1), Offset(w * 0.86f, y1), sw, StrokeCap.Round)
        drawCircle(Color(0xFF1A1A1C), r, Offset(w * 0.64f, y1))
        drawCircle(tint, r, Offset(w * 0.64f, y1), style = Stroke(sw))
        // Bottom track + knob
        drawLine(tint, Offset(w * 0.14f, y2), Offset(w * 0.86f, y2), sw, StrokeCap.Round)
        drawCircle(Color(0xFF1A1A1C), r, Offset(w * 0.36f, y2))
        drawCircle(tint, r, Offset(w * 0.36f, y2), style = Stroke(sw))
    }
}

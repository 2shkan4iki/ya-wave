package com.yawave.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import com.yawave.app.network.Fmt
import com.yawave.app.network.model.ArtistFull
import com.yawave.app.network.model.ArtistLink
import com.yawave.app.network.model.Named
import com.yawave.app.network.model.Playlist
import com.yawave.app.network.model.picWide
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.theme.YaWaveTheme

@Composable
fun MobileListEntityMenuSheetContent(
    kind: ListEntityKind,
    expanded: Boolean,
    title: String,
    subtitle: String,
    coverUrl: String?,
    artists: List<Named>,
    artistDisplayName: String,
    artistCover: String?,
    isExplicit: Boolean,
    isPinned: Boolean,
    isLiked: Boolean,
    isOwnPlaylist: Boolean,
    hasDescription: Boolean,
    ownPlaylists: List<Playlist>,
    shareLink: String,
    onDismiss: () -> Unit,
    onOpenArtist: ((String) -> Unit)?,
    onStartWave: () -> Unit,
    onPlayNext: (() -> Unit)?,
    onAppendToQueue: (() -> Unit)?,
    onTogglePin: () -> Unit,
    onToggleLike: () -> Unit,
    onPlayTrailer: () -> Unit,
    onAddToPlaylist: (Playlist) -> Unit,
    onCreatePlaylist: () -> Unit,
    onShare: (() -> Unit)?,
    onEditTitle: () -> Unit,
    onEditDescription: () -> Unit,
    onEditCover: () -> Unit,
    onDeletePlaylist: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val primaryInk = colors.controlsColorPrimaryTextEnabledVariant
    val secondaryInk = colors.controlsColorPrimaryTextEnabled

    val navigableArtists = remember(artists) { artists.filter { it.id.isNotBlank() } }
    val primaryArtist = navigableArtists.firstOrNull() ?: artists.firstOrNull()
    val coverLoader = LocalArtistCoverLoader.current
    var resolvedArtistCover by remember(artistCover, primaryArtist?.id, primaryArtist?.cover) {
        mutableStateOf(
            artistCover?.takeIf { it.isNotBlank() }
                ?: primaryArtist?.cover?.takeIf { it.isNotBlank() },
        )
    }
    LaunchedEffect(expanded, artistCover, primaryArtist?.id, primaryArtist?.cover, coverLoader) {
        if (!expanded) return@LaunchedEffect
        val direct = artistCover?.takeIf { it.isNotBlank() }
            ?: primaryArtist?.cover?.takeIf { it.isNotBlank() }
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

    var playlistSubmenuOpen by remember(expanded, kind, title) { mutableStateOf(false) }
    var artistPickerOpen by remember(expanded, kind, title) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 6.dp)
            .padding(bottom = 18.dp),
    ) {
        // 1. Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverImage(url = coverUrl, size = 60.dp, cornerRadius = 10.dp, requestPx = 200)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = typo.headlineFontFamily,
                    color = primaryInk,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = subtitle,
                        color = secondaryInk,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onShare != null && shareLink.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable {
                            onShare()
                            onDismiss()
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

        // 2. Artist Row
        if (artistDisplayName.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            val canClickArtist = navigableArtists.size > 1 || (navigableArtists.size == 1 && onOpenArtist != null)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .then(
                        if (canClickArtist) {
                            Modifier.clickable {
                                if (navigableArtists.size > 1) {
                                    artistPickerOpen = true
                                } else {
                                    onOpenArtist?.invoke(navigableArtists.first().id)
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
                    url = resolvedArtistCover ?: coverUrl,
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
                if (navigableArtists.size > 1) {
                    Spacer(Modifier.width(6.dp))
                    YaIcon(
                        icon = YaIconId.ArrowRightSmall,
                        size = 16.dp,
                        tint = secondaryInk,
                    )
                }
            }
            if (navigableArtists.size > 1 && onOpenArtist != null) {
                ArtistPickerMenu(
                    artists = navigableArtists,
                    expanded = artistPickerOpen,
                    onDismiss = { artistPickerOpen = false },
                    onSelectArtist = { artistId ->
                        artistPickerOpen = false
                        onOpenArtist(artistId)
                        onDismiss()
                    },
                )
            }
        }

        // 3. Age Restriction Notice
        if (isExplicit) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = strings.ageRestriction18,
                color = primaryInk,
                fontSize = 14.sp,
            )
        }

        // 4. Wave Gradient Banner Card
        if (kind == ListEntityKind.Album || kind == ListEntityKind.Playlist) {
            Spacer(Modifier.height(16.dp))
            val bannerShape = RoundedCornerShape(14.dp)
            val isWinter = YaWaveTheme.isNewYearTheme
            val bannerStops = if (isWinter) {
                if (isDark) {
                    listOf(
                        Color(0xFF143554),
                        lerp(Color(0xFF1F5888), colors.controlsColorPrimaryDefaultEnabled, 0.14f),
                        Color(0xFF143554),
                    )
                } else {
                    listOf(
                        lerp(colors.controlsColorSecondaryDefaultEnabled, Color(0xFF1F5888), 0.12f),
                        lerp(colors.controlsColorSecondaryDefaultEnabled, colors.controlsColorPrimaryDefaultEnabled, 0.20f),
                        lerp(colors.controlsColorSecondaryDefaultEnabled, Color(0xFF143554), 0.10f),
                    )
                }
            } else if (isDark) {
                listOf(
                    Color(0xFF5D2A3A),
                    lerp(Color(0xFF8B3B52), colors.controlsColorPrimaryDefaultEnabled, 0.14f),
                    Color(0xFF522534),
                )
            } else {
                listOf(
                    lerp(colors.controlsColorSecondaryDefaultEnabled, Color(0xFF8B3B52), 0.12f),
                    lerp(colors.controlsColorSecondaryDefaultEnabled, colors.controlsColorPrimaryDefaultEnabled, 0.20f),
                    lerp(colors.controlsColorSecondaryDefaultEnabled, Color(0xFF8B3B52), 0.10f),
                )
            }
            val bannerBorder = if (isDark) Color.White.copy(alpha = 0.14f) else colors.outlineColorPrimaryDisabled
            val bannerTextInk = if (isDark) Color.White else primaryInk
            val bannerSubInk = if (isDark) Color.White.copy(alpha = 0.80f) else secondaryInk

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .clip(bannerShape)
                    .background(Brush.horizontalGradient(bannerStops))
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
                        text = if (kind == ListEntityKind.Album) strings.myWaveByAlbum else strings.myWaveByPlaylist,
                        color = bannerSubInk,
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
                        YaIcon(icon = YaIconId.PlaySmall, size = 12.dp, tint = bannerTextInk)
                        Text(
                            text = title,
                            fontFamily = typo.headlineFontFamily,
                            color = bannerTextInk,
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

        // 5. Action List
        Spacer(Modifier.height(16.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onPlayNext != null) {
                YaDropdownMenuItem(
                    text = strings.playNext,
                    icon = YaIconId.PlayNext,
                    onClick = {
                        onPlayNext()
                        onDismiss()
                    },
                )
            }

            if (onAppendToQueue != null) {
                YaDropdownMenuItem(
                    text = strings.addToQueue,
                    icon = YaIconId.PlayLast,
                    onClick = {
                        onAppendToQueue()
                        onDismiss()
                    },
                )
            }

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

            YaDropdownMenuItem(
                text = if (isPinned) strings.unpin else strings.pin,
                icon = if (isPinned) YaIconId.UnpinSmall else YaIconId.PinSmall,
                onClick = {
                    onTogglePin()
                    onDismiss()
                },
            )

            if (kind == ListEntityKind.Album || kind == ListEntityKind.Playlist) {
                YaDropdownMenuItem(
                    text = strings.trailer,
                    icon = YaIconId.TrailerSmall,
                    onClick = {
                        onPlayTrailer()
                        onDismiss()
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
                ownPlaylists.forEach { pl ->
                    YaDropdownMenuItem(
                        text = pl.title,
                        onClick = {
                            playlistSubmenuOpen = false
                            onAddToPlaylist(pl)
                            onDismiss()
                        },
                    )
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
}

@Composable
fun MobileArtistMenuSheetContent(
    artist: ArtistFull,
    isDisliked: Boolean,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false,
    onDownload: (() -> Unit)? = null,
    onCancelDownload: (() -> Unit)? = null,
    onRemoveDownload: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onStartWave: () -> Unit,
    onShare: () -> Unit,
    onOpenAbout: () -> Unit,
    onToggleDislike: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val primaryInk = colors.controlsColorPrimaryTextEnabledVariant
    val secondaryInk = colors.controlsColorPrimaryTextEnabled

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 6.dp)
            .padding(bottom = 18.dp),
    ) {
        // 1. Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverImage(url = artist.cover, size = 64.dp, round = true, requestPx = 200)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = artist.name,
                    fontFamily = typo.headlineFontFamily,
                    color = primaryInk,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (artist.listeners != null) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        HeadphonesGlyph(tint = secondaryInk, modifier = Modifier.size(14.dp))
                        Text(
                            text = "${Fmt.groupDigits(artist.listeners)} ${strings.listenersPerMonthShort}",
                            color = secondaryInk,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable {
                        onShare()
                        onDismiss()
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

        // 2. Wave Gradient Banner Card
        Spacer(Modifier.height(18.dp))
        val bannerShape = RoundedCornerShape(14.dp)
        val bannerStops = if (artist.color != null) {
            val accent = Color(artist.color.r, artist.color.g, artist.color.b)
            if (isDark) {
                listOf(
                    lerp(Color(0xFF2B2B30), accent, 0.30f),
                    lerp(Color(0xFF3A3A40), accent, 0.45f),
                    lerp(Color(0xFF28282D), accent, 0.25f),
                )
            } else {
                listOf(
                    lerp(colors.controlsColorSecondaryDefaultEnabled, accent, 0.14f),
                    lerp(colors.controlsColorSecondaryDefaultEnabled, accent, 0.24f),
                    lerp(colors.controlsColorSecondaryDefaultEnabled, accent, 0.12f),
                )
            }
        } else {
            if (isDark) {
                listOf(Color(0xFF47474B), Color(0xFF6A6A70), Color(0xFF424246))
            } else {
                listOf(
                    colors.controlsColorSecondaryDefaultEnabled,
                    lerp(colors.controlsColorSecondaryDefaultEnabled, Color(0xFF6A6A70), 0.16f),
                    colors.controlsColorSecondaryDefaultEnabled,
                )
            }
        }
        val bannerBorder = if (isDark) Color.White.copy(alpha = 0.14f) else colors.outlineColorPrimaryDisabled
        val bannerTextInk = if (isDark) Color.White else primaryInk
        val bannerSubInk = if (isDark) Color.White.copy(alpha = 0.80f) else secondaryInk

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .clip(bannerShape)
                .background(Brush.horizontalGradient(bannerStops))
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
                    text = strings.myWaveByArtist,
                    color = bannerSubInk,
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
                    YaIcon(icon = YaIconId.PlaySmall, size = 12.dp, tint = bannerTextInk)
                    Text(
                        text = artist.name,
                        fontFamily = typo.headlineFontFamily,
                        color = bannerTextInk,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
        }

        // 3. Action List
        Spacer(Modifier.height(16.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (isDownloading && onCancelDownload != null) {
                YaDropdownMenuItem(
                    text = strings.offlineStopDownload,
                    icon = YaIconId.CloseSmall,
                    onClick = {
                        onCancelDownload()
                        onDismiss()
                    },
                )
            } else if (isDownloaded && onRemoveDownload != null) {
                YaDropdownMenuItem(
                    text = strings.removeArtistFromDownloads,
                    icon = YaIconId.BucketSmall,
                    onClick = {
                        onRemoveDownload()
                        onDismiss()
                    },
                )
            } else if (onDownload != null) {
                YaDropdownMenuItem(
                    text = strings.downloadArtist,
                    icon = YaIconId.DownloadSmall,
                    onClick = {
                        onDownload()
                        onDismiss()
                    },
                )
            }
            YaDropdownMenuItem(
                text = strings.aboutArtist,
                icon = YaIconId.Info,
                onClick = {
                    onDismiss()
                    onOpenAbout()
                },
            )
            YaDropdownMenuItem(
                text = if (isDisliked) strings.removeFromDisliked else strings.dislike,
                icon = if (isDisliked) YaIconId.Disliked else YaIconId.Dislike,
                onClick = {
                    onToggleDislike()
                    onDismiss()
                },
            )
        }
    }
}

@Composable
fun MobileArtistAboutSheetContent(
    artist: ArtistFull,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val primaryInk = colors.controlsColorPrimaryTextEnabledVariant
    val secondaryInk = colors.controlsColorPrimaryTextEnabled

    val photos = remember(artist.id, artist.bannerCovers, artist.cover) {
        artist.bannerCovers.ifEmpty { listOfNotNull(artist.cover) }.filter { it.isNotBlank() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .padding(bottom = 24.dp),
    ) {
        // 1. Top Header
        Box(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = artist.name,
                fontFamily = typo.headlineFontFamily,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = primaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 44.dp),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        if (isDark) Color.White.copy(alpha = 0.12f)
                        else colors.controlsColorSecondaryDefaultEnabled,
                    )
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.CloseSmall,
                    size = 14.dp,
                    tint = primaryInk,
                    contentDescription = strings.close,
                )
            }
        }

        // 2. Photo Banner Carousel
        if (photos.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            val pagerState = rememberPagerState(pageCount = { photos.size })
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(116.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.controlsColorSecondaryDefaultEnabled),
            ) {
                val platformContext = LocalPlatformContext.current
                val density = LocalDensity.current
                val decodeW = with(density) { maxWidth.roundToPx() }.coerceIn(200, 1200)
                val decodeH = with(density) { 116.dp.roundToPx() }.coerceIn(100, 600)
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { pageIndex ->
                    val photoUrl = picWide(photos[pageIndex])
                    val photoRequest = remember(platformContext, photoUrl, decodeW, decodeH) {
                        ImageRequest.Builder(platformContext)
                            .data(photoUrl)
                            .size(decodeW, decodeH)
                            .precision(Precision.INEXACT)
                            .build()
                    }
                    AsyncImage(
                        model = photoRequest,
                        contentDescription = artist.name,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (photos.size > 1) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(photos.size) { index ->
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (index == pagerState.currentPage) Color.White
                                        else Color.White.copy(alpha = 0.42f),
                                    ),
                            )
                        }
                    }
                }
            }
        }

        // 3. Support with Donation Section
        if (artist.donations.isNotEmpty()) {
            val donation = artist.donations.first()
            Spacer(Modifier.height(22.dp))
            Text(
                text = strings.supportWithDonation,
                fontFamily = typo.headlineFontFamily,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = primaryInk,
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CoverImage(url = artist.cover, size = 112.dp, round = true, requestPx = 300)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = artist.name,
                        fontFamily = typo.headlineFontFamily,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (donation.goal.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = donation.goal,
                            fontSize = 14.sp,
                            color = secondaryInk,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (isDark) Color.White.copy(alpha = 0.10f)
                                else colors.controlsColorSecondaryDefaultEnabled,
                            )
                            .clickable { onOpenUrl(donation.tipUrl) }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .border(1.3.dp, primaryInk, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "₽",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryInk,
                            )
                        }
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = strings.supportAction,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryInk,
                        )
                    }
                }
            }
        }

        // 4. Monthly Listeners Stat Block
        if (artist.listeners != null) {
            Spacer(Modifier.height(24.dp))
            Text(
                text = Fmt.groupDigits(artist.listeners),
                fontFamily = typo.headlineFontFamily,
                fontSize = 34.sp,
                fontWeight = FontWeight.ExtraBold,
                color = primaryInk,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = strings.listenersPerMonthLabel,
                fontSize = 14.sp,
                color = secondaryInk,
            )
        }

        // 5. Description
        if (artist.description.isNotBlank()) {
            Spacer(Modifier.height(20.dp))
            Text(
                text = artist.description,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = secondaryInk,
            )
        }

        // 6. Official Pages Section
        if (artist.links.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            Text(
                text = strings.officialPages,
                fontFamily = typo.headlineFontFamily,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = primaryInk,
            )
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                artist.links.forEach { link ->
                    ArtistOfficialLinkRow(
                        link = link,
                        primaryInk = primaryInk,
                        secondaryInk = secondaryInk,
                        isDark = isDark,
                        fallbackBadgeBg = colors.controlsColorSecondaryDefaultEnabled,
                        onClick = { onOpenUrl(link.href) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HeadphonesGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = (w * 0.12f).coerceAtLeast(1.4f)
        drawArc(
            color = tint,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.14f, h * 0.14f),
            size = Size(w * 0.72f, h * 0.72f),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.10f, h * 0.50f),
            size = Size(w * 0.22f, h * 0.36f),
            cornerRadius = CornerRadius(w * 0.08f),
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.68f, h * 0.50f),
            size = Size(w * 0.22f, h * 0.36f),
            cornerRadius = CornerRadius(w * 0.08f),
        )
    }
}

private enum class SocialPlatform {
    YouTube,
    Telegram,
    VK,
    TikTok,
    Other,
}

private fun detectSocialPlatform(link: ArtistLink): SocialPlatform {
    val social = link.socialNetwork.lowercase()
    val href = link.href.lowercase()
    return when {
        social.contains("youtube") || href.contains("youtube.com") || href.contains("youtu.be") -> SocialPlatform.YouTube
        social.contains("telegram") || href.contains("t.me/") || href.contains("telegram.me/") -> SocialPlatform.Telegram
        social == "vk" || social.contains("vkontakte") || href.contains("vk.com/") -> SocialPlatform.VK
        social.contains("tiktok") || href.contains("tiktok.com/") -> SocialPlatform.TikTok
        else -> SocialPlatform.Other
    }
}

private fun formatLinkSubpath(href: String): String {
    var clean = href.trim()
        .removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("www.")
    for (host in listOf("youtube.com/", "youtu.be/", "t.me/", "telegram.me/", "vk.com/", "tiktok.com/")) {
        if (clean.startsWith(host, ignoreCase = true)) {
            clean = clean.drop(host.length)
            break
        }
    }
    return clean.trimEnd('/').ifBlank {
        href.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
    }
}

private fun extractLinkDomain(href: String): String =
    href.trim()
        .removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("www.")
        .substringBefore('/')
        .ifBlank { href }

@Composable
private fun ArtistOfficialLinkRow(
    link: ArtistLink,
    primaryInk: Color,
    secondaryInk: Color,
    isDark: Boolean,
    fallbackBadgeBg: Color,
    onClick: () -> Unit,
) {
    val platform = remember(link.socialNetwork, link.href) { detectSocialPlatform(link) }
    val displayTitle = remember(platform, link.title, link.href) {
        when (platform) {
            SocialPlatform.YouTube -> "YouTube"
            SocialPlatform.Telegram -> "Telegram"
            SocialPlatform.VK -> "VK"
            SocialPlatform.TikTok -> "TikTok"
            SocialPlatform.Other -> link.title.ifBlank { extractLinkDomain(link.href) }
        }
    }
    val subpath = remember(link.href) { formatLinkSubpath(link.href) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SocialPlatformBadge(
            platform = platform,
            primaryInk = primaryInk,
            isDark = isDark,
            fallbackBg = fallbackBadgeBg,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayTitle,
                color = primaryInk,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subpath.isNotBlank()) {
                Text(
                    text = subpath,
                    color = secondaryInk,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        YaIcon(
            icon = YaIconId.ArrowRightSmall,
            size = 16.dp,
            tint = secondaryInk,
        )
    }
}

@Composable
private fun SocialPlatformBadge(
    platform: SocialPlatform,
    primaryInk: Color,
    isDark: Boolean,
    fallbackBg: Color,
) {
    when (platform) {
        SocialPlatform.YouTube -> {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFF0000)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(24.dp)) {
                    val w = size.width
                    val h = size.height
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(w * 0.06f, h * 0.18f),
                        size = Size(w * 0.88f, h * 0.64f),
                        cornerRadius = CornerRadius(w * 0.18f),
                    )
                    val tri = Path().apply {
                        moveTo(w * 0.42f, h * 0.34f)
                        lineTo(w * 0.66f, h * 0.50f)
                        lineTo(w * 0.42f, h * 0.66f)
                        close()
                    }
                    drawPath(tri, color = Color(0xFFFF0000))
                }
            }
        }

        SocialPlatform.Telegram -> {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF2AABEE)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(22.dp)) {
                    val w = size.width
                    val h = size.height
                    val plane = Path().apply {
                        moveTo(w * 0.88f, h * 0.18f)
                        lineTo(w * 0.10f, h * 0.48f)
                        lineTo(w * 0.36f, h * 0.58f)
                        lineTo(w * 0.74f, h * 0.30f)
                        lineTo(w * 0.45f, h * 0.64f)
                        lineTo(w * 0.44f, h * 0.84f)
                        lineTo(w * 0.57f, h * 0.71f)
                        lineTo(w * 0.76f, h * 0.82f)
                        close()
                    }
                    drawPath(
                        path = plane,
                        color = Color.White,
                    )
                    val wingJoin = Stroke(width = 1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    drawPath(path = plane, color = Color.White, style = wingJoin)
                }
            }
        }

        SocialPlatform.VK -> {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0077FF)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "VK",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }

        SocialPlatform.TikTok -> {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1F1F24)),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.Note,
                    size = 20.dp,
                    tint = Color.White,
                )
            }
        }

        SocialPlatform.Other -> {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (isDark) Color.White.copy(alpha = 0.12f) else fallbackBg),
                contentAlignment = Alignment.Center,
            ) {
                YaIcon(
                    icon = YaIconId.Link,
                    size = 20.dp,
                    tint = primaryInk,
                )
            }
        }
    }
}

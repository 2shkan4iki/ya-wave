package com.yawave.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yawave.app.network.model.Track
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.theme.YaWaveAccent
import com.yawave.app.ui.theme.YaWaveTheme

data class MobileHeroAction(
    val icon: YaIconId,
    val label: String,
    val primary: Boolean = false,
    val active: Boolean = false,
    val activeTint: Color? = null,
    val enabled: Boolean = true,
    val progress: Float? = null,
    val isStopAction: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Extracts up to [maxChips] most frequent artist names (appearing at least [minOccurrences] times)
 * from [tracks] for mobile quick-filter chips.
 */
internal fun extractQuickArtistFilters(
    tracks: List<Track>,
    maxChips: Int = 8,
    minOccurrences: Int = 2,
): List<String> {
    if (tracks.isEmpty() || maxChips <= 0) return emptyList()
    val counts = LinkedHashMap<String, Int>()
    for (track in tracks) {
        val names = if (track.artistList.isNotEmpty()) {
            track.artistList.mapNotNull { it.name.trim().takeIf { n -> n.isNotEmpty() } }
        } else {
            track.artists.split(',').mapNotNull { it.trim().takeIf { n -> n.isNotEmpty() } }
        }
        val seenInTrack = HashSet<String>(names.size)
        for (name in names) {
            if (seenInTrack.add(name)) {
                counts[name] = (counts[name] ?: 0) + 1
            }
        }
    }
    return counts.entries
        .asSequence()
        .filter { it.value >= minOccurrences }
        .sortedByDescending { it.value }
        .take(maxChips)
        .map { it.key }
        .toList()
}

/**
 * Exact (case-insensitive) artist token match for quick-filter chips, avoiding substring false positives
 * such as chip "Al" matching "Alan Walker".
 */
internal fun matchesQuickArtistFilter(track: Track, chip: String): Boolean {
    val target = chip.trim()
    if (target.isEmpty()) return true
    return if (track.artistList.isNotEmpty()) {
        track.artistList.any { it.name.trim().equals(target, ignoreCase = true) }
    } else {
        track.artists.split(',').any { it.trim().equals(target, ignoreCase = true) }
    }
}

@Composable
fun MobileHeroActionBar(
    actions: List<MobileHeroAction>,
    onDarkHero: Boolean = true,
    modifier: Modifier = Modifier,
    accent: YaWaveAccent? = null,
) {
    if (actions.isEmpty()) return
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark
    val useLightText = onDarkHero || isDark

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(
            space = when {
                actions.size >= 5 -> 6.dp
                actions.size >= 4 -> 10.dp
                else -> 16.dp
            },
            alignment = Alignment.CenterHorizontally,
        ),
        verticalAlignment = Alignment.Top,
    ) {
        actions.forEach { action ->
            MobileHeroActionButton(
                action = action,
                useLightText = useLightText,
                accent = accent,
                compactWidth = actions.size >= 5,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun MobileHeroActionButton(
    action: MobileHeroAction,
    useLightText: Boolean,
    accent: YaWaveAccent?,
    compactWidth: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && action.enabled) 0.92f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "mobileHeroActionScale",
    )
    val hasProgress = action.progress != null
    val animatedProgress by animateFloatAsState(
        targetValue = (action.progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "mobileHeroActionProgress",
    )

    val circleBg = when {
        action.primary -> accent?.primary ?: colors.controlsColorPrimaryDefaultEnabled
        accent != null -> accent.primary.copy(alpha = 0.22f)
        useLightText -> Color.White.copy(alpha = 0.14f)
        else -> colors.controlsColorSecondaryDefaultEnabled
    }
    val iconTint = when {
        action.primary -> accent?.onPrimary ?: colors.controlsColorPrimaryOnDefaultEnabled
        action.active && action.activeTint != null -> action.activeTint
        action.active -> colors.controlsColorPrimaryDefaultEnabled
        useLightText -> Color.White
        else -> colors.controlsColorPrimaryTextEnabledVariant
    }
    val labelColor = if (useLightText) {
        Color.White.copy(alpha = 0.86f)
    } else {
        colors.controlsColorPrimaryTextEnabledVariant.copy(alpha = 0.86f)
    }
    val ringColor = if (useLightText) Color.White else colors.controlsColorPrimaryTextEnabled

    Column(
        modifier = modifier
            .widthIn(min = if (compactWidth) 52.dp else 58.dp, max = 82.dp)
            .alpha(if (action.enabled) 1f else 0.45f)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = action.enabled,
                onClick = action.onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .scale(scale),
            contentAlignment = Alignment.Center,
        ) {
            if (hasProgress) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = 2.5.dp.toPx()
                    val inset = strokePx / 2f
                    val ringDiameter = size.minDimension - strokePx
                    drawCircle(
                        color = ringColor.copy(alpha = 0.22f),
                        radius = ringDiameter / 2f,
                        style = Stroke(width = strokePx),
                    )
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * animatedProgress,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = Size(ringDiameter, ringDiameter),
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(if (hasProgress) 52.dp else 56.dp)
                    .clip(CircleShape)
                    .background(circleBg),
                contentAlignment = Alignment.Center,
            ) {
                if (action.isStopAction) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(iconTint),
                    )
                } else {
                    YaIcon(
                        icon = action.icon,
                        size = if (action.primary) 24.dp else 22.dp,
                        tint = iconTint,
                        contentDescription = action.label,
                    )
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = action.label,
            color = labelColor,
            fontSize = typo.fontSizeLabelS,
            lineHeight = typo.fontLineHeightLabelS,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun MobileFilterChipsRow(
    allLabel: String,
    chips: List<String>,
    selectedChip: String?,
    onSelectChip: (String?) -> Unit,
    onDarkHero: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val useLight = onDarkHero || YaWaveTheme.isDark

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "__all__") {
            MobileFilterChip(
                text = allLabel,
                selected = selectedChip == null,
                useLight = useLight,
                textColorSelected = if (useLight) Color.White else colors.controlsColorPrimaryTextEnabledVariant,
                textColorUnselected = if (useLight) Color.White.copy(alpha = 0.85f) else colors.controlsColorPrimaryTextEnabled,
                onClick = { onSelectChip(null) },
            )
        }
        items(chips, key = { it }) { chip ->
            val selected = selectedChip == chip
            MobileFilterChip(
                text = chip,
                selected = selected,
                useLight = useLight,
                textColorSelected = if (useLight) Color.White else colors.controlsColorPrimaryTextEnabledVariant,
                textColorUnselected = if (useLight) Color.White.copy(alpha = 0.85f) else colors.controlsColorPrimaryTextEnabled,
                onClick = { onSelectChip(if (selected) null else chip) },
            )
        }
    }
}

@Composable
private fun MobileFilterChip(
    text: String,
    selected: Boolean,
    useLight: Boolean,
    textColorSelected: Color,
    textColorUnselected: Color,
    onClick: () -> Unit,
) {
    val typo = YaWaveTheme.typography
    val bg = when {
        selected && useLight -> Color.White.copy(alpha = 0.16f)
        selected -> Color.Black.copy(alpha = 0.12f)
        useLight -> Color.White.copy(alpha = 0.08f)
        else -> Color.Black.copy(alpha = 0.06f)
    }
    val borderColor = when {
        selected && useLight -> Color.White.copy(alpha = 0.88f)
        selected -> Color.Black.copy(alpha = 0.72f)
        else -> Color.Transparent
    }
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(bg)
            .then(
                if (selected) {
                    Modifier.border(1.25.dp, borderColor, CircleShape)
                } else {
                    Modifier
                },
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) textColorSelected else textColorUnselected,
            fontSize = typo.fontSizeLabelM,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

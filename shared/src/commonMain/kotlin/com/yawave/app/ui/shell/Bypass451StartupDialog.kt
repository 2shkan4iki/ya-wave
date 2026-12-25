package com.yawave.app.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.yawave.app.network.YaMusicApi
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.YaIconButton
import com.yawave.app.ui.components.YaPillButton
import com.yawave.app.ui.components.YaTextField
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.state.Bypass451Mode
import com.yawave.app.ui.theme.YaWaveTheme
import kotlinx.coroutines.launch

@Composable
fun Bypass451StartupDialog(
    initialMode: Bypass451Mode = Bypass451Mode.BuiltIn,
    initialCustomUrl: String = "",
    onEnable: (mode: Bypass451Mode, customUrl: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val density = LocalDensity.current

    var selectedMode by remember(initialMode) { mutableStateOf(initialMode) }
    var customUrl by remember(initialCustomUrl) { mutableStateOf(initialCustomUrl) }
    var showValidationError by remember { mutableStateOf(false) }

    val enterOffsetPx = with(density) { 14.dp.toPx() }
    val cardScale = remember { Animatable(0.93f) }
    val cardOffsetY = remember { Animatable(enterOffsetPx) }

    LaunchedEffect(Unit) {
        launch {
            cardScale.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
            )
        }
        launch {
            cardOffsetY.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(1001f)
            .background(colors.backgroundColorPrimaryEnabledOverlay)
            .safeDrawingPadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .padding(
                    start = 24.dp,
                    top = maxOf(24.dp, LocalWindowControlsHeight.current),
                    end = 24.dp,
                    bottom = 24.dp,
                )
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = cardScale.value
                    scaleY = cardScale.value
                    translationY = cardOffsetY.value
                }
                .clip(RoundedCornerShape(16.dp))
                .background(colors.backgroundColorPrimaryEnabledPopover)
                .border(1.dp, colors.outlineColorPrimaryDisabled, RoundedCornerShape(16.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = strings.bypass451PromptTitle,
                        fontFamily = typo.headlineFontFamily,
                        color = colors.controlsColorPrimaryTextEnabledVariant,
                        fontSize = typo.fontSizeHeadlineXs,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    YaIconButton(
                        icon = YaIconId.CloseSmall,
                        onClick = onDismiss,
                        size = 32.dp,
                        iconSize = 18.dp,
                        contentDescription = strings.close,
                    )
                }

                Text(
                    text = strings.bypass451PromptDescription,
                    color = colors.controlsColorPrimaryTextEnabled,
                    fontSize = typo.fontSizeLabelM,
                    lineHeight = typo.fontLineHeightLabelM,
                )

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Bypass451ModeOptionRow(
                        title = strings.settingsNetworkProxyBuiltIn,
                        description = YaMusicApi.BYPASS_451_PROXY_URL,
                        selected = selectedMode == Bypass451Mode.BuiltIn,
                        onClick = {
                            selectedMode = Bypass451Mode.BuiltIn
                            showValidationError = false
                        },
                    )
                    Text(
                        text = strings.settingsNetworkProxySharedIpWarning,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelXs,
                        lineHeight = typo.fontLineHeightLabelXs,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    Bypass451ModeOptionRow(
                        title = strings.bypass451PromptUseCustom,
                        description = strings.settingsNetworkProxyCustomDesc,
                        selected = selectedMode == Bypass451Mode.Custom,
                        onClick = {
                            selectedMode = Bypass451Mode.Custom
                            showValidationError = false
                        },
                    )
                }

                AnimatedVisibility(
                    visible = selectedMode == Bypass451Mode.Custom,
                    enter = expandVertically(tween(220)) + fadeIn(tween(220)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        YaTextField(
                            value = customUrl,
                            onValueChange = {
                                customUrl = it
                                if (showValidationError) {
                                    showValidationError = false
                                }
                            },
                            placeholder = strings.settingsNetworkProxyPlaceholder,
                            leadingIcon = null,
                            height = 38.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (showValidationError) {
                            Text(
                                text = strings.settingsNetworkProxyInvalid,
                                color = colors.messageColorErrorTextEnabled,
                                fontSize = typo.fontSizeLabelXs,
                                lineHeight = typo.fontLineHeightLabelXs,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                ) {
                    YaPillButton(
                        text = strings.bypass451PromptSkip,
                        primary = false,
                        onClick = onDismiss,
                    )
                    YaPillButton(
                        text = strings.bypass451PromptEnable,
                        primary = true,
                        onClick = {
                            if (selectedMode == Bypass451Mode.Custom) {
                                val normalized = YaMusicApi.normalizeApiProxy(customUrl)?.takeIf {
                                    it.startsWith("https://", ignoreCase = true)
                                }
                                if (normalized == null) {
                                    showValidationError = true
                                } else {
                                    onEnable(Bypass451Mode.Custom, normalized)
                                }
                            } else {
                                onEnable(Bypass451Mode.BuiltIn, customUrl.trim())
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Bypass451ModeOptionRow(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = YaWaveTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
                .clip(CircleShape)
                .then(
                    if (selected) {
                        Modifier.background(colors.controlsColorPrimaryDefaultEnabled)
                    } else {
                        Modifier.border(
                            width = 1.5.dp,
                            color = if (hovered) {
                                colors.controlsColorPrimaryTextEnabledVariant
                            } else {
                                colors.controlsColorPrimaryTextEnabled
                            },
                            shape = CircleShape,
                        )
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(colors.controlsColorPrimaryOnDefaultEnabled),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                color = colors.controlsColorPrimaryTextEnabledVariant,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = description,
                color = colors.controlsColorPrimaryTextEnabled,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

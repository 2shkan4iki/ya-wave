package com.yawave.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yawave.app.ui.assets.YaIconId
import com.yawave.app.ui.components.YaCircleButton
import com.yawave.app.ui.components.YaDivider
import com.yawave.app.ui.components.YaWaveLogoMark
import com.yawave.app.ui.i18n.LocalStrings
import com.yawave.app.ui.shell.LocalSplashVisible
import com.yawave.app.ui.shell.LocalWindowControlsHeight
import com.yawave.app.ui.shell.PlatformBackHandler
import com.yawave.app.ui.state.AppStore
import com.yawave.app.ui.state.AppUiState
import com.yawave.app.ui.state.SettingsSection
import com.yawave.app.ui.theme.WinterSnowOverlay
import com.yawave.app.ui.theme.YaWaveTheme

private data class OnboardingViewKey(
    val stepIndex: Int,
    val subDepth: Int,
    val section: SettingsSection,
)

private val OnboardingSteps: List<SettingsSection> = listOf(
    SettingsSection.GeneralPlayback,
    SettingsSection.Appearance,
    SettingsSection.Slopless,
    SettingsSection.Censorship,
    SettingsSection.Network,
)

/**
 * First-login initial setup wizard shown once after authenticating for the first time
 * (or when launched with `--onboarding` / `YAWAVE_FORCE_ONBOARDING=1`).
 * Covers the 5 core settings sections: General & Playback, Appearance, Slopless, Censorship, Network.
 * Adapts to a centered modal card on Desktop and a full-screen setup view on Mobile.
 */
@Composable
fun OnboardingOverlay(
    state: AppUiState,
    store: AppStore,
    modifier: Modifier = Modifier,
) {
    val strings = LocalStrings.current
    val colors = YaWaveTheme.colors
    val typo = YaWaveTheme.typography
    val isDark = YaWaveTheme.isDark

    var currentStep by remember { mutableIntStateOf(0) }
    var subSectionStack by remember { mutableStateOf<List<SettingsSection>>(emptyList()) }
    val safeStep = currentStep.coerceIn(0, OnboardingSteps.lastIndex)
    val activeSubSection = subSectionStack.lastOrNull()
    val displayedSection = activeSubSection ?: OnboardingSteps[safeStep]
    val isFirstStep = safeStep == 0
    val isLastStep = safeStep == OnboardingSteps.lastIndex

    PlatformBackHandler(enabled = subSectionStack.isNotEmpty()) {
        subSectionStack = subSectionStack.dropLast(1)
    }

    fun sectionTitle(section: SettingsSection): String = when (section) {
        SettingsSection.GeneralPlayback -> strings.settingsGeneralPlayback
        SettingsSection.DjMix -> strings.settingsDjMix
        SettingsSection.Appearance -> strings.settingsAppearance
        SettingsSection.Slopless -> strings.settingsSlopless
        SettingsSection.Censorship -> strings.settingsCensorship
        SettingsSection.Network -> strings.settingsNetwork
        SettingsSection.Storage -> strings.settingsStorage
        SettingsSection.SidebarSections -> strings.settingsSidebarSections
        SettingsSection.Notifications -> strings.settingsNotifications
        SettingsSection.System -> strings.settingsSystem
        SettingsSection.OfflineRoom -> strings.settingsOfflineRoom
        SettingsSection.DevTools -> strings.settingsDevTools
    }

    CompositionLocalProvider(
        LocalInsideOnboarding provides true,
        LocalSettingsSectionNavigator provides { target ->
            if (subSectionStack.lastOrNull() != target) {
                subSectionStack = subSectionStack + target
            }
        },
    ) {
        BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(
                when {
                    state.isNewYearThemeActive && isDark -> Color(0xCC030812)
                    state.isNewYearThemeActive -> Color(0x990A1E33)
                    isDark -> Color.Black.copy(alpha = 0.78f)
                    else -> Color.Black.copy(alpha = 0.56f)
                },
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        val compact = maxWidth < 680.dp
        val cardShape = if (compact) RoundedCornerShape(0.dp) else RoundedCornerShape(24.dp)
        val containerModifier = if (compact) {
            Modifier
                .fillMaxSize()
                .background(colors.backgroundColorPrimaryEnabledBasic)
                .safeDrawingPadding()
                .padding(top = LocalWindowControlsHeight.current)
        } else {
            Modifier
                .padding(top = LocalWindowControlsHeight.current)
                .padding(24.dp)
                .widthIn(max = 720.dp)
                .heightIn(max = 760.dp)
                .fillMaxWidth()
                .clip(cardShape)
                .background(colors.backgroundColorPrimaryEnabledContent)
                .border(1.dp, colors.outlineColorPrimaryDisabled, cardShape)
        }

        if (state.isNewYearThemeActive && !compact) {
            WinterSnowOverlay(
                animate = state.waveMotion,
                smoothMotion = state.smoothMotion,
                active = !LocalSplashVisible.current,
                darkTheme = true,
                flakeCount = 32,
                alphaScale = 0.65f,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Column(modifier = containerModifier) {
            // Header + step selector
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (compact) 20.dp else 24.dp,
                        end = if (compact) 20.dp else 24.dp,
                        top = if (compact) 16.dp else 24.dp,
                        bottom = 14.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        YaWaveLogoMark(size = 28.dp)
                        Text(
                            text = if (state.accountName.isNotBlank()) {
                                strings.onboardingWelcome(state.accountName)
                            } else {
                                strings.onboardingWelcomeDefault
                            },
                            fontFamily = typo.bodyFontFamily,
                            fontSize = if (compact) 20.sp else 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    AnimatedContent(
                        targetState = safeStep,
                        transitionSpec = {
                            val forward = targetState > initialState
                            val enter = slideInVertically(
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                initialOffsetY = { if (forward) it / 2 else -it / 2 },
                            ) + fadeIn(tween(durationMillis = 180))
                            val exit = slideOutVertically(
                                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                                targetOffsetY = { if (forward) -it / 2 else it / 2 },
                            ) + fadeOut(tween(durationMillis = 140))
                            enter.togetherWith(exit)
                        },
                        label = "onboardingStepCounter",
                    ) { stepIndex ->
                        Text(
                            text = "${stepIndex + 1} / ${OnboardingSteps.size}",
                            color = colors.controlsColorPrimaryTextEnabled,
                            fontSize = typo.fontSizeLabelS,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Horizontal scrollable step pills
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OnboardingSteps.forEachIndexed { idx, section ->
                        val selected = idx == safeStep
                        val pillBackground by animateColorAsState(
                            targetValue = if (selected) {
                                colors.controlsColorSecondaryOutlineSelected
                            } else {
                                colors.controlsColorSecondaryDefaultEnabled
                            },
                            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                            label = "onboardingPillBg",
                        )
                        val pillBorderColor by animateColorAsState(
                            targetValue = if (selected) {
                                colors.controlsColorSecondaryOutlineSelectedStroke
                            } else {
                                Color.Transparent
                            },
                            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                            label = "onboardingPillBorder",
                        )
                        val pillTextColor by animateColorAsState(
                            targetValue = if (selected) {
                                colors.controlsColorPrimaryTextEnabledVariant
                            } else {
                                colors.controlsColorPrimaryTextEnabled
                            },
                            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                            label = "onboardingPillText",
                        )
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(RoundedCornerShape(100.dp))
                                .background(pillBackground)
                                .border(1.dp, pillBorderColor, RoundedCornerShape(100.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    subSectionStack = emptyList()
                                    currentStep = idx
                                }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = sectionTitle(section),
                                color = pillTextColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            YaDivider(color = colors.outlineColorPrimaryDisabled)

            // Active settings section content with directional slide + fade transition
            AnimatedContent(
                targetState = OnboardingViewKey(
                    stepIndex = safeStep,
                    subDepth = subSectionStack.size,
                    section = displayedSection,
                ),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
                transitionSpec = {
                    val forward = when {
                        targetState.stepIndex != initialState.stepIndex -> targetState.stepIndex > initialState.stepIndex
                        targetState.subDepth != initialState.subDepth -> targetState.subDepth > initialState.subDepth
                        else -> true
                    }
                    val enterSlide = slideInHorizontally(
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                        initialOffsetX = { fullWidth ->
                            val delta = (fullWidth * 0.14f).toInt().coerceAtLeast(24)
                            if (forward) delta else -delta
                        },
                    )
                    val exitSlide = slideOutHorizontally(
                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                        targetOffsetX = { fullWidth ->
                            val delta = (fullWidth * 0.10f).toInt().coerceAtLeast(18)
                            if (forward) -delta else delta
                        },
                    )
                    (enterSlide + fadeIn(tween(durationMillis = 220, delayMillis = 40, easing = FastOutSlowInEasing)))
                        .togetherWith(
                            exitSlide + fadeOut(tween(durationMillis = 160, easing = FastOutSlowInEasing)),
                        )
                        .using(SizeTransform(clip = false))
                },
                label = "onboardingStepContent",
            ) { viewKey ->
                val section = viewKey.section
                val isSubSection = viewKey.subDepth > 0
                val stepScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(stepScroll)
                        .padding(horizontal = if (compact) 20.dp else 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    if (isSubSection) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            YaCircleButton(
                                icon = YaIconId.ArrowLeftSmall,
                                onClick = { subSectionStack = subSectionStack.dropLast(1) },
                                size = 32.dp,
                                iconSize = 16.dp,
                                contentDescription = strings.back,
                            )
                            Text(
                                text = sectionTitle(section),
                                fontFamily = typo.bodyFontFamily,
                                fontSize = if (compact) 19.sp else 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.controlsColorPrimaryTextEnabledVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = sectionTitle(section),
                            fontFamily = typo.bodyFontFamily,
                            fontSize = if (compact) 19.sp else 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                        )
                    }

                    when (section) {
                        SettingsSection.GeneralPlayback -> GeneralPlaybackSettingsContent(state, store)
                        SettingsSection.DjMix -> DjSettingsContent(state, store)
                        SettingsSection.Appearance -> AppearanceSettingsContent(state, store)
                        SettingsSection.Slopless -> SloplessSettingsContent(state, store)
                        SettingsSection.Censorship -> CensorshipSettingsContent(state, store)
                        SettingsSection.Network -> NetworkSettingsContent(state, store)
                        SettingsSection.Storage -> StorageSettingsContent(state, store)
                        SettingsSection.SidebarSections -> SidebarSectionsSettingsContent(state, store)
                        SettingsSection.Notifications -> NotificationsSettingsContent(state, store)
                        SettingsSection.System -> SystemSettingsContent(state, store)
                        SettingsSection.OfflineRoom -> OfflineRoomSettingsContent(state, store)
                        SettingsSection.DevTools -> DevToolsSettingsContent(state, store)
                    }
                }
            }

            // Pinned footer navigation bar
            YaDivider(color = colors.outlineColorPrimaryDisabled)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (compact) 16.dp else 24.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .height(42.dp)
                        .clip(RoundedCornerShape(100.dp))
                        .background(colors.controlsColorSecondaryDefaultEnabled)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = store::completeOnboarding)
                        .padding(horizontal = if (compact) 14.dp else 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.onboardingSkip,
                        color = colors.controlsColorPrimaryTextEnabled,
                        fontSize = typo.fontSizeLabelM,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.weight(1f))

                AnimatedVisibility(
                    visible = subSectionStack.isNotEmpty() || !isFirstStep,
                    enter = fadeIn(tween(durationMillis = 180)) + expandHorizontally(
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    ),
                    exit = fadeOut(tween(durationMillis = 140)) + shrinkHorizontally(
                        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                    ),
                ) {
                    Box(
                        modifier = Modifier
                            .height(42.dp)
                            .clip(RoundedCornerShape(100.dp))
                            .background(colors.controlsColorSecondaryDefaultEnabled)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                if (subSectionStack.isNotEmpty()) {
                                    subSectionStack = subSectionStack.dropLast(1)
                                } else {
                                    currentStep = (safeStep - 1).coerceAtLeast(0)
                                }
                            }
                            .padding(horizontal = if (compact) 14.dp else 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = strings.back,
                            color = colors.controlsColorPrimaryTextEnabledVariant,
                            fontSize = typo.fontSizeLabelM,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .height(42.dp)
                        .clip(RoundedCornerShape(100.dp))
                        .background(colors.controlsColorPrimaryDefaultEnabled)
                        .animateContentSize(tween(durationMillis = 220, easing = FastOutSlowInEasing))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            if (subSectionStack.isNotEmpty()) {
                                subSectionStack = emptyList()
                            }
                            if (isLastStep) {
                                store.completeOnboarding()
                            } else {
                                currentStep = (safeStep + 1).coerceAtMost(OnboardingSteps.lastIndex)
                            }
                        }
                        .padding(horizontal = if (compact) 16.dp else 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = isLastStep,
                        transitionSpec = {
                            fadeIn(tween(durationMillis = 180))
                                .togetherWith(fadeOut(tween(durationMillis = 120)))
                        },
                        label = "onboardingPrimaryAction",
                    ) { last ->
                        Text(
                            text = if (last) strings.onboardingFinish else strings.next,
                            color = colors.controlsColorPrimaryOnDefaultEnabled,
                            fontSize = typo.fontSizeLabelM,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (state.isNewYearThemeActive && compact) {
            WinterSnowOverlay(
                animate = state.waveMotion,
                smoothMotion = state.smoothMotion,
                active = !LocalSplashVisible.current,
                darkTheme = isDark,
                flakeCount = 24,
                alphaScale = 0.42f,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    }
}

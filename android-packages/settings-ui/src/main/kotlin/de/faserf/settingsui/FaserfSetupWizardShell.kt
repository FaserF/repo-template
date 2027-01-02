// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.settingsui.R

data class SetupWizardStepSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val iconKey: String = "settings",
    val completed: Boolean = false,
)

/**
 * Centralized Adaptive Out-of-Box Experience (OOBE) wizard shell:
 * - Phone: Pixel 11 Pro / Android 18 Beta Dynamic Monet Light/Dark step flow with sticky bottom bar.
 * - Android TV: Google TV Streamer 2-column D-Pad step rail + elevated card & focus pills.
 */
@Composable
fun FaserfSetupWizardShell(
    steps: List<SetupWizardStepSpec>,
    activeIndex: Int,
    primaryLabel: String,
    onPrimary: () -> Unit,
    modifier: Modifier = Modifier,
    backLabel: String? = null,
    onBack: (() -> Unit)? = null,
    skipLabel: String? = null,
    onSkip: (() -> Unit)? = null,
    isTv: Boolean = detectIsTelevision(LocalContext.current),
    scrollableBody: Boolean = true,
    content: @Composable (step: SetupWizardStepSpec) -> Unit,
) {
    if (steps.isEmpty()) return
    val clampedIdx = activeIndex.coerceIn(0, steps.lastIndex)
    val activeStep = steps[clampedIdx]

    if (isTv) {
        TvSetupWizardLayout(
            steps = steps,
            activeIndex = clampedIdx,
            activeStep = activeStep,
            primaryLabel = primaryLabel,
            onPrimary = onPrimary,
            backLabel = backLabel,
            onBack = onBack,
            skipLabel = skipLabel,
            onSkip = onSkip,
            scrollableBody = scrollableBody,
            modifier = modifier,
            content = content,
        )
    } else {
        val context = LocalContext.current
        val isDark = isSystemInDarkTheme()
        val scheme = remember(isDark, context) {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                }
                isDark -> darkColorScheme()
                else -> lightColorScheme()
            }
        }
        MaterialTheme(colorScheme = scheme) {
            PhoneSetupWizardLayout(
                steps = steps,
                activeIndex = clampedIdx,
                activeStep = activeStep,
                isDark = isDark,
                primaryLabel = primaryLabel,
                onPrimary = onPrimary,
                backLabel = backLabel,
                onBack = onBack,
                skipLabel = skipLabel,
                onSkip = onSkip,
                scrollableBody = scrollableBody,
                modifier = modifier,
                content = content,
            )
        }
    }
}

@Composable
private fun PhoneSetupWizardLayout(
    steps: List<SetupWizardStepSpec>,
    activeIndex: Int,
    activeStep: SetupWizardStepSpec,
    isDark: Boolean,
    primaryLabel: String,
    onPrimary: () -> Unit,
    backLabel: String?,
    onBack: (() -> Unit)?,
    skipLabel: String?,
    onSkip: (() -> Unit)?,
    scrollableBody: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable (step: SetupWizardStepSpec) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val (iconBg, iconTint) = SettingsIconsAndPalette.tintPair(SettingsTone.PRIMARY, isDark)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (onBack != null && !backLabel.isNullOrBlank()) {
                            TextButton(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onBack()
                            }) { Text(backLabel) }
                        }
                        if (onSkip != null && !skipLabel.isNullOrBlank()) {
                            TextButton(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSkip()
                            }) { Text(skipLabel) }
                        }
                    }
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPrimary()
                        },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(primaryLabel, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                steps.forEachIndexed { idx, _ ->
                    val filled = idx <= activeIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (filled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceContainerHighest,
                            ),
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            AnimatedContent(
                targetState = activeStep,
                transitionSpec = {
                    (fadeIn() + slideInHorizontally { it / 6 }) togetherWith
                        (fadeOut() + slideOutHorizontally { -it / 6 })
                },
                label = "phone_oobe_step",
                modifier = Modifier.weight(1f),
            ) { step ->
                val stepColModifier = if (scrollableBody) {
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxSize()
                }
                Column(
                    modifier = stepColModifier,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(if (scrollableBody) 56.dp else 44.dp).clip(CircleShape).background(iconBg),
                        ) {
                            Icon(
                                imageVector = SettingsIconsAndPalette.iconFor(step.iconKey),
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(if (scrollableBody) 28.dp else 22.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = step.title,
                                style = if (scrollableBody) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = step.subtitle,
                                style = if (scrollableBody) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (scrollableBody) {
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                content(step)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    } else {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            content(step)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvSetupWizardLayout(
    steps: List<SetupWizardStepSpec>,
    activeIndex: Int,
    activeStep: SetupWizardStepSpec,
    primaryLabel: String,
    onPrimary: () -> Unit,
    backLabel: String?,
    onBack: (() -> Unit)?,
    skipLabel: String?,
    onSkip: (() -> Unit)?,
    scrollableBody: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable (step: SetupWizardStepSpec) -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xFF162033), Color(0xFF0B0E14))))
            .padding(horizontal = 48.dp, vertical = 36.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp), modifier = Modifier.fillMaxSize()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.width(300.dp).fillMaxHeight(),
            ) {
                Text(stringResource(R.string.settings_setup_title), fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = TvSettingsColors.IdleText)
                Spacer(Modifier.height(8.dp))
                steps.forEachIndexed { idx, step ->
                    val current = idx == activeIndex
                    val done = step.completed || idx < activeIndex
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (current) Color(0x28FFFFFF) else Color.Transparent)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Icon(
                            imageVector = if (done) Icons.Rounded.CheckCircle else SettingsIconsAndPalette.iconFor(step.iconKey),
                            contentDescription = null,
                            tint = if (done) MaterialTheme.colorScheme.tertiary else if (current) Color.White else TvSettingsColors.MutedText,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = step.title,
                            fontSize = 15.sp,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (current) Color.White else TvSettingsColors.MutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                AnimatedContent(
                    targetState = activeStep,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "tv_oobe_step",
                    modifier = Modifier.weight(1f),
                ) { step ->
                    val stepColModifier = if (scrollableBody) {
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    } else {
                        Modifier.fillMaxSize()
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = stepColModifier,
                    ) {
                        Text(step.title, fontSize = if (scrollableBody) 30.sp else 24.sp, fontWeight = FontWeight.SemiBold, color = TvSettingsColors.IdleText)
                        Text(step.subtitle, fontSize = if (scrollableBody) 16.sp else 14.sp, color = TvSettingsColors.MutedText)
                        if (scrollableBody) {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = TvSettingsColors.OverlaySurface,
                                modifier = Modifier.fillMaxWidth().border(1.dp, TvSettingsColors.IdleBorder, RoundedCornerShape(24.dp)),
                            ) {
                                Column(modifier = Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    content(step)
                                }
                            }
                        } else {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                content(step)
                            }
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 18.dp),
                ) {
                    TvWizardActionPill(label = primaryLabel, primary = true, onClick = onPrimary)
                    if (onBack != null && !backLabel.isNullOrBlank()) {
                        TvWizardActionPill(label = backLabel, primary = false, onClick = onBack)
                    }
                    if (onSkip != null && !skipLabel.isNullOrBlank()) {
                        TvWizardActionPill(label = skipLabel, primary = false, onClick = onSkip)
                    }
                }
            }
        }
    }
}

@Composable
private fun TvWizardActionPill(label: String, primary: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, label = "tvOobeBtnScale")
    val bg = when {
        focused -> TvSettingsColors.FocusPillBg
        primary -> Color(0x3838BDF8)
        else -> TvSettingsColors.IdlePillBg
    }
    val fg = if (focused) TvSettingsColors.FocusPillText else TvSettingsColors.IdleText
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else Color(0x22FFFFFF), RoundedCornerShape(999.dp))
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text(label, color = fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

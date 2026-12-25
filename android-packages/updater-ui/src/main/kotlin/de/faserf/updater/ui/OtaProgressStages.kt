// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.components.FaserfPulsingLogoWithCaption
import de.faserf.designsystem.components.FaserfWavyProgressRing
import de.faserf.designsystem.motion.rememberEntranceScale
import java.text.NumberFormat
import java.util.Locale

private val WavyRingSize = 212.dp

/** Expressive wavy download ring showing localized %, transferred MB, smoothed speed, and ETA. */
@Composable
fun OtaDownloadingStage(
    progressPercent: Int,
    downloadedBytes: Long,
    totalBytes: Long,
    speedBytesPerSec: Long,
    etaSeconds: Long?,
    waitingForNetwork: Boolean,
    modifier: Modifier = Modifier,
) {
    val hasTotal = totalBytes > 0L
    val isStreaming = !hasTotal && downloadedBytes > 0L
    val targetFraction = if (hasTotal) {
        (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        (progressPercent.coerceIn(0, 100)) / 100f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f),
        label = "ota_download_progress",
    )
    val scale by rememberEntranceScale(from = 0.86f, dampingRatio = Spring.DampingRatioLowBouncy)
    val locale = LocalConfiguration.current.locales[0]
    val percentText = remember(locale, targetFraction) {
        NumberFormat.getPercentInstance(locale).format(targetFraction)
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(WavyRingSize).scale(scale),
            contentAlignment = Alignment.Center,
        ) {
            FaserfWavyProgressRing(
                progress = if (isStreaming || waitingForNetwork) null else ({ animatedProgress }),
                wavelength = 30.dp,
                modifier = Modifier.fillMaxSize(),
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!isStreaming) {
                    Text(
                        text = percentText,
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                val sizeLabel = when {
                    waitingForNetwork -> stringResource(R.string.update_waiting_for_network)
                    hasTotal -> stringResource(
                        R.string.update_size_of_total,
                        formatMegabytes(downloadedBytes),
                        formatMegabytes(totalBytes),
                    )
                    downloadedBytes > 0L -> stringResource(R.string.update_downloaded_only, formatMegabytes(downloadedBytes))
                    else -> null
                }
                if (sizeLabel != null) {
                    Text(
                        text = sizeLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (!waitingForNetwork && speedBytesPerSec > 0L) {
            val speedLabel = formatSpeed(speedBytesPerSec)
            val etaLabel = etaSeconds?.let { formatEta(it) }
            Text(
                text = if (etaLabel != null) stringResource(R.string.update_speed_eta, speedLabel, etaLabel)
                else speedLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** Pulsing branded installation status indicator. */
@Composable
fun OtaInstallingStage(
    caption: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
        FaserfPulsingLogoWithCaption(
            icon = Icons.Rounded.SystemUpdate,
            caption = caption,
            subtitle = subtitle,
        )
    }
}

/** Spring-scaled completion badge. */
@Composable
fun OtaSuccessStage(
    version: String,
    modifier: Modifier = Modifier,
) {
    val scale by rememberEntranceScale(from = 0.6f, dampingRatio = Spring.DampingRatioMediumBouncy)
    val successColor = Color(0xFF34D399)
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = successColor.copy(alpha = 0.16f),
            modifier = Modifier.size(84.dp).scale(scale),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = successColor, modifier = Modifier.size(44.dp))
            }
        }
        Text(
            text = stringResource(R.string.update_up_to_date_version, version.removePrefix("v")),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun OtaMeteredConfirmDialog(
    sizeLabel: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_metered_title)) },
        text = {
            Text(
                if (!sizeLabel.isNullOrBlank()) stringResource(R.string.update_metered_message_size, sizeLabel)
                else stringResource(R.string.update_metered_message),
            )
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text(stringResource(R.string.update_metered_download_anyway)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_action_cancel)) }
        },
        shape = RoundedCornerShape(24.dp),
    )
}

@Composable
private fun formatEta(seconds: Long): String = if (seconds < 60L) {
    val s = seconds.coerceAtLeast(1L).toInt()
    pluralStringResource(R.plurals.update_eta_seconds, s, s)
} else {
    val m = ((seconds + 59L) / 60L).toInt()
    pluralStringResource(R.plurals.update_eta_minutes, m, m)
}

private fun formatMegabytes(bytes: Long): String =
    String.format(Locale.US, "%.1f MB", bytes.coerceAtLeast(0L) / (1024.0 * 1024.0))

private fun formatSpeed(bytesPerSec: Long): String = if (bytesPerSec >= 1024L * 1024L) {
    String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
} else {
    String.format(Locale.US, "%.0f KB/s", (bytesPerSec / 1024.0).coerceAtLeast(1.0))
}

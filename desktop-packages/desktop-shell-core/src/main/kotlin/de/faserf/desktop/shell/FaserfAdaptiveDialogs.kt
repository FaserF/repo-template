// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Scroll-safe AlertDialog wrapper for narrow desktop windows with FlowRow action buttons.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FaserfScrollableAlertDialog(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    maxContentHeightDp: Int = 460,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier.widthIn(max = 580.dp),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxContentHeightDp.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                dismissButton?.invoke()
                confirmButton()
            }
        },
    )
}

/**
 * Reusable Desktop QR / device-code authentication modal for Quick-Connect, OIDC, or pairing.
 */
@Composable
fun FaserfQrAuthDialog(
    title: String,
    subtitle: String,
    code: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    badgeLabel: String = "DEVICE AUTH",
    verifyUrl: String = "",
    closeLabel: String = "Close",
    qrContent: (@Composable () -> Unit)? = null,
    extraActions: (@Composable () -> Unit)? = null,
) {
    val palette = LocalFaserfPalette.current
    FaserfScrollableAlertDialog(
        title = title,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        confirmButton = {
            extraActions?.invoke()
            TextButton(onClick = onDismissRequest) {
                Text(closeLabel)
            }
        },
    ) {
        Text(
            text = badgeLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            ),
            color = palette.accent,
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = FaserfColors.TextMuted,
            )
        }
        if (qrContent != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White)
                    .padding(12.dp),
            ) {
                qrContent()
            }
        }
        if (code.isNotBlank()) {
            Surface(
                modifier = Modifier.align(Alignment.CenterHorizontally),
                shape = RoundedCornerShape(12.dp),
                color = palette.accent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.38f)),
            ) {
                Text(
                    text = code,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp,
                    ),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                )
            }
        }
        if (verifyUrl.isNotBlank()) {
            Text(
                text = verifyUrl,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = FaserfColors.TextMuted,
            )
        }
    }
}

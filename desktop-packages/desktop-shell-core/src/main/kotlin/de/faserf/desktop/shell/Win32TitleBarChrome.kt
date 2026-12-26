// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.FilterNone
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Win32 `WM_NCHITTEST` constants for Windows 11 Snap Layouts & custom titlebars. */
object Win32HitTestCodes {
    const val HTCLIENT = 1
    const val HTCAPTION = 2
    const val HTMINBUTTON = 8
    const val HTMAXBUTTON = 9
    const val HTCLOSE = 20
}

/** Pure-Kotlin geometry spec enabling Win32 `WM_NCHITTEST` Snap Layouts hover on Maximize. */
data class WindowHitTestSpec(
    val titleBarHeightPx: Int,
    val captionButtonWidthPx: Int,
    val interactiveExcludeLeftPx: Int = 0,
    val interactiveExcludeRightPx: Int = 0,
) {
    fun resolveHitTest(x: Int, y: Int, windowWidthPx: Int): Int {
        if (y < 0 || y >= titleBarHeightPx || x < 0 || x >= windowWidthPx) return Win32HitTestCodes.HTCLIENT
        val rightEdge = windowWidthPx
        val closeStart = rightEdge - captionButtonWidthPx
        val maxStart = closeStart - captionButtonWidthPx
        val minStart = maxStart - captionButtonWidthPx
        return when {
            x >= closeStart -> Win32HitTestCodes.HTCLOSE
            x >= maxStart -> Win32HitTestCodes.HTMAXBUTTON
            x >= minStart -> Win32HitTestCodes.HTMINBUTTON
            x < interactiveExcludeLeftPx -> Win32HitTestCodes.HTCLIENT
            x >= minStart - interactiveExcludeRightPx -> Win32HitTestCodes.HTCLIENT
            else -> Win32HitTestCodes.HTCAPTION
        }
    }
}

/** Integrated Windows 11 TitleBar with optional search pill, quick-action slot, and caption buttons. */
@Composable
fun FaserfWin32TitleBar(
    title: String,
    isMaximized: Boolean = false,
    searchPlaceholder: String? = null,
    onSearchClick: (() -> Unit)? = null,
    onMinimize: () -> Unit = {},
    onToggleMaximize: () -> Unit = {},
    onClose: () -> Unit = {},
    leadingBadge: (@Composable RowScope.() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFaserfPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .background(palette.surface.copy(alpha = 0.88f))
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = palette.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (leadingBadge != null) {
            Spacer(Modifier.width(8.dp))
            leadingBadge()
        }
        Spacer(Modifier.weight(1f))
        if (searchPlaceholder != null && onSearchClick != null) {
            val searchInteraction = remember { MutableInteractionSource() }
            val searchShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .clip(searchShape)
                    .background(palette.surfaceElevated.copy(alpha = 0.85f))
                    .faserfDesktopFocusRing(searchInteraction, searchShape)
                    .faserfPointerHand()
                    .clickable(
                        interactionSource = searchInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onSearchClick,
                    )
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(13.dp))
                Text(searchPlaceholder, color = palette.textMuted, fontSize = 11.sp, maxLines = 1)
                Text("Ctrl+K", color = palette.textMuted.copy(alpha = 0.7f), fontSize = 10.sp)
            }
            Spacer(Modifier.weight(1f))
        }
        if (actions != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                actions()
            }
            Spacer(Modifier.width(6.dp))
        }
        TitleBarCaptionButton(onClick = onMinimize, hoverColor = palette.hoverTint, contentDescription = "Minimize") {
            Icon(Icons.Filled.Minimize, contentDescription = null, tint = palette.text, modifier = Modifier.size(15.dp))
        }
        TitleBarCaptionButton(onClick = onToggleMaximize, hoverColor = palette.hoverTint, contentDescription = if (isMaximized) "Restore" else "Maximize") {
            Icon(
                if (isMaximized) Icons.Filled.FilterNone else Icons.Filled.CropSquare,
                contentDescription = null,
                tint = palette.text,
                modifier = Modifier.size(13.dp),
            )
        }
        TitleBarCaptionButton(onClick = onClose, hoverColor = Color(0xFFE81123), contentDescription = "Close") {
            Icon(Icons.Filled.Close, contentDescription = null, tint = palette.text, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun TitleBarCaptionButton(
    onClick: () -> Unit,
    hoverColor: Color,
    contentDescription: String,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .width(46.dp)
            .fillMaxHeight()
            .faserfDesktopFocusRing(interaction, RoundedCornerShape(0.dp))
            .hoverable(interaction)
            .background(if (hovered) hoverColor else Color.Transparent)
            .faserfPointerHand()
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

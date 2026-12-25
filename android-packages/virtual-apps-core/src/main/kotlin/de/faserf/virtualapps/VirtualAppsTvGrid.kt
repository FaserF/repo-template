// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import de.faserf.virtualapps.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.dpad.explicitTabDownEntry
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfTvTokens

/**
 * 10-ft Android TV D-Pad grid for virtual apps.
 * Uses [FaserfGlassTier.TV_TONAL_GLASS] with zero live RenderNode blur.
 */
@Composable
internal fun VirtualAppsTvGrid(
    title: String,
    apps: List<VirtualAppManifest>,
    selectedCategory: VirtualAppCategory?,
    availableCapabilities: Set<String>,
    isOnline: Boolean,
    actionTarget: VirtualAppManifest?,
    isAliasEnabled: (VirtualAppManifest) -> Boolean,
    onSelectCategory: (VirtualAppCategory?) -> Unit,
    onOpenApp: (VirtualAppManifest) -> Unit,
    onRequestActions: (VirtualAppManifest) -> Unit,
    onDismissActions: () -> Unit,
    onPinShortcut: (VirtualAppManifest) -> Unit,
    onToggleAlias: (VirtualAppManifest, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val firstTileRequester = remember { FocusRequester() }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(FaserfDarkColors.Bg)
            .padding(horizontal = FaserfTvTokens.ShelfStartDp.dp, vertical = 28.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            color = FaserfDarkColors.Text,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(14.dp))
        ProvideFaserfTvPivotScroll {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .explicitTabDownEntry(firstTileRequester),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { onSelectCategory(null) },
                    label = { Text(stringResource(R.string.vapp_filter_all)) },
                    modifier = Modifier.faserfFocus(shape = RoundedCornerShape(999.dp)),
                )
                VirtualAppCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { onSelectCategory(cat) },
                        label = { Text(cat.displayName) },
                        modifier = Modifier.faserfFocus(shape = RoundedCornerShape(999.dp)),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.weight(1f),
            ) {
                itemsIndexed(apps, key = { _, app -> app.id }) { index, app ->
                    val availability = VirtualAppRegistry.resolveAvailability(app, availableCapabilities, isOnline)
                    TvVirtualAppTile(
                        app = app,
                        availability = availability,
                        modifier = if (index == 0) Modifier.focusRequester(firstTileRequester) else Modifier,
                        onOpen = { onOpenApp(app) },
                        onActions = { onRequestActions(app) },
                    )
                }
            }
        }
    }

    if (actionTarget != null) {
        val aliasOn = isAliasEnabled(actionTarget)
        AlertDialog(
            onDismissRequest = onDismissActions,
            containerColor = FaserfDarkColors.Surface2,
            title = { Text(actionTarget.title, color = FaserfDarkColors.Text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(actionTarget.subtitle, color = FaserfDarkColors.TextMuted)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.vapp_standalone_icon), color = FaserfDarkColors.Text)
                        Switch(checked = aliasOn, onCheckedChange = { enabled -> onToggleAlias(actionTarget, enabled) })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onOpenApp(actionTarget); onDismissActions() }) { Text(stringResource(R.string.vapp_action_open)) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onPinShortcut(actionTarget); onDismissActions() }) { Text(stringResource(R.string.vapp_action_pin)) }
                    TextButton(onClick = onDismissActions) { Text(stringResource(R.string.vapp_action_close)) }
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvVirtualAppTile(
    app: VirtualAppManifest,
    availability: VirtualAppAvailability,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onActions: () -> Unit,
) {
    val accent = VirtualAppIcons.accentFor(app)
    GlassSurface(
        tier = FaserfGlassTier.TV_TONAL_GLASS,
        shape = RoundedCornerShape(18.dp),
        fill = FaserfDarkColors.Surface2,
        borderColor = FaserfDarkColors.Border,
        modifier = modifier
            .fillMaxWidth()
            .faserfFocus(shape = RoundedCornerShape(18.dp))
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Menu) {
                    onActions()
                    true
                } else {
                    false
                }
            }
            .combinedClickable(onClick = onOpen, onLongClick = onActions),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(44.dp).clip(CircleShape).background(accent.copy(alpha = 0.22f)),
            ) {
                Icon(VirtualAppIcons.iconFor(app.iconKey), contentDescription = null, tint = accent)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = app.title,
                style = MaterialTheme.typography.titleMedium,
                color = FaserfDarkColors.Text,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = when (availability) {
                    VirtualAppAvailability.Available -> app.subtitle
                    is VirtualAppAvailability.OfflineLimited -> "Offline"
                    is VirtualAppAvailability.MissingCapability -> "Needs ${availability.capability}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = when (availability) {
                    VirtualAppAvailability.Available -> FaserfDarkColors.TextMuted
                    is VirtualAppAvailability.OfflineLimited -> Color(0xFFF5A91F)
                    is VirtualAppAvailability.MissingCapability -> Color(0xFFF75D59)
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

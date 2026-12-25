// SPDX-License-Identifier: MIT
package de.faserf.designsystem.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed

/** Ambient [SharedTransitionScope] provided by [FaserfSharedTransitionHost]. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

/** Ambient [AnimatedVisibilityScope] paired with [LocalSharedTransitionScope]. */
val LocalAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Shared-element transition host providing [LocalSharedTransitionScope] to descendants.
 * Modifiers [faserfSharedArtwork] and [faserfSharedCardBounds] degrade to graceful no-ops
 * when rendered outside a [FaserfSharedTransitionHost] or without an active visibility scope.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun FaserfSharedTransitionHost(
    modifier: Modifier = Modifier,
    content: @Composable SharedTransitionScope.() -> Unit,
) {
    SharedTransitionLayout(modifier = modifier) {
        CompositionLocalProvider(LocalSharedTransitionScope provides this) {
            content()
        }
    }
}

/** Provides an [AnimatedVisibilityScope] to nested shared-element modifiers. */
@Composable
fun ProvideFaserfAnimatedVisibilityScope(
    scope: AnimatedVisibilityScope,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalAnimatedVisibilityScope provides scope, content = content)
}

/**
 * Applies a Compose shared-element transition for album artwork / poster thumbnails.
 * Gracefully becomes a no-op outside a [FaserfSharedTransitionHost] / [AnimatedVisibilityScope].
 */
@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.faserfSharedArtwork(
    key: Any,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
): Modifier = composed {
    val stScope = sharedTransitionScope ?: LocalSharedTransitionScope.current
    val avScope = animatedVisibilityScope ?: LocalAnimatedVisibilityScope.current
    if (stScope != null && avScope != null) {
        with(stScope) {
            this@composed.sharedElement(
                sharedContentState = rememberSharedContentState(key = "artwork_$key"),
                animatedVisibilityScope = avScope,
            )
        }
    } else {
        this
    }
}

/**
 * Applies a Compose shared-bounds transition for morphing cards, list rows, and player sheets.
 * Gracefully becomes a no-op outside a [FaserfSharedTransitionHost] / [AnimatedVisibilityScope].
 */
@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.faserfSharedCardBounds(
    key: Any,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
): Modifier = composed {
    val stScope = sharedTransitionScope ?: LocalSharedTransitionScope.current
    val avScope = animatedVisibilityScope ?: LocalAnimatedVisibilityScope.current
    if (stScope != null && avScope != null) {
        with(stScope) {
            this@composed.sharedBounds(
                sharedContentState = rememberSharedContentState(key = "card_$key"),
                animatedVisibilityScope = avScope,
                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(),
            )
        }
    } else {
        this
    }
}

package com.v2ray.ang.ui.components

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollIndicatorState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.InteractiveScrollbarDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.interactiveScrollbar
import androidx.compose.material3.nonInteractiveScrollbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow

private const val ThumbAlpha = 0.7f
private val ScreenScrollbarMinThumb = 48.dp

@Immutable
data class ScrollbarConfig(
    val thickness: Dp = 8.dp,
    val minThumbSize: Dp = 24.dp,
    val padding: Dp = 2.dp,
    val fadeOutDurationMs: Int = 1500,
    val fadeAnimDurationMs: Int = 300,
    val isFadeEnabled: Boolean = true,
    val isInteractive: Boolean = true
) {
    companion object {
        val Compact = ScrollbarConfig()
        val Dropdown = Compact.copy(thickness = 4.dp, isFadeEnabled = false, isInteractive = false)
        val Screen = Compact.copy(
            minThumbSize = ScreenScrollbarMinThumb
        )
    }
}

internal fun scrollbarDelta(fraction: Float, contentSize: Int, viewportSize: Int, scrollOffset: Int): Float {
    // ScrollIndicatorState may report Int.MAX_VALUE before its measurements are available.
    if (!fraction.isFinite() || viewportSize <= 0 || contentSize <= viewportSize ||
        contentSize == Int.MAX_VALUE || scrollOffset == Int.MAX_VALUE
    ) return 0f

    return fraction.coerceIn(0f, 1f) * (contentSize - viewportSize) - scrollOffset
}

private data class ScrollbarTarget(val fraction: Float, val viewportSize: Int)

@Composable
private fun Modifier.m3Scrollbar(
    orientation: Orientation,
    config: ScrollbarConfig,
    scrollableState: ScrollableState
): Modifier {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val indicator = scrollableState.scrollIndicatorState
    if (!lifecycleState.isAtLeast(Lifecycle.State.RESUMED) || indicator == null) return this

    val color = MaterialTheme.colorScheme.secondary
    if (!config.isInteractive) {
        return nonInteractiveScrollbar(
            state = indicator,
            orientation = orientation,
            thumbColor = color.copy(alpha = ThumbAlpha),
            trackColor = Color.Transparent,
            thickness = config.thickness,
            thumbMinLength = config.minThumbSize,
            thumbMaxLengthFraction = 1f,
            isFadeEnabled = config.isFadeEnabled,
            fadeDelayMillis = config.fadeOutDurationMs,
            fadeDurationMillis = config.fadeAnimDurationMs,
            mainAxisTrackInset = config.padding,
            crossAxisTrackInset = config.padding
        )
    }

    val onScrollTarget = rememberScrollbarScroll(scrollableState, indicator)
    return interactiveScrollbar(
        state = indicator,
        orientation = orientation,
        onThumbDrag = onScrollTarget,
        // Keep track taps from jumping the list; quick scrolling starts on the native thumb.
        onTrackPress = {},
        thickness = config.thickness,
        thumbMinLength = config.minThumbSize,
        thumbMaxLengthFraction = 1f,
        isFadeEnabled = config.isFadeEnabled,
        fadeDelayMillis = config.fadeOutDurationMs,
        fadeDurationMillis = config.fadeAnimDurationMs,
        mainAxisTrackInset = config.padding,
        crossAxisTrackInset = config.padding,
        colors = InteractiveScrollbarDefaults.colors(
            thumbColor = color.copy(alpha = ThumbAlpha),
            hoveredThumbColor = color,
            pressedThumbColor = color,
            draggedThumbColor = color,
            trackColor = Color.Transparent
        )
    )
}

@Composable
private fun rememberScrollbarScroll(
    scrollableState: ScrollableState,
    indicator: ScrollIndicatorState
): (Float) -> Unit {
    val targets = remember(scrollableState, indicator) { Channel<ScrollbarTarget>(Channel.CONFLATED) }
    LaunchedEffect(targets) {
        targets.receiveAsFlow().collectLatest { target ->
            scrollableState.scroll(MutatePriority.UserInput) {
                // The fraction belongs to the viewport that generated it, not a subsequent IME resize.
                val viewport = indicator.viewportSize
                if (target.viewportSize == viewport) {
                    val delta = scrollbarDelta(target.fraction, indicator.contentSize, viewport, indicator.scrollOffset)
                    if (delta != 0f) scrollBy(delta)
                }
            }
        }
    }
    return remember(targets, indicator) {
        { fraction: Float ->
            targets.trySend(ScrollbarTarget(fraction, indicator.viewportSize))
        }
    }
}

/** Chain before verticalScroll so the track stays in the viewport instead of moving with the content. */
@Composable
fun Modifier.verticalScrollbar(
    scrollState: ScrollState,
    config: ScrollbarConfig = ScrollbarConfig.Screen
): Modifier = m3Scrollbar(Orientation.Vertical, config, scrollState)

@Composable
fun Modifier.horizontalScrollbar(
    scrollState: ScrollState,
    config: ScrollbarConfig = ScrollbarConfig.Compact
): Modifier = m3Scrollbar(Orientation.Horizontal, config, scrollState)

@Composable
fun Modifier.verticalScrollbar(
    lazyListState: LazyListState,
    config: ScrollbarConfig = ScrollbarConfig.Screen
): Modifier = m3Scrollbar(Orientation.Vertical, config, lazyListState)

@Composable
fun Modifier.verticalScrollbar(
    lazyGridState: LazyGridState,
    config: ScrollbarConfig = ScrollbarConfig.Screen
): Modifier = m3Scrollbar(Orientation.Vertical, config, lazyGridState)


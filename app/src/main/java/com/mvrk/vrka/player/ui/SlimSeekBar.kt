package com.mvrk.vrka.player.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mvrk.vrka.VrkaTokens
import kotlin.math.roundToInt

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

@Composable
internal fun SlimSeekBar(
    fraction: Float,
    enabled: Boolean,
    onSeek: (Float) -> Unit,
    trackColor: Color,
    modifier: Modifier = Modifier,
    fillColor: Color = VrkaTokens.AccentLight,
    bufferedFraction: Float = 0f,
    bufferedColor: Color = fillColor.copy(alpha = 0.35f),
    thumbColor: Color = VrkaTokens.AccentLight,
    thumbSize: Dp = 14.dp,
    trackHeight: Dp = 3.5.dp,
    barHeight: Dp = 24.dp,
    onScrub: ((Float?) -> Unit)? = null,
    onInteractionChanged: ((Boolean) -> Unit)? = null,
) {
    var widthPx by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shown = (dragging ?: fraction).coerceIn(0f, 1f)
    val buffered = bufferedFraction.coerceIn(0f, 1f)
    val seek = rememberUpdatedState(onSeek)
    val scrub = rememberUpdatedState(onScrub)
    val interaction = rememberUpdatedState(onInteractionChanged)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    fun fractionAt(x: Float, width: Int): Float {
        if (width <= 0) return 0f
        return ((if (rtl) width - x else x) / width).coerceIn(0f, 1f)
    }

    val thumbScale by animateFloatAsState(
        targetValue = if (dragging != null) 1.28f else 1f,
        animationSpec = tween(durationMillis = 140),
        label = "seek_thumb_scale",
    )

    Box(
        modifier = modifier
            .height(barHeight)
            .onSizeChanged { widthPx = it.width }
            .pointerInput(enabled, rtl) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    seek.value(fractionAt(offset.x, size.width))
                }
            }
            .pointerInput(enabled, rtl) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val f = fractionAt(offset.x, size.width)
                        dragging = f
                        scrub.value?.invoke(f)
                        interaction.value?.invoke(true)
                    },
                    onHorizontalDrag = { change, _ ->
                        val f = fractionAt(change.position.x, size.width)
                        dragging = f
                        scrub.value?.invoke(f)
                    },
                    onDragEnd = {
                        dragging?.let { seek.value(it) }
                        dragging = null
                        scrub.value?.invoke(null)
                        interaction.value?.invoke(false)
                    },
                    onDragCancel = {
                        dragging = null
                        scrub.value?.invoke(null)
                        interaction.value?.invoke(false)
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(RoundedCornerShape(trackHeight / 2))
                .background(trackColor),
        ) {
            if (buffered > shown) {
                Box(
                    Modifier
                        .fillMaxWidth(buffered)
                        .fillMaxHeight()
                        .background(bufferedColor),
                )
            }
            Box(
                Modifier
                    .fillMaxWidth(shown)
                    .fillMaxHeight()
                    .background(fillColor),
            )
        }
        if (thumbSize > 0.dp && widthPx > 0) {
            Box(
                Modifier
                    .offset {
                        val travel = (widthPx - thumbSize.roundToPx()).coerceAtLeast(0)
                        val x = if (rtl) (travel * (1f - shown)).roundToInt() else (travel * shown).roundToInt()
                        IntOffset(x, 0)
                    }
                    .size(thumbSize)
                    .graphicsLayer {
                        scaleX = thumbScale
                        scaleY = thumbScale
                    }
                    .shadow(2.dp, CircleShape)
                    .background(thumbColor, CircleShape),
            )
        }
    }
}

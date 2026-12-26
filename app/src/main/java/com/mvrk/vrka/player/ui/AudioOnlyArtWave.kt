package com.mvrk.vrka.player.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.mvrk.vrka.R
import com.mvrk.vrka.ThumbnailStore
import com.mvrk.vrka.VrkaTokens
import com.mvrk.vrka.player.PlayableItem
import com.mvrk.vrka.player.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

private const val WAVE_BARS = 40

@Composable
internal fun AudioOnlyArtWave(
    player: Player,
    item: PlayableItem?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visible = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val status by player.status.collectAsStateWithLifecycle()
    val sampling = status.showsPause() && visible

    val localItem = item as? PlayableItem.LocalMedia
    val artBitmap by produceState<ImageBitmap?>(null, item?.mediaKey) {
        value = if (localItem != null) {
            ThumbnailStore.resolveOrFetch(
                context = context,
                url = localItem.thumbnailUrl,
                jobId = localItem.jobId,
                outputUris = localItem.outputUris,
            )
        } else {
            null
        }
    }

    val levels by produceState(FloatArray(WAVE_BARS), player, sampling) {
        val buf = FloatArray(WAVE_BARS)
        if (!sampling) {
            var cur = value
            var n = 0
            while (isActive && n < 12 && cur.any { it > 0.012f }) {
                cur = FloatArray(cur.size) { i -> cur[i] * 0.78f }
                value = cur
                n++
                delay(33L)
            }
            if (isActive && cur.any { it > 0.012f }) value = FloatArray(WAVE_BARS)
            return@produceState
        }
        while (isActive) {
            val n = withContext(Dispatchers.Default) { player.pcmLevels(buf) }
            if (n > 0) {
                if (n < buf.size) buf.fill(0f, n, buf.size)
                value = buf.copyOf()
            }
            delay(33L)
        }
    }

    val accent = VrkaTokens.AccentLight
    val placeholderBg = VrkaTokens.SurfaceInset
    val placeholderBorder = VrkaTokens.BorderSubtle
    val placeholderIcon = VrkaTokens.TextTertiary

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .background(Color.Black),
    ) {
        val side = minOf(maxHeight * 0.78f, maxWidth * 0.34f).coerceAtLeast(64.dp)
        if (artBitmap != null) {
            Image(
                bitmap = artBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .blur(28.dp),
            )
        }
        Box(
            Modifier
                .matchParentSize()
                .background(Color.Black.copy(alpha = 0.45f)),
        )
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(side)
                    .shadow(12.dp, RoundedCornerShape(12.dp))
                    .clip(RoundedCornerShape(12.dp))
                    .background(placeholderBg)
                    .border(0.75.dp, placeholderBorder, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (artBitmap != null) {
                    Image(
                        bitmap = artBitmap!!,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_audiotrack),
                        contentDescription = null,
                        tint = placeholderIcon,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(vertical = 8.dp),
            ) {
                val n = levels.size.coerceAtLeast(1)
                val gap = size.width * 0.014f
                val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(2f)
                val mid = size.height * 0.5f
                val maxH = minOf(size.height * 0.90f, side.toPx() * 1.4f)
                for (i in 0 until n) {
                    val lvl = levels[i].coerceIn(0f, 1f)
                    val h = (lvl * maxH).coerceAtLeast(3f)
                    drawRoundRect(
                        color = if (lvl > 0.15f) accent.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.55f),
                        topLeft = Offset(i * (barW + gap), mid - h * 0.5f),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(barW * 0.45f, barW * 0.45f),
                    )
                }
            }
        }
    }
}

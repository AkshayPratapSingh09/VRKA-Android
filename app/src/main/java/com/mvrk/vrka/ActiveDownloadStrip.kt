package com.mvrk.vrka

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember

@Composable
internal fun ActiveDownloadStrip(
    job: DownloadJob,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalVrkaColors.current
    val stripGlassTint = when {
        colors.isLight -> Color(0xEEFFFFFF)
        colors.background == Color.Black -> Color(0xF2000000)
        else -> Color(0xDC14141E)
    }
    val stripBorder = if (colors.isLight) Color(0x2015803D) else VrkaTokens.BorderActive.copy(alpha = 0.35f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(if (colors.isLight) 8.dp else 12.dp, RoundedCornerShape(20.dp))
            .vrkaGlass(
                shape = RoundedCornerShape(20.dp),
                blurRadius = 16.dp,
                tintColor = stripGlassTint,
                highlightAlpha = if (colors.isLight) 0.35f else 0.22f,
                borderColor = stripBorder,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!job.thumbnailUrl.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .size(width = 60.dp, height = 34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(VrkaTokens.SurfaceInset)
                            .border(BorderStroke(0.75.dp, VrkaTokens.BorderSubtle), RoundedCornerShape(8.dp)),
                    ) {
                        AsyncThumbnail(
                            url = job.thumbnailUrl,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (!job.durationText.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(3.dp),
                                color = Color(0xCC000000),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(2.dp),
                            ) {
                                Text(
                                    text = job.durationText,
                                    color = Color.White,
                                    fontFamily = VrkaMonoFamily,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = CircleShape,
                        color = VrkaTokens.AccentContainer,
                        border = BorderStroke(0.75.dp, VrkaTokens.BorderActive.copy(alpha = 0.5f)),
                        modifier = Modifier.size(34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_download),
                                contentDescription = null,
                                tint = VrkaTokens.Accent,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.title.ifBlank { stringResource(R.string.active_download_title) },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = VrkaTokens.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (job.uploader.isNotBlank()) {
                            Text(
                                text = job.uploader,
                                style = MaterialTheme.typography.labelSmall,
                                color = VrkaTokens.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.labelSmall,
                                color = VrkaTokens.TextTertiary,
                            )
                        }
                        val sizeStatus = formatSizeDoneAndLeft(job.downloadedBytes ?: 0L, job.totalBytes)
                        Text(
                            text = jobStatusLabel(LocalContext.current, job),
                            style = MaterialTheme.typography.labelSmall,
                            color = VrkaTokens.AccentLight,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (sizeStatus != null) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.labelSmall,
                                color = VrkaTokens.TextTertiary,
                            )
                            Text(
                                text = sizeStatus,
                                fontFamily = VrkaMonoFamily,
                                fontSize = 10.5.sp,
                                color = VrkaTokens.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.labelSmall,
                            color = VrkaTokens.TextTertiary,
                        )
                        Text(
                            text = if (job.speed.isNotBlank()) "${job.progress.toInt()}%  (${job.speed})" else "${job.progress.toInt()}%",
                            fontFamily = VrkaMonoFamily,
                            fontSize = 11.sp,
                            color = VrkaTokens.TextSecondary,
                            maxLines = 1,
                            // The bar's range semantics already announce progress. Keep
                            // speed available without repeating the percentage.
                            modifier = Modifier.clearAndSetSemantics {
                                if (job.speed.isNotBlank()) contentDescription = job.speed
                            },
                        )
                    }
                    downloadSizeLabel(LocalContext.current, job)?.let { size ->
                        Text(
                            text = size,
                            fontFamily = VrkaMonoFamily,
                            fontSize = 10.sp,
                            color = VrkaTokens.TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
            }

            if (job.state == JobState.DOWNLOADING || job.state == JobState.POSTPROCESSING) {
                VrkaGlowProgressBar(
                    progress = job.progress / 100f,
                    contentDescription = stringResource(R.string.progress_accessibility_label),
                    trackHeight = 3.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        }
    }
}

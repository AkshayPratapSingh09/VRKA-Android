package com.mvrk.vrka.player.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mvrk.vrka.AsyncThumbnail
import com.mvrk.vrka.R
import com.mvrk.vrka.VrkaMonoFamily
import com.mvrk.vrka.VrkaTokens
import com.mvrk.vrka.player.LoopMode
import com.mvrk.vrka.player.PlayableItem
import com.mvrk.vrka.player.PlaybackState
import com.mvrk.vrka.player.Player
import com.mvrk.vrka.player.Progress
import com.mvrk.vrka.player.ScaleMode
import com.mvrk.vrka.player.VideoQualityOption
import com.mvrk.vrka.player.VideoQualityState
import com.mvrk.vrka.player.VrkaPlaybackHost
import com.mvrk.vrka.player.formatProgressClock
import com.mvrk.vrka.player.showsVideo
import com.mvrk.vrka.vrkaClickable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

private val EaseOutExpo = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

@Composable
internal fun VrkaMiniPlayer(
    playbackHost: VrkaPlaybackHost,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val player = playbackHost.player
    val queue by player.queue.collectAsStateWithLifecycle()
    val status by player.status.collectAsStateWithLifecycle()
    val progress by player.progress.collectAsStateWithLifecycle()
    val config by player.config.collectAsStateWithLifecycle()
    val quality by player.videoQuality.collectAsStateWithLifecycle()
    val current = queue.currentItem ?: return
    val local = current as? PlayableItem.LocalMedia

    val cardShape = RoundedCornerShape(18.dp)
    val fraction = if (progress.durationMs > 0L) {
        (progress.positionMs.toFloat() / progress.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Surface(
        shape = cardShape,
        color = VrkaTokens.SurfaceElevated,
        border = BorderStroke(0.75.dp, VrkaTokens.BorderSubtle),
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .vrkaClickable(shape = cardShape, onClick = onExpand),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .background(VrkaTokens.BorderSubtle.copy(alpha = 0.45f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(VrkaTokens.AccentLight),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val thumbShape = RoundedCornerShape(10.dp)
                Box(
                    modifier = Modifier
                        .size(width = 52.dp, height = 38.dp)
                        .clip(thumbShape)
                        .background(VrkaTokens.SurfaceInset)
                        .border(0.75.dp, VrkaTokens.BorderSubtle, thumbShape),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncThumbnail(
                        url = local?.thumbnailUrl,
                        jobId = local?.jobId,
                        outputUris = local?.outputUris.orEmpty(),
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (!showsVideo(config, quality)) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(2.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(3.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_headphones),
                                contentDescription = null,
                                tint = VrkaTokens.AccentLight,
                                modifier = Modifier.size(10.dp),
                            )
                        }
                    }
                }

                Column(Modifier.weight(1f)) {
                    Text(
                        text = current.displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = VrkaTokens.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = buildList {
                        current.displaySubtitle?.let(::add)
                        if (progress.durationMs > 0L) {
                            add("${formatProgressClock(progress.positionMs)} / ${formatProgressClock(progress.durationMs)}")
                        } else {
                            current.displayDuration?.let(::add)
                        }
                    }.joinToString(" • ")
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = VrkaMonoFamily,
                            fontSize = 11.sp,
                            color = VrkaTokens.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MiniPlayerIconButton(
                        iconRes = if (status.showsPause()) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                        contentDescription = stringResource(
                            if (status.showsPause()) R.string.notification_pause else R.string.notification_play,
                        ),
                        tint = VrkaTokens.AccentLight,
                        onClick = { player.togglePlay() },
                    )
                    val canSkipNext = queue.items.size > 1 || queue.loopMode != LoopMode.None
                    MiniPlayerIconButton(
                        iconRes = R.drawable.ic_skip_next,
                        contentDescription = stringResource(R.string.notification_next),
                        tint = if (canSkipNext) VrkaTokens.TextPrimary else VrkaTokens.TextTertiary,
                        enabled = canSkipNext,
                        onClick = { player.skipNext() },
                    )
                    MiniPlayerIconButton(
                        iconRes = R.drawable.ic_close,
                        contentDescription = stringResource(R.string.notification_close),
                        tint = VrkaTokens.TextSecondary,
                        onClick = {
                            player.stop()
                            player.clearQueue()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniPlayerIconButton(
    iconRes: Int,
    contentDescription: String,
    tint: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .vrkaClickable(shape = CircleShape, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun VrkaNowPlayingOverlay(
    playbackHost: VrkaPlaybackHost,
    pipSupported: Boolean,
    onRequestPip: () -> Unit,
    onOpenExternal: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val player = playbackHost.player
    val queue by player.queue.collectAsStateWithLifecycle()
    val status by player.status.collectAsStateWithLifecycle()
    val progress by player.progress.collectAsStateWithLifecycle()
    val config by player.config.collectAsStateWithLifecycle()
    val quality by player.videoQuality.collectAsStateWithLifecycle()
    val captions by player.captions.collectAsStateWithLifecycle()
    val captionLines by player.captionLines.collectAsStateWithLifecycle()
    val audioTracks by player.audioTracks.collectAsStateWithLifecycle()
    val sleepMs by player.sleepTimerMs.collectAsStateWithLifecycle()
    val sleepAfterCurrent by player.sleepAfterCurrent.collectAsStateWithLifecycle()
    val fullscreen by playbackHost.videoFullscreen.collectAsStateWithLifecycle()
    val inPip by playbackHost.inPip.collectAsStateWithLifecycle()
    val videoRotation by playbackHost.videoRotation.collectAsStateWithLifecycle()

    val current = queue.currentItem
    val currentLocal = current as? PlayableItem.LocalMedia
    val videoShown = showsVideo(config, quality)
    val configuration = LocalConfiguration.current
    val isCurrentlyLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val onRotateScreen = { playbackHost.toggleScreenOrientation(isCurrentlyLandscape) }

    LaunchedEffect(current) {
        if (current == null) {
            playbackHost.closeNowPlaying()
        }
    }

    BackHandler(enabled = !inPip) {
        if (fullscreen) {
            playbackHost.setFullscreen(false)
        } else {
            playbackHost.closeNowPlaying()
        }
    }

    val context = LocalContext.current
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }
    SyncScreenOrientation(
        videoRotation = videoRotation,
        fullscreen = fullscreen,
        enabled = !inPip,
    )
    DisposableEffect(fullscreen) {
        val activity = context.findActivity()
        val window = activity?.window
        val controller = if (window != null) WindowCompat.getInsetsController(window, view) else null
        if (fullscreen && controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    var showPlaybackDialog by remember { mutableStateOf(false) }
    var showEqDialog by remember { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }

    var overlayVisible by remember { mutableStateOf(true) }
    var scrubbingVideo by remember { mutableStateOf(false) }
    var menusOpen by remember { mutableIntStateOf(0) }
    var overlayPokeGen by remember { mutableIntStateOf(0) }

    LaunchedEffect(overlayVisible, videoShown, status.showsPause(), scrubbingVideo, menusOpen, overlayPokeGen) {
        if (videoShown && overlayVisible && status.showsPause() && !scrubbingVideo && menusOpen == 0 && status.error == null) {
            delay(3_000L)
            overlayVisible = false
        }
    }

    val currentState by rememberUpdatedState(current)
    val videoShownState by rememberUpdatedState(videoShown)
    val captionLinesState by rememberUpdatedState(captionLines)
    val statusState by rememberUpdatedState(status)
    val currentLocalState by rememberUpdatedState(currentLocal)
    val fullscreenState by rememberUpdatedState(fullscreen)
    val inPipState by rememberUpdatedState(inPip)
    val mediaStage = remember(playbackHost) {
        movableContentOf { overlayContent: (@Composable () -> Unit)? ->
            MediaStageBox(
                playbackHost = playbackHost,
                player = player,
                current = currentState,
                videoShown = videoShownState,
                captionLines = captionLinesState,
                status = statusState,
                fullscreen = fullscreenState,
                gesturesEnabled = !inPipState,
                overlayControls = overlayContent,
                onTapSurface = {
                    overlayVisible = !overlayVisible
                    overlayPokeGen++
                },
                onToggleFullscreen = { playbackHost.setFullscreen(!fullscreenState) },
                onSetFullscreen = { playbackHost.setFullscreen(it) },
                onCollapsePlayer = { playbackHost.closeNowPlaying() },
                onSetScaleMode = { player.setScaleMode(it) },
                onRetry = { player.play() },
                onOpenExternal = { currentLocalState?.uri?.let(onOpenExternal) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    if (inPip) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            mediaStage(null)
        }
    } else {
        val bgColor = if (fullscreen) Color.Black else VrkaTokens.BackgroundAmoled
        Surface(
            modifier = modifier.fillMaxSize(),
            color = bgColor,
        ) {
        if (fullscreen) {
            Box(Modifier.fillMaxSize()) {
                mediaStage {
                    AnimatedVisibility(
                        visible = overlayVisible || !videoShown || !status.showsPause(),
                        enter = fadeIn(tween(160, easing = EaseOutExpo)),
                        exit = fadeOut(tween(160)),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        VideoOverlayControls(
                            player = player,
                            current = current,
                            status = status,
                            progress = progress,
                            config = config,
                            quality = quality,
                            captionsAvailable = captions.tracks.isNotEmpty(),
                            fullscreen = true,
                            rotationLocked = videoRotation != VrkaPlaybackHost.VideoRotation.Free,
                            pipSupported = pipSupported,
                            onRequestPip = onRequestPip,
                            onRotateScreen = onRotateScreen,
                            onToggleFullscreen = { playbackHost.setFullscreen(false) },
                            onOpenSpeed = { showPlaybackDialog = true },
                            onOpenEq = { showEqDialog = true },
                            onOpenSleep = { showSleepDialog = true },
                            onScrubState = { scrubbingVideo = it },
                            onMenuOpenChanged = { open -> menusOpen += if (open) 1 else -1 },
                            onOpenExternal = { currentLocal?.uri?.let(onOpenExternal) },
                        )
                    }
                }
            }
        } else {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                val isWide = maxWidth > maxHeight && maxWidth >= 600.dp
                val compactHeight = maxHeight < 520.dp
                if (isWide) {
                    Row(Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .weight(1.15f)
                                .fillMaxHeight(),
                        ) {
                            PlayerTopBar(
                                player = player,
                                currentIndex = queue.currentIndex,
                                total = queue.items.size,
                                videoShown = videoShown,
                                hasVideoOptions = quality.options.size > 1,
                                sleepArmed = sleepMs != null || sleepAfterCurrent,
                                pipSupported = pipSupported && videoShown,
                                videoRotation = videoRotation,
                                onSelectRotation = playbackHost::setVideoRotation,
                                onClose = { playbackHost.closeNowPlaying() },
                                onRequestPip = onRequestPip,
                                onOpenSleep = { showSleepDialog = true },
                                onOpenSpeed = { showPlaybackDialog = true },
                                onOpenEq = { showEqDialog = true },
                                onOpenExternal = { currentLocal?.uri?.let(onOpenExternal) },
                                onMenuOpenChanged = { open -> menusOpen += if (open) 1 else -1 },
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            ) {
                                mediaStage(
                                    if (videoShown) {
                                        {
                                            androidx.compose.animation.AnimatedVisibility(
                                                visible = overlayVisible || !status.showsPause(),
                                                enter = fadeIn(tween(160, easing = EaseOutExpo)),
                                                exit = fadeOut(tween(160)),
                                                modifier = Modifier.fillMaxSize(),
                                            ) {
                                                CompactVideoSurfaceControls(
                                                    player = player,
                                                    status = status,
                                                    config = config,
                                                    captionsAvailable = captions.tracks.isNotEmpty(),
                                                    fullscreen = false,
                                                    rotationLocked = videoRotation != VrkaPlaybackHost.VideoRotation.Free,
                                                    onRotateScreen = onRotateScreen,
                                                    onToggleFullscreen = { playbackHost.setFullscreen(true) },
                                                )
                                            }
                                        }
                                    } else null,
                                )
                            }
                            if (!compactHeight) {
                                TrackMetaAndTransport(
                                    player = player,
                                    current = current,
                                    progress = progress,
                                    status = status,
                                    config = config,
                                    quality = quality,
                                    sleepMs = sleepMs,
                                    sleepAfterCurrent = sleepAfterCurrent,
                                    videoRotation = videoRotation,
                                    onRotateScreen = onRotateScreen,
                                    onOpenSpeed = { showPlaybackDialog = true },
                                    onOpenEq = { showEqDialog = true },
                                    onOpenSleep = { showSleepDialog = true },
                                )
                            }
                        }
                        Box(
                            Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(VrkaTokens.BorderSubtle),
                        )
                        Box(
                            modifier = Modifier
                                .weight(0.85f)
                                .fillMaxHeight(),
                        ) {
                            if (compactHeight) {
                                PortraitQueueWithHeader(
                                    player = player,
                                    current = current,
                                    progress = progress,
                                    status = status,
                                    config = config,
                                    quality = quality,
                                    sleepMs = sleepMs,
                                    sleepAfterCurrent = sleepAfterCurrent,
                                    videoRotation = videoRotation,
                                    queueItems = queue.items,
                                    currentIndex = queue.currentIndex,
                                    shuffle = queue.shuffle,
                                    loopMode = queue.loopMode,
                                    onRotateScreen = onRotateScreen,
                                    onOpenSpeed = { showPlaybackDialog = true },
                                    onOpenEq = { showEqDialog = true },
                                    onOpenSleep = { showSleepDialog = true },
                                )
                            } else {
                                QueueListColumn(
                                    player = player,
                                    queueItems = queue.items,
                                    currentIndex = queue.currentIndex,
                                    shuffle = queue.shuffle,
                                    loopMode = queue.loopMode,
                                )
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        PlayerTopBar(
                            player = player,
                            currentIndex = queue.currentIndex,
                            total = queue.items.size,
                            videoShown = videoShown,
                            hasVideoOptions = quality.options.size > 1,
                            sleepArmed = sleepMs != null || sleepAfterCurrent,
                            pipSupported = pipSupported && videoShown,
                            videoRotation = videoRotation,
                            onSelectRotation = playbackHost::setVideoRotation,
                            onClose = { playbackHost.closeNowPlaying() },
                            onRequestPip = onRequestPip,
                            onOpenSleep = { showSleepDialog = true },
                            onOpenSpeed = { showPlaybackDialog = true },
                            onOpenEq = { showEqDialog = true },
                            onOpenExternal = { currentLocal?.uri?.let(onOpenExternal) },
                            onMenuOpenChanged = { open -> menusOpen += if (open) 1 else -1 },
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f),
                        ) {
                            mediaStage(
                                if (videoShown) {
                                    {
                                        androidx.compose.animation.AnimatedVisibility(
                                            visible = overlayVisible || !status.showsPause(),
                                            enter = fadeIn(tween(160, easing = EaseOutExpo)),
                                            exit = fadeOut(tween(160)),
                                            modifier = Modifier.fillMaxSize(),
                                        ) {
                                            CompactVideoSurfaceControls(
                                                player = player,
                                                status = status,
                                                config = config,
                                                captionsAvailable = captions.tracks.isNotEmpty(),
                                                fullscreen = false,
                                                rotationLocked = videoRotation != VrkaPlaybackHost.VideoRotation.Free,
                                                onRotateScreen = onRotateScreen,
                                                onToggleFullscreen = { playbackHost.setFullscreen(true) },
                                            )
                                        }
                                    }
                                } else null,
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            PortraitQueueWithHeader(
                                player = player,
                                current = current,
                                progress = progress,
                                status = status,
                                config = config,
                                quality = quality,
                                sleepMs = sleepMs,
                                sleepAfterCurrent = sleepAfterCurrent,
                                videoRotation = videoRotation,
                                queueItems = queue.items,
                                currentIndex = queue.currentIndex,
                                shuffle = queue.shuffle,
                                loopMode = queue.loopMode,
                                onRotateScreen = onRotateScreen,
                                onOpenSpeed = { showPlaybackDialog = true },
                                onOpenEq = { showEqDialog = true },
                                onOpenSleep = { showSleepDialog = true },
                            )
                        }
                    }
                }
            }
        }
        }
        if (showPlaybackDialog) {
            PlaybackFxDialog(player = player, onDismiss = { showPlaybackDialog = false })
        }
        if (showEqDialog) {
            EqualizerFxDialog(player = player, onDismiss = { showEqDialog = false })
        }
        if (showSleepDialog) {
            SleepTimerDialog(player = player, onDismiss = { showSleepDialog = false })
        }
    }
}

@Composable
private fun MediaStageBox(
    playbackHost: VrkaPlaybackHost,
    player: Player,
    current: PlayableItem?,
    videoShown: Boolean,
    captionLines: List<com.mvrk.vrka.player.CaptionLine>,
    status: com.mvrk.vrka.player.PlaybackStatus,
    fullscreen: Boolean,
    gesturesEnabled: Boolean,
    overlayControls: (@Composable () -> Unit)?,
    onTapSurface: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onSetFullscreen: (Boolean) -> Unit,
    onCollapsePlayer: () -> Unit,
    onSetScaleMode: (ScaleMode) -> Unit,
    onRetry: () -> Unit,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val frameHolder = remember { arrayOfNulls<FrameLayout>(1) }
    val latestEnabled by rememberUpdatedState(gesturesEnabled)
    val latestVideoShown by rememberUpdatedState(videoShown)
    val latestFullscreen by rememberUpdatedState(fullscreen)
    val latestOnTap by rememberUpdatedState(onTapSurface)
    val latestOnToggleFullscreen by rememberUpdatedState(onToggleFullscreen)
    val latestOnSetFullscreen by rememberUpdatedState(onSetFullscreen)
    val latestOnCollapse by rememberUpdatedState(onCollapsePlayer)
    val latestOnSetScaleMode by rememberUpdatedState(onSetScaleMode)

    DisposableEffect(playbackHost) {
        onDispose {
            frameHolder[0]?.let { playbackHost.detachVideoContainerIfMatches(it) }
        }
    }

    Box(
        modifier = modifier
            .background(Color.Black)
            .clipToBounds()
            .pointerInput(Unit) {
                detectVideoStageInteractions(
                    isEnabled = { latestEnabled },
                    isVideoShown = { latestVideoShown },
                    isFullscreen = { latestFullscreen },
                    onTapSurface = { latestOnTap() },
                    onToggleFullscreen = { latestOnToggleFullscreen() },
                    onSetFullscreen = { latestOnSetFullscreen(it) },
                    onCollapsePlayer = { latestOnCollapse() },
                    onSetScaleMode = { latestOnSetScaleMode(it) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            factory = { ctx ->
                FrameLayout(ctx).apply {
                    clipChildren = true
                    clipToPadding = true
                    keepScreenOn = true
                    frameHolder[0] = this
                    playbackHost.attachVideoContainer(this)
                }
            },
            update = { frame ->
                frame.keepScreenOn = videoShown && status.showsPause()
                if (frameHolder[0] !== frame) {
                    frameHolder[0] = frame
                    playbackHost.attachVideoContainer(frame)
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds(),
        )

        if (!videoShown) {
            AudioOnlyArtWave(
                player = player,
                item = current,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (captionLines.isNotEmpty()) {
            PlayerCaptionOverlay(
                lines = captionLines,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (overlayControls != null) 54.dp else 14.dp),
            )
        }

        val st = status.state
        if (st is PlaybackState.Prepared && st.buffering) {
            CircularProgressIndicator(
                color = VrkaTokens.AccentLight,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(34.dp),
            )
        }

        val err = status.error
        if (err != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.Black.copy(alpha = 0.82f),
                border = BorderStroke(1.dp, VrkaTokens.Error.copy(alpha = 0.65f)),
                modifier = Modifier
                    .padding(16.dp)
                    .widthIn(max = 320.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = err.message ?: stringResource(R.string.player_error_generic),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (err.canRetry) {
                            TextButton(onClick = onRetry) {
                                Text(stringResource(R.string.action_retry), color = VrkaTokens.AccentLight)
                            }
                        }
                        TextButton(onClick = onOpenExternal) {
                            Text(stringResource(R.string.menu_open_externally), color = Color.White)
                        }
                    }
                }
            }
        }

        overlayControls?.invoke()
    }
}

@Composable
private fun CompactVideoSurfaceControls(
    player: Player,
    status: com.mvrk.vrka.player.PlaybackStatus,
    config: com.mvrk.vrka.player.PlaybackConfig,
    captionsAvailable: Boolean,
    fullscreen: Boolean,
    rotationLocked: Boolean,
    onRotateScreen: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.34f)),
    ) {
        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OverlayCircleIcon(R.drawable.ic_replay_10, stringResource(R.string.cd_rewind10)) {
                player.rewind()
            }
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.56f))
                    .vrkaClickable(shape = CircleShape) { player.togglePlay() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (status.showsPause()) R.drawable.ic_pause else R.drawable.ic_play_arrow),
                    contentDescription = stringResource(if (status.showsPause()) R.string.notification_pause else R.string.notification_play),
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
            OverlayCircleIcon(R.drawable.ic_forward_10, stringResource(R.string.cd_forward10)) {
                player.fastForward()
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (captionsAvailable) {
                OverlaySmallIcon(
                    iconRes = R.drawable.ic_captions,
                    contentDescription = stringResource(R.string.cd_captions),
                    tint = if (config.captionVisible) VrkaTokens.AccentLight else Color.White,
                    onClick = { player.setCaptionVisible(!config.captionVisible) },
                )
            }
            OverlaySmallIcon(
                iconRes = R.drawable.ic_aspect_ratio,
                contentDescription = stringResource(R.string.player_scale_mode),
                tint = Color.White,
                onClick = { player.setScaleMode(nextScaleMode(config.scaleMode)) },
            )
            OverlaySmallIcon(
                iconRes = R.drawable.ic_screen_rotation,
                contentDescription = stringResource(R.string.cd_rotate_screen),
                tint = if (rotationLocked) VrkaTokens.AccentLight else Color.White,
                onClick = onRotateScreen,
            )
            OverlaySmallIcon(
                iconRes = if (fullscreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen,
                contentDescription = stringResource(
                    if (fullscreen) R.string.cd_exit_fullscreen else R.string.cd_fullscreen,
                ),
                tint = Color.White,
                onClick = onToggleFullscreen,
            )
        }
    }
}

@Composable
private fun VideoOverlayControls(
    player: Player,
    current: PlayableItem?,
    status: com.mvrk.vrka.player.PlaybackStatus,
    progress: Progress,
    config: com.mvrk.vrka.player.PlaybackConfig,
    quality: VideoQualityState,
    captionsAvailable: Boolean,
    fullscreen: Boolean,
    rotationLocked: Boolean,
    pipSupported: Boolean,
    onRequestPip: () -> Unit,
    onRotateScreen: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenEq: () -> Unit,
    onOpenSleep: () -> Unit,
    onScrubState: (Boolean) -> Unit,
    onMenuOpenChanged: (Boolean) -> Unit,
    onOpenExternal: () -> Unit,
) {
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    var qualityMenu by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.Black.copy(alpha = 0.60f),
                        Color.Black.copy(alpha = 0.18f),
                        Color.Black.copy(alpha = 0.72f),
                    ),
                ),
            ),
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OverlaySmallIcon(
                iconRes = R.drawable.ic_chevron_down,
                contentDescription = stringResource(R.string.cd_exit_fullscreen),
                tint = Color.White,
                onClick = onToggleFullscreen,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = current?.displayTitle.orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                current?.displaySubtitle?.let { sub ->
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (pipSupported) {
                OverlaySmallIcon(
                    iconRes = R.drawable.ic_pip,
                    contentDescription = stringResource(R.string.cd_pip),
                    tint = Color.White,
                    onClick = onRequestPip,
                )
            }
            OverlaySmallIcon(
                iconRes = R.drawable.ic_external_link,
                contentDescription = stringResource(R.string.menu_open_externally),
                tint = Color.White,
                onClick = onOpenExternal,
            )
        }

        Row(
            modifier = Modifier.align(Alignment.Center),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OverlayCircleIcon(R.drawable.ic_replay_10, stringResource(R.string.cd_rewind10)) {
                player.rewind()
            }
            OverlayCircleIcon(R.drawable.ic_skip_previous, stringResource(R.string.notification_previous)) {
                player.skipPrev()
            }
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .vrkaClickable(shape = CircleShape) { player.togglePlay() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (status.showsPause()) R.drawable.ic_pause else R.drawable.ic_play_arrow),
                    contentDescription = stringResource(if (status.showsPause()) R.string.notification_pause else R.string.notification_play),
                    tint = Color.White,
                    modifier = Modifier.size(30.dp),
                )
            }
            OverlayCircleIcon(R.drawable.ic_skip_next, stringResource(R.string.notification_next)) {
                player.skipNext()
            }
            OverlayCircleIcon(R.drawable.ic_forward_10, stringResource(R.string.cd_forward10)) {
                player.fastForward()
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val posText = formatProgressClock(scrubMs ?: progress.positionMs)
                val durText = if (progress.durationMs > 0L) formatProgressClock(progress.durationMs) else "--:--"
                Text(
                    text = "$posText / $durText",
                    fontSize = 11.5.sp,
                    fontFamily = VrkaMonoFamily,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    softWrap = false,
                    modifier = Modifier.padding(end = 6.dp),
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (quality.options.isNotEmpty()) {
                        Box {
                            val chipShape = RoundedCornerShape(6.dp)
                            Surface(
                                shape = chipShape,
                                color = Color.Black.copy(alpha = 0.5f),
                                border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .clip(chipShape)
                                    .vrkaClickable(shape = chipShape) {
                                        qualityMenu = true
                                        onMenuOpenChanged(true)
                                    },
                            ) {
                                Text(
                                    text = currentQualityLabel(quality),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                            QualityDropdown(
                                expanded = qualityMenu,
                                options = quality.options,
                                selected = quality.preferredQuality,
                                onSelect = {
                                    player.selectVideoQuality(it)
                                    qualityMenu = false
                                    onMenuOpenChanged(false)
                                },
                                onDismiss = {
                                    qualityMenu = false
                                    onMenuOpenChanged(false)
                                },
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }

                    if (captionsAvailable) {
                        OverlaySmallIcon(
                            iconRes = R.drawable.ic_captions,
                            contentDescription = stringResource(R.string.cd_captions),
                            tint = if (config.captionVisible) VrkaTokens.AccentLight else Color.White,
                            onClick = { player.setCaptionVisible(!config.captionVisible) },
                        )
                    }
                    OverlaySmallIcon(
                        iconRes = R.drawable.ic_aspect_ratio,
                        contentDescription = stringResource(R.string.player_scale_mode),
                        tint = Color.White,
                        onClick = { player.setScaleMode(nextScaleMode(config.scaleMode)) },
                    )
                    OverlaySmallIcon(
                        iconRes = R.drawable.ic_speed,
                        contentDescription = stringResource(R.string.menu_speed_pitch),
                        tint = Color.White,
                        onClick = onOpenSpeed,
                    )
                    OverlaySmallIcon(
                        iconRes = R.drawable.ic_equalizer,
                        contentDescription = stringResource(R.string.sound_eq),
                        tint = Color.White,
                        onClick = onOpenEq,
                    )
                    OverlaySmallIcon(
                        iconRes = R.drawable.ic_sleep_timer,
                        contentDescription = stringResource(R.string.cd_sleep_timer),
                        tint = Color.White,
                        onClick = onOpenSleep,
                    )
                }

                OverlaySmallIcon(
                    iconRes = R.drawable.ic_screen_rotation,
                    contentDescription = stringResource(R.string.cd_rotate_screen),
                    tint = if (rotationLocked) VrkaTokens.AccentLight else Color.White,
                    onClick = onRotateScreen,
                )
                OverlaySmallIcon(
                    iconRes = R.drawable.ic_fullscreen_exit,
                    contentDescription = stringResource(R.string.cd_exit_fullscreen),
                    tint = Color.White,
                    onClick = onToggleFullscreen,
                )
            }
            val dur = progress.durationMs
            SlimSeekBar(
                fraction = if (dur > 0L) (progress.positionMs.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                bufferedFraction = if (dur > 0L) (progress.bufferedPositionMs.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                enabled = progress.seekable && dur > 0L,
                onSeek = { f -> player.seekTo((f * dur).toLong()) },
                onScrub = { f -> scrubMs = if (f == null || dur <= 0L) null else (f * dur).toLong() },
                onInteractionChanged = onScrubState,
                trackColor = Color.White.copy(alpha = 0.3f),
                bufferedColor = Color.White.copy(alpha = 0.55f),
                fillColor = VrkaTokens.AccentLight,
                thumbColor = VrkaTokens.AccentLight,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun OverlayCircleIcon(iconRes: Int, contentDescription: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.35f))
            .vrkaClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun OverlaySmallIcon(
    iconRes: Int,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .vrkaClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
private fun PlayerTopBar(
    player: Player,
    currentIndex: Int,
    total: Int,
    videoShown: Boolean,
    hasVideoOptions: Boolean,
    sleepArmed: Boolean,
    pipSupported: Boolean,
    videoRotation: VrkaPlaybackHost.VideoRotation,
    onSelectRotation: (VrkaPlaybackHost.VideoRotation) -> Unit,
    onClose: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenEq: () -> Unit,
    onOpenExternal: () -> Unit,
    onMenuOpenChanged: (Boolean) -> Unit,
) {
    val quality by player.videoQuality.collectAsStateWithLifecycle()
    val config by player.config.collectAsStateWithLifecycle()
    val audioTracks by player.audioTracks.collectAsStateWithLifecycle()
    val captions by player.captions.collectAsStateWithLifecycle()

    var qualityMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var audioTrackMenu by remember { mutableStateOf(false) }
    var captionMenu by remember { mutableStateOf(false) }
    var rotationMenu by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TopBarIcon(
            iconRes = R.drawable.ic_chevron_down,
            contentDescription = stringResource(R.string.cd_collapse_player),
            tint = VrkaTokens.TextPrimary,
            onClick = onClose,
        )

        Column(Modifier.weight(1f)) {
            Text(
                text = if (videoShown) stringResource(R.string.player_mode_video) else stringResource(R.string.player_mode_audio_only),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = VrkaTokens.TextPrimary,
            )
            if (total > 0 && currentIndex >= 0) {
                Text(
                    text = "${currentIndex + 1} / $total",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = VrkaMonoFamily,
                    color = VrkaTokens.TextSecondary,
                )
            }
        }

        if (hasVideoOptions || quality.options.isNotEmpty()) {
            val pillShape = RoundedCornerShape(999.dp)
            Surface(
                shape = pillShape,
                color = if (!videoShown) VrkaTokens.AccentContainer else VrkaTokens.SurfaceInset,
                border = BorderStroke(
                    0.75.dp,
                    if (!videoShown) VrkaTokens.AccentLight else VrkaTokens.BorderSubtle,
                ),
                modifier = Modifier
                    .clip(pillShape)
                    .vrkaClickable(shape = pillShape) { player.setAudioOnly(!config.audioOnly) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(if (videoShown) R.drawable.ic_headphones else R.drawable.ic_videocam),
                        contentDescription = null,
                        tint = if (!videoShown) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (videoShown) stringResource(R.string.audio_only) else stringResource(R.string.player_switch_video),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (!videoShown) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
                    )
                }
            }
        }

        if (pipSupported) {
            TopBarIcon(
                iconRes = R.drawable.ic_pip,
                contentDescription = stringResource(R.string.cd_pip),
                tint = VrkaTokens.TextSecondary,
                onClick = onRequestPip,
            )
        }

        TopBarIcon(
            iconRes = R.drawable.ic_sleep_timer,
            contentDescription = stringResource(R.string.cd_sleep_timer),
            tint = if (sleepArmed) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
            onClick = onOpenSleep,
        )

        if (quality.options.isNotEmpty()) {
            Box {
                val chipShape = RoundedCornerShape(8.dp)
                Surface(
                    shape = chipShape,
                    color = VrkaTokens.SurfaceInset,
                    border = BorderStroke(0.75.dp, VrkaTokens.BorderSubtle),
                    modifier = Modifier
                        .clip(chipShape)
                        .vrkaClickable(shape = chipShape) {
                            qualityMenu = true
                            onMenuOpenChanged(true)
                        },
                ) {
                    Text(
                        text = currentQualityLabel(quality),
                        fontSize = 11.sp,
                        fontFamily = VrkaMonoFamily,
                        fontWeight = FontWeight.Bold,
                        color = VrkaTokens.TextPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                QualityDropdown(
                    expanded = qualityMenu,
                    options = quality.options,
                    selected = quality.preferredQuality,
                    onSelect = {
                        player.selectVideoQuality(it)
                        qualityMenu = false
                        onMenuOpenChanged(false)
                    },
                    onDismiss = {
                        qualityMenu = false
                        onMenuOpenChanged(false)
                    },
                )
            }
        }

        Box {
            TopBarIcon(
                iconRes = R.drawable.ic_more_vert,
                contentDescription = stringResource(R.string.cd_more),
                tint = VrkaTokens.TextSecondary,
                onClick = {
                    moreMenu = true
                    onMenuOpenChanged(true)
                },
            )
            DropdownMenu(
                expanded = moreMenu,
                onDismissRequest = {
                    moreMenu = false
                    onMenuOpenChanged(false)
                },
                containerColor = VrkaTokens.SurfaceElevated,
            ) {
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_speed), null, Modifier.size(18.dp), tint = VrkaTokens.TextSecondary)
                    },
                    text = {
                        Text("${stringResource(R.string.menu_speed_pitch)} (${trimFloat(config.speed)}x)")
                    },
                    onClick = {
                        moreMenu = false
                        onMenuOpenChanged(false)
                        onOpenSpeed()
                    },
                )
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_equalizer), null, Modifier.size(18.dp), tint = VrkaTokens.TextSecondary)
                    },
                    text = {
                        val preset = stringResource(eqPresetNameRes(config.eqBands))
                        Text("${stringResource(R.string.sound_eq)} ($preset)")
                    },
                    onClick = {
                        moreMenu = false
                        onMenuOpenChanged(false)
                        onOpenEq()
                    },
                )
                if (audioTracks.tracks.size > 1) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(painterResource(R.drawable.ic_audiotrack), null, Modifier.size(18.dp), tint = VrkaTokens.TextSecondary)
                        },
                        text = {
                            val selectedName = audioTracks.tracks.firstOrNull { it.id == audioTracks.selectedId }?.displayName
                            Text(
                                if (selectedName != null) "${stringResource(R.string.player_audio_track)}: $selectedName"
                                else stringResource(R.string.player_audio_track),
                            )
                        },
                        onClick = {
                            moreMenu = false
                            audioTrackMenu = true
                        },
                    )
                }
                if (captions.tracks.isNotEmpty()) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(painterResource(R.drawable.ic_captions), null, Modifier.size(18.dp), tint = VrkaTokens.TextSecondary)
                        },
                        text = { Text(stringResource(R.string.cd_captions)) },
                        onClick = {
                            moreMenu = false
                            captionMenu = true
                        },
                    )
                }
                if (videoShown) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(painterResource(R.drawable.ic_aspect_ratio), null, Modifier.size(18.dp), tint = VrkaTokens.TextSecondary)
                        },
                        text = { Text("${stringResource(R.string.player_scale_mode)}: ${scaleModeLabel(config.scaleMode)}") },
                        onClick = {
                            player.setScaleMode(nextScaleMode(config.scaleMode))
                            moreMenu = false
                            onMenuOpenChanged(false)
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(painterResource(R.drawable.ic_screen_rotation), null, Modifier.size(18.dp), tint = VrkaTokens.TextSecondary)
                        },
                        text = {
                            val rotLabel = when (videoRotation) {
                                VrkaPlaybackHost.VideoRotation.Free -> stringResource(R.string.player_rotation_auto)
                                VrkaPlaybackHost.VideoRotation.Landscape -> stringResource(R.string.player_rotation_landscape)
                                VrkaPlaybackHost.VideoRotation.Portrait -> stringResource(R.string.player_rotation_portrait)
                            }
                            Text("${stringResource(R.string.player_rotation_menu)}: $rotLabel")
                        },
                        onClick = {
                            moreMenu = false
                            rotationMenu = true
                        },
                    )
                }
                HorizontalDivider(color = VrkaTokens.BorderSubtle)
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(18.dp), tint = VrkaTokens.TextSecondary)
                    },
                    text = { Text(stringResource(R.string.menu_reload_player)) },
                    onClick = {
                        player.reload()
                        moreMenu = false
                        onMenuOpenChanged(false)
                    },
                )
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_external_link), null, Modifier.size(18.dp), tint = VrkaTokens.TextSecondary)
                    },
                    text = { Text(stringResource(R.string.menu_open_externally)) },
                    onClick = {
                        moreMenu = false
                        onMenuOpenChanged(false)
                        onOpenExternal()
                    },
                )
            }

            DropdownMenu(
                expanded = audioTrackMenu,
                onDismissRequest = {
                    audioTrackMenu = false
                    onMenuOpenChanged(false)
                },
                containerColor = VrkaTokens.SurfaceElevated,
            ) {
                audioTracks.tracks.forEach { track ->
                    val selected = track.id == audioTracks.selectedId
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = track.displayName,
                                color = if (selected) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        trailingIcon = if (selected) {
                            { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = VrkaTokens.AccentLight) }
                        } else null,
                        onClick = {
                            player.selectAudioTrack(track.id)
                            audioTrackMenu = false
                            onMenuOpenChanged(false)
                        },
                    )
                }
            }

            DropdownMenu(
                expanded = captionMenu,
                onDismissRequest = {
                    captionMenu = false
                    onMenuOpenChanged(false)
                },
                containerColor = VrkaTokens.SurfaceElevated,
            ) {
                val off = !config.captionVisible
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.captions_off),
                            color = if (off) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
                            fontWeight = if (off) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    trailingIcon = if (off) {
                        { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = VrkaTokens.AccentLight) }
                    } else null,
                    onClick = {
                        player.setCaptionVisible(false)
                        captionMenu = false
                        onMenuOpenChanged(false)
                    },
                )
                captions.tracks.forEach { track ->
                    val selected = config.captionVisible &&
                        (track.id == captions.selectedLanguage || track.languageCode == captions.selectedLanguage)
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = track.displayName,
                                color = if (selected) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        trailingIcon = if (selected) {
                            { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = VrkaTokens.AccentLight) }
                        } else null,
                        onClick = {
                            player.selectCaption(track.id)
                            player.setCaptionVisible(true)
                            captionMenu = false
                            onMenuOpenChanged(false)
                        },
                    )
                }
            }

            DropdownMenu(
                expanded = rotationMenu,
                onDismissRequest = {
                    rotationMenu = false
                    onMenuOpenChanged(false)
                },
                containerColor = VrkaTokens.SurfaceElevated,
            ) {
                val options = listOf(
                    VrkaPlaybackHost.VideoRotation.Free to R.string.player_rotation_auto,
                    VrkaPlaybackHost.VideoRotation.Landscape to R.string.player_rotation_landscape,
                    VrkaPlaybackHost.VideoRotation.Portrait to R.string.player_rotation_portrait,
                )
                options.forEach { (rot, labelRes) ->
                    val selected = videoRotation == rot
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(labelRes),
                                color = if (selected) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        trailingIcon = if (selected) {
                            { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = VrkaTokens.AccentLight) }
                        } else null,
                        onClick = {
                            onSelectRotation(rot)
                            rotationMenu = false
                            onMenuOpenChanged(false)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBarIcon(
    iconRes: Int,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .vrkaClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun QualityDropdown(
    expanded: Boolean,
    options: List<VideoQualityOption>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = VrkaTokens.SurfaceElevated,
    ) {
        options.forEach { opt ->
            val isSelected = opt.quality == selected
            val label = when (opt.quality) {
                VideoQualityState.AUDIO_ONLY -> stringResource(R.string.audio_only)
                VideoQualityState.AUTO -> stringResource(R.string.video_quality_auto)
                else -> opt.label
            }
            DropdownMenuItem(
                text = {
                    Text(
                        text = label,
                        color = if (isSelected) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    )
                },
                trailingIcon = if (isSelected) {
                    { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = VrkaTokens.AccentLight) }
                } else null,
                onClick = { onSelect(opt.quality) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PortraitQueueWithHeader(
    player: Player,
    current: PlayableItem?,
    progress: Progress,
    status: com.mvrk.vrka.player.PlaybackStatus,
    config: com.mvrk.vrka.player.PlaybackConfig,
    quality: VideoQualityState,
    sleepMs: Long?,
    sleepAfterCurrent: Boolean,
    videoRotation: VrkaPlaybackHost.VideoRotation,
    queueItems: List<PlayableItem>,
    currentIndex: Int,
    shuffle: Boolean,
    loopMode: LoopMode,
    onRotateScreen: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenEq: () -> Unit,
    onOpenSleep: () -> Unit,
) {
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "player-controls") {
            TrackMetaAndTransport(
                player = player,
                current = current,
                progress = progress,
                status = status,
                config = config,
                quality = quality,
                sleepMs = sleepMs,
                sleepAfterCurrent = sleepAfterCurrent,
                videoRotation = videoRotation,
                onRotateScreen = onRotateScreen,
                onOpenSpeed = onOpenSpeed,
                onOpenEq = onOpenEq,
                onOpenSleep = onOpenSleep,
            )
        }
        stickyHeader(key = "queue-header") {
            Column(Modifier.background(VrkaTokens.BackgroundAmoled)) {
                QueueHeaderRow(
                    player = player,
                    currentIndex = currentIndex,
                    total = queueItems.size,
                    shuffle = shuffle,
                    loopMode = loopMode,
                )
                HorizontalDivider(color = VrkaTokens.BorderSubtle)
            }
        }
        itemsIndexed(queueItems, key = { idx, item -> "${item.mediaKey}#$idx" }) { index, item ->
            QueueItemRow(
                player = player,
                index = index,
                total = queueItems.size,
                item = item,
                isCurrent = index == currentIndex,
            )
        }
    }
}

@Composable
private fun TrackMetaAndTransport(
    player: Player,
    current: PlayableItem?,
    progress: Progress,
    status: com.mvrk.vrka.player.PlaybackStatus,
    config: com.mvrk.vrka.player.PlaybackConfig,
    quality: VideoQualityState,
    sleepMs: Long?,
    sleepAfterCurrent: Boolean,
    videoRotation: VrkaPlaybackHost.VideoRotation,
    onRotateScreen: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenEq: () -> Unit,
    onOpenSleep: () -> Unit,
) {
    var scrubMs by remember { mutableStateOf<Long?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(
            text = current?.displayTitle.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = VrkaTokens.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val local = current as? PlayableItem.LocalMedia
        val metaParts = listOfNotNull(
            current?.displaySubtitle,
            local?.actualResolution?.takeIf { it.isNotBlank() },
        )
        if (metaParts.isNotEmpty()) {
            Text(
                text = metaParts.joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = VrkaTokens.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }

        Spacer(Modifier.height(12.dp))

        val dur = progress.durationMs
        SlimSeekBar(
            fraction = if (dur > 0L) (progress.positionMs.toFloat() / dur).coerceIn(0f, 1f) else 0f,
            bufferedFraction = if (dur > 0L) (progress.bufferedPositionMs.toFloat() / dur).coerceIn(0f, 1f) else 0f,
            enabled = progress.seekable && dur > 0L,
            onSeek = { f -> player.seekTo((f * dur).toLong()) },
            onScrub = { f -> scrubMs = if (f == null || dur <= 0L) null else (f * dur).toLong() },
            trackColor = VrkaTokens.BorderSubtle,
            fillColor = VrkaTokens.AccentLight,
            thumbColor = VrkaTokens.AccentLight,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatProgressClock(scrubMs ?: progress.positionMs),
                fontSize = 11.sp,
                fontFamily = VrkaMonoFamily,
                fontWeight = FontWeight.SemiBold,
                color = VrkaTokens.TextSecondary,
            )
            Text(
                text = if (dur > 0L) formatProgressClock(dur) else "--:--",
                fontSize = 11.sp,
                fontFamily = VrkaMonoFamily,
                fontWeight = FontWeight.SemiBold,
                color = VrkaTokens.TextSecondary,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransportSmallButton(R.drawable.ic_replay_10, stringResource(R.string.cd_rewind10)) {
                player.rewind()
            }
            TransportSmallButton(R.drawable.ic_skip_previous, stringResource(R.string.notification_previous)) {
                player.skipPrev()
            }
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(VrkaTokens.Accent)
                    .vrkaClickable(shape = CircleShape) { player.togglePlay() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (status.showsPause()) R.drawable.ic_pause else R.drawable.ic_play_arrow),
                    contentDescription = stringResource(if (status.showsPause()) R.string.notification_pause else R.string.notification_play),
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(28.dp),
                )
            }
            TransportSmallButton(R.drawable.ic_skip_next, stringResource(R.string.notification_next)) {
                player.skipNext()
            }
            TransportSmallButton(R.drawable.ic_forward_10, stringResource(R.string.cd_forward10)) {
                player.fastForward()
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QuickOptionPill(
                iconRes = R.drawable.ic_speed,
                label = if (config.speed != 1f) "${trimFloat(config.speed)}x" else stringResource(R.string.sound_speed),
                active = config.speed != 1f || config.pitchFactor != 1f,
                onClick = onOpenSpeed,
            )
            QuickOptionPill(
                iconRes = R.drawable.ic_equalizer,
                label = stringResource(eqPresetNameRes(config.eqBands)),
                active = config.inAppAudioFx && (config.eqBands.any { it != 0f } || config.bassBoostDb != 0f),
                onClick = onOpenEq,
            )
            QuickOptionPill(
                iconRes = R.drawable.ic_sleep_timer,
                label = when {
                    sleepMs != null -> formatProgressClock(sleepMs)
                    sleepAfterCurrent -> stringResource(R.string.sleep_end_of_track)
                    else -> stringResource(R.string.cd_sleep_timer)
                },
                active = sleepMs != null || sleepAfterCurrent,
                onClick = onOpenSleep,
            )
            if (quality.options.isNotEmpty()) {
                val videoOn = showsVideo(config, quality)
                QuickOptionPill(
                    iconRes = if (videoOn) R.drawable.ic_aspect_ratio else R.drawable.ic_headphones,
                    label = if (videoOn) scaleModeLabel(config.scaleMode) else stringResource(R.string.audio_only),
                    active = !videoOn || config.scaleMode != ScaleMode.CONTAIN,
                    onClick = {
                        if (videoOn) {
                            player.setScaleMode(nextScaleMode(config.scaleMode))
                        } else {
                            player.setAudioOnly(false)
                        }
                    },
                )
                if (videoOn) {
                    QuickOptionPill(
                        iconRes = R.drawable.ic_screen_rotation,
                        label = when (videoRotation) {
                            VrkaPlaybackHost.VideoRotation.Landscape -> stringResource(R.string.player_rotation_landscape)
                            VrkaPlaybackHost.VideoRotation.Portrait -> stringResource(R.string.player_rotation_portrait)
                            VrkaPlaybackHost.VideoRotation.Free -> stringResource(R.string.player_rotation_short)
                        },
                        active = videoRotation != VrkaPlaybackHost.VideoRotation.Free,
                        onClick = onRotateScreen,
                    )
                }
            }
        }
    }
}

@Composable
private fun TransportSmallButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(VrkaTokens.SurfaceCard)
            .border(0.75.dp, VrkaTokens.BorderSubtle, CircleShape)
            .vrkaClickable(shape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = VrkaTokens.TextPrimary,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun QuickOptionPill(
    iconRes: Int,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    Surface(
        shape = shape,
        color = if (active) VrkaTokens.AccentContainer else VrkaTokens.SurfaceCard,
        border = BorderStroke(
            0.75.dp,
            if (active) VrkaTokens.AccentLight else VrkaTokens.BorderSubtle,
        ),
        modifier = Modifier
            .clip(shape)
            .vrkaClickable(shape = shape, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = if (active) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                color = if (active) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
            )
        }
    }
}

@Composable
private fun QueueListColumn(
    player: Player,
    queueItems: List<PlayableItem>,
    currentIndex: Int,
    shuffle: Boolean,
    loopMode: LoopMode,
) {
    Column(Modifier.fillMaxSize()) {
        QueueHeaderRow(
            player = player,
            currentIndex = currentIndex,
            total = queueItems.size,
            shuffle = shuffle,
            loopMode = loopMode,
        )
        HorizontalDivider(color = VrkaTokens.BorderSubtle)
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            itemsIndexed(queueItems, key = { idx, item -> "${item.mediaKey}#$idx" }) { index, item ->
                QueueItemRow(
                    player = player,
                    index = index,
                    total = queueItems.size,
                    item = item,
                    isCurrent = index == currentIndex,
                )
            }
        }
    }
}

@Composable
private fun QueueHeaderRow(
    player: Player,
    currentIndex: Int,
    total: Int,
    shuffle: Boolean,
    loopMode: LoopMode,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.player_up_next),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = VrkaTokens.TextPrimary,
        )
        if (total > 0 && currentIndex >= 0) {
            Text(
                text = "${currentIndex + 1} / $total",
                fontSize = 11.5.sp,
                fontFamily = VrkaMonoFamily,
                fontWeight = FontWeight.SemiBold,
                color = VrkaTokens.TextSecondary,
            )
        }
        Spacer(Modifier.weight(1f))
        TopBarIcon(
            iconRes = when (loopMode) {
                LoopMode.One -> R.drawable.ic_repeat_one
                else -> R.drawable.ic_repeat
            },
            contentDescription = stringResource(
                when (loopMode) {
                    LoopMode.None -> R.string.player_repeat_off
                    LoopMode.All -> R.string.player_repeat_all
                    LoopMode.One -> R.string.player_repeat_one
                },
            ),
            tint = if (loopMode != LoopMode.None) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
            onClick = {
                val next = when (loopMode) {
                    LoopMode.None -> LoopMode.All
                    LoopMode.All -> LoopMode.One
                    LoopMode.One -> LoopMode.None
                }
                player.setLoopMode(next)
            },
        )
        TopBarIcon(
            iconRes = R.drawable.ic_shuffle,
            contentDescription = stringResource(R.string.player_shuffle),
            tint = if (shuffle) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
            onClick = { player.setShuffle(!shuffle) },
        )
        if (total > 1) {
            TopBarIcon(
                iconRes = R.drawable.ic_delete_sweep,
                contentDescription = stringResource(R.string.player_clear_queue),
                tint = VrkaTokens.TextSecondary,
                onClick = {
                    player.stop()
                    player.clearQueue()
                },
            )
        }
    }
}

@Composable
private fun QueueItemRow(
    player: Player,
    index: Int,
    total: Int,
    item: PlayableItem,
    isCurrent: Boolean,
) {
    val local = item as? PlayableItem.LocalMedia
    var menuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isCurrent) Modifier.background(VrkaTokens.AccentContainer.copy(alpha = 0.55f))
                else Modifier,
            )
            .clickable(role = Role.Button) { player.playAt(index) }
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val thumbShape = RoundedCornerShape(8.dp)
        Box(
            modifier = Modifier
                .size(width = 56.dp, height = 36.dp)
                .clip(thumbShape)
                .background(VrkaTokens.SurfaceInset)
                .border(
                    0.75.dp,
                    if (isCurrent) VrkaTokens.AccentLight else VrkaTokens.BorderSubtle,
                    thumbShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            AsyncThumbnail(
                url = local?.thumbnailUrl,
                jobId = local?.jobId,
                outputUris = local?.outputUris.orEmpty(),
                modifier = Modifier.fillMaxSize(),
            )
        }

        Column(Modifier.weight(1f)) {
            Text(
                text = item.displayTitle,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                color = if (isCurrent) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = listOfNotNull(item.displayDuration, item.displaySubtitle).joinToString(" • ")
            if (sub.isNotEmpty()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                    color = VrkaTokens.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Box {
            TopBarIcon(
                iconRes = R.drawable.ic_more_vert,
                contentDescription = stringResource(R.string.cd_more),
                tint = VrkaTokens.TextSecondary,
                onClick = { menuOpen = true },
            )
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = VrkaTokens.SurfaceElevated,
            ) {
                if (!isCurrent) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.queue_play_next)) },
                        onClick = {
                            menuOpen = false
                            player.moveToPlayNext(index)
                        },
                    )
                }
                if (index > 0) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.queue_move_up)) },
                        onClick = {
                            menuOpen = false
                            player.move(index, index - 1)
                        },
                    )
                }
                if (index < total - 1) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.queue_move_down)) },
                        onClick = {
                            menuOpen = false
                            player.move(index, index + 1)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.queue_remove), color = VrkaTokens.Destructive) },
                    onClick = {
                        menuOpen = false
                        player.removeAt(index)
                    },
                )
            }
        }
    }
}

@Composable
private fun currentQualityLabel(quality: VideoQualityState): String {
    if (quality.actualQuality == VideoQualityState.AUDIO_ONLY) {
        return stringResource(R.string.audio_only)
    }
    val actualLabel = when (quality.actualQuality) {
        VideoQualityState.AUTO -> stringResource(R.string.video_quality_auto)
        else -> quality.options.firstOrNull { it.quality == quality.actualQuality }?.label
            ?: quality.actualQuality
    }
    if (quality.preferredQuality == VideoQualityState.AUTO) {
        val autoText = stringResource(R.string.video_quality_auto)
        return if (quality.actualQuality == VideoQualityState.AUTO) autoText else "$autoText · $actualLabel"
    }
    return actualLabel
}

@Composable
private fun scaleModeLabel(mode: ScaleMode): String = when (mode) {
    ScaleMode.CONTAIN -> stringResource(R.string.player_scale_fit)
    ScaleMode.COVER -> stringResource(R.string.player_scale_crop)
    ScaleMode.FILL -> stringResource(R.string.player_scale_fill)
}

private fun nextScaleMode(mode: ScaleMode): ScaleMode = when (mode) {
    ScaleMode.CONTAIN -> ScaleMode.COVER
    ScaleMode.COVER -> ScaleMode.FILL
    ScaleMode.FILL -> ScaleMode.CONTAIN
}

@Composable
private fun SyncScreenOrientation(
    videoRotation: VrkaPlaybackHost.VideoRotation,
    fullscreen: Boolean,
    enabled: Boolean,
) {
    val context = LocalContext.current
    val desired = when {
        !enabled -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        videoRotation == VrkaPlaybackHost.VideoRotation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        videoRotation == VrkaPlaybackHost.VideoRotation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        fullscreen -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    DisposableEffect(context, desired) {
        context.findActivity()?.requestedOrientation = desired
        onDispose { }
    }
    DisposableEffect(context) {
        onDispose {
            context.findActivity()?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

private suspend fun PointerInputScope.detectVideoStageInteractions(
    isEnabled: () -> Boolean,
    isVideoShown: () -> Boolean,
    isFullscreen: () -> Boolean,
    onTapSurface: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onSetFullscreen: (Boolean) -> Unit,
    onCollapsePlayer: () -> Unit,
    onSetScaleMode: (ScaleMode) -> Unit,
) {
    val verticalThresholdPx = with(this) { 48.dp.toPx() }
    val doubleTapWindowMs = minOf(viewConfiguration.doubleTapTimeoutMillis, 260L)
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        if (!isEnabled()) return@awaitEachGesture
        val slop = viewConfiguration.touchSlop
        var totalDx = 0f
        var totalDy = 0f
        var draggingVertical = false
        var pinched = false
        var aborted = false
        var zoomAccum = 1f

        var pointerUp = false
        while (!pointerUp) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val pressed = event.changes.filter { it.pressed }
            if (event.changes.any { it.isConsumed } && !draggingVertical && !pinched) {
                aborted = true
                break
            }
            if (pressed.size >= 2) {
                pinched = true
                val zoom = event.calculateZoom()
                if (zoom.isFinite() && zoom > 0f) {
                    zoomAccum *= zoom
                    event.changes.forEach { it.consume() }
                }
            } else if (pressed.isEmpty()) {
                pointerUp = true
            } else if (!pinched) {
                val change = pressed.first()
                val delta = change.positionChange()
                totalDx += delta.x
                totalDy += delta.y
                if (!draggingVertical) {
                    if (abs(totalDy) > slop && abs(totalDy) > abs(totalDx)) {
                        draggingVertical = true
                    } else if (abs(totalDx) > slop && abs(totalDx) > abs(totalDy)) {
                        aborted = true
                        break
                    }
                }
                if (draggingVertical) {
                    change.consume()
                }
            }
        }

        if (pinched) {
            if (isVideoShown()) {
                when {
                    zoomAccum >= 1.14f -> onSetScaleMode(ScaleMode.COVER)
                    zoomAccum <= 0.86f -> onSetScaleMode(ScaleMode.CONTAIN)
                }
            }
            return@awaitEachGesture
        }
        if (aborted) return@awaitEachGesture

        if (draggingVertical) {
            if (totalDy <= -verticalThresholdPx) {
                if (!isFullscreen()) {
                    onSetFullscreen(true)
                }
            } else if (totalDy >= verticalThresholdPx) {
                if (isFullscreen()) {
                    onSetFullscreen(false)
                } else {
                    onCollapsePlayer()
                }
            }
            return@awaitEachGesture
        }

        down.consume()
        val secondDown = withTimeoutOrNull(doubleTapWindowMs) {
            awaitFirstDown(requireUnconsumed = true)
        }
        if (secondDown == null) {
            onTapSurface()
        } else {
            val secondUp = withTimeoutOrNull(doubleTapWindowMs) {
                var released = false
                while (!released) {
                    val ev = awaitPointerEvent(PointerEventPass.Main)
                    if (ev.changes.any { it.isConsumed }) return@withTimeoutOrNull false
                    val active = ev.changes.filter { it.pressed }
                    if (active.isEmpty()) {
                        released = true
                    } else {
                        val d = active.first().position - secondDown.position
                        if (abs(d.x) > slop || abs(d.y) > slop) return@withTimeoutOrNull false
                    }
                }
                true
            }
            if (secondUp == true) {
                secondDown.consume()
                onToggleFullscreen()
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

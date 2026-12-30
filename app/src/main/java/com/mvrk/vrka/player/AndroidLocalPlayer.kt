@file:androidx.annotation.OptIn(UnstableApi::class)

package com.mvrk.vrka.player

import android.content.Context
import android.graphics.Matrix
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale
import kotlin.math.abs
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.VideoSize as Media3VideoSize

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

internal class AndroidLocalPlayer(
    private val context: Context,
) : LocalPlayer {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val fxProcessor = VrkaAudioFxProcessor()
    private val fxChain = VrkaAudioProcessorChain(fxProcessor)
    private var timingSink: AudioFxTimingSink? = null
    private var exo: ExoPlayer? = null
    private var textureView: TextureView? = null
    private var videoContainer: ViewGroup? = null
    private var containerLayoutListener: View.OnLayoutChangeListener? = null
    private var textureLayoutListener: View.OnLayoutChangeListener? = null

    private var appliedConfig = PlaybackConfig()
    private var targetVideoHeightPx: Int? = null
    private var hasVideoTrack = false
    private var lastLoadedUri: String? = null
    private var preloadedItem: PlayableItem.LocalMedia? = null
    private var activeSource: PlayableItem.LocalMedia? = null
    internal var onAutoAdvanceListener: ((PlayableItem.LocalMedia) -> Unit)? = null

    private var trackOptions: Map<String, TrackGroupOption> = emptyMap()
    private var captionTrackChoices: List<Pair<CaptionTrack, TrackGroupOption>> = emptyList()
    private var videoQualityTrackGroups: Map<Int, TrackGroupOption> = emptyMap()

    private val _status = MutableStateFlow(PlaybackStatus(state = PlaybackState.Idle))
    override val status: StateFlow<PlaybackStatus> = _status.asStateFlow()

    private val _progress = MutableStateFlow(Progress())
    override val progress: StateFlow<Progress> = _progress.asStateFlow()

    private val _videoQuality = MutableStateFlow(VideoQualityState.DEFAULT)
    override val videoQuality: StateFlow<VideoQualityState> = _videoQuality.asStateFlow()

    private val _captions = MutableStateFlow(CaptionState.DEFAULT)
    override val captions: StateFlow<CaptionState> = _captions.asStateFlow()

    private val _captionLines = MutableStateFlow<List<CaptionLine>>(emptyList())
    override val captionLines: StateFlow<List<CaptionLine>> = _captionLines.asStateFlow()

    private val _audioTracks = MutableStateFlow(AudioTrackState.DEFAULT)
    override val audioTracks: StateFlow<AudioTrackState> = _audioTracks.asStateFlow()

    private val _audioSessionId = MutableStateFlow(0)
    override val audioSessionId: StateFlow<Int> = _audioSessionId.asStateFlow()

    private var tickerJob: Job? = null

    private var videoDecoderName: String? = null
    private var framesPresented = 0
    private var framesDropped = 0

    private data class TrackGroupOption(
        val group: Tracks.Group,
        val trackIndex: Int,
        val format: Format,
    )

    override fun init() {
        ensurePlayer()
    }

    fun attachVideoContainer(container: ViewGroup?) {
        if (videoContainer === container) return
        detachSurfaceFromContainer()
        videoContainer = container
        if (container != null) {
            attachSurfaceToContainer(container)
        }
    }

    fun detachVideoContainerIfMatches(container: ViewGroup) {
        if (videoContainer === container) {
            attachVideoContainer(null)
        }
    }

    override fun load(
        source: PlayableItem.LocalMedia,
        startPositionMs: Long,
        playWhenReady: Boolean,
        config: PlaybackConfig,
    ) {
        val player = ensurePlayer()
        activeSource = source
        lastLoadedUri = source.uri
        preloadedItem = null
        hasVideoTrack = false
        trackOptions = emptyMap()
        captionTrackChoices = emptyList()
        videoQualityTrackGroups = emptyMap()
        _videoQuality.value = VideoQualityState.DEFAULT
        _captions.value = CaptionState.DEFAULT
        _captionLines.value = emptyList()
        _audioTracks.value = AudioTrackState.DEFAULT
        _progress.value = Progress.of(
            positionMs = startPositionMs,
            durationMs = source.durationMs ?: Progress.DURATION_UNKNOWN,
        )

        applyConfigInternal(player, config, force = true)

        val uri = parseMediaUri(source.uri)
        if (!verifyLocalFileAccess(uri)) {
            _status.value = PlaybackStatus(
                state = PlaybackState.Error(
                    PlayerError(
                        code = PlayerError.FILE_MISSING,
                        message = "File missing: ${source.uri}",
                        canRetry = false,
                    ),
                ),
                playWhenReady = playWhenReady,
            )
            return
        }

        val mediaItem = buildMediaItem(source, uri)
        player.setMediaItem(mediaItem, startPositionMs.coerceAtLeast(0L))
        player.playWhenReady = playWhenReady
        player.prepare()
        publishStateSnapshot(player)
        startTickerIfNeeded(player)
    }

    override fun preload(source: PlayableItem.LocalMedia?) {
        val player = exo ?: return
        val cur = player.currentMediaItemIndex
        if (source == null) {
            preloadedItem = null
            if (cur + 1 < player.mediaItemCount) {
                player.removeMediaItems(cur + 1, player.mediaItemCount)
            }
            return
        }
        if (source == preloadedItem && cur + 1 < player.mediaItemCount) return
        val uri = parseMediaUri(source.uri)
        if (!verifyLocalFileAccess(uri)) return
        if (cur + 1 < player.mediaItemCount) {
            player.removeMediaItems(cur + 1, player.mediaItemCount)
        }
        player.addMediaItem(buildMediaItem(source, uri))
        preloadedItem = source
    }

    override fun play() {
        val player = ensurePlayer()
        player.playWhenReady = true
        if (player.playbackState == Media3Player.STATE_IDLE && lastLoadedUri != null) {
            player.prepare()
        }
        publishStateSnapshot(player)
        startTickerIfNeeded(player)
    }

    override fun pause() {
        val player = exo ?: return
        player.playWhenReady = false
        publishStateSnapshot(player)
    }

    override fun seekTo(positionMs: Long) {
        val player = exo ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        player.seekTo(clamped)
        publishProgress(player)
    }

    override fun setConfig(config: PlaybackConfig) {
        val player = exo
        if (player == null) {
            appliedConfig = config
            fxProcessor.applyFx(
                bandsDb = config.eqBands,
                bassBoostDb = config.bassBoostDb,
                virtualizer = config.virtualizer,
                preampDb = config.preampDb,
                inAppAudioFx = config.inAppAudioFx,
            )
            return
        }
        applyConfigInternal(player, config, force = false)
    }

    override fun selectAudioTrack(id: String) {
        val player = exo ?: return
        val chosen = trackOptions[id] ?: return
        val builder = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .addOverride(TrackSelectionOverride(chosen.group.mediaTrackGroup, listOf(chosen.trackIndex)))
        player.trackSelectionParameters = builder.build()
    }

    override fun stop() {
        tickerJob?.cancel()
        tickerJob = null
        exo?.let { player ->
            player.playWhenReady = false
            player.stop()
            player.clearMediaItems()
        }
        preloadedItem = null
        _captionLines.value = emptyList()
        _status.value = PlaybackStatus(state = PlaybackState.Idle, playWhenReady = false)
        _progress.value = Progress()
    }

    override fun reset(reason: String) {
        tickerJob?.cancel()
        tickerJob = null
        exo?.let { player ->
            player.playWhenReady = false
            player.stop()
            player.clearMediaItems()
        }
        preloadedItem = null
        _captionLines.value = emptyList()
        _status.value = PlaybackStatus(state = PlaybackState.Idle, playWhenReady = false)
    }

    override fun release() {
        tickerJob?.cancel()
        tickerJob = null
        detachSurfaceFromContainer()
        exo?.release()
        exo = null
        timingSink = null
        scope.cancel()
        _audioSessionId.value = 0
    }

    override fun pcmLevels(out: FloatArray): Int {
        val delay = timingSink?.delayFrames() ?: 0
        return fxProcessor.readLevels(out, delay)
    }

    override fun pcmWave(out: FloatArray): Int {
        val delay = timingSink?.delayFrames() ?: 0
        return fxProcessor.readWave(out, delay)
    }

    override fun presentedFrames(): Int = framesPresented
    override fun droppedFrames(): Int = framesDropped

    private fun ensurePlayer(): ExoPlayer {
        exo?.let { return it }
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                val baseSink = DefaultAudioSink.Builder(context)
                    .setAudioProcessorChain(fxChain)
                    .setEnableFloatOutput(false)
                    .setEnableAudioOutputPlaybackParameters(false)
                    .build()
                return AudioFxTimingSink(baseSink).also { timingSink = it }
            }
        }
        val player = ExoPlayer.Builder(context, renderersFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ false,
            )
            .setHandleAudioBecomingNoisy(false)
            .build()

        player.addAnalyticsListener(
            object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                    decoderName: String,
                    initializedTimestampMs: Long,
                    initializationDurationMs: Long,
                ) {
                    videoDecoderName = decoderName
                }

                override fun onDroppedVideoFrames(
                    eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                    droppedFrames: Int,
                    elapsedMs: Long,
                ) {
                    framesDropped += droppedFrames
                }

                override fun onRenderedFirstFrame(
                    eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                    output: Any,
                    renderTimeMs: Long,
                ) {
                    framesPresented++
                }
            },
        )

        player.addListener(object : Media3Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                publishStateSnapshot(player)
                publishProgress(player)
                if (playbackState == Media3Player.STATE_READY || playbackState == Media3Player.STATE_BUFFERING) {
                    startTickerIfNeeded(player)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                publishStateSnapshot(player)
                startTickerIfNeeded(player)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Media3Player.PositionInfo,
                newPosition: Media3Player.PositionInfo,
                reason: Int,
            ) {
                publishProgress(player)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason != Media3Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
                val nextSource = preloadedItem ?: return
                if (mediaItem != null && mediaItem.mediaId.isNotEmpty() && mediaItem.mediaId != nextSource.mediaKey) {
                    return
                }
                activeSource = nextSource
                lastLoadedUri = nextSource.uri
                preloadedItem = null
                hasVideoTrack = false
                trackOptions = emptyMap()
                captionTrackChoices = emptyList()
                videoQualityTrackGroups = emptyMap()
                _videoQuality.value = VideoQualityState.DEFAULT
                _captions.value = CaptionState.DEFAULT
                _captionLines.value = emptyList()
                _audioTracks.value = AudioTrackState.DEFAULT

                val cur = player.currentMediaItemIndex
                if (cur > 0) {
                    player.removeMediaItems(0, cur)
                }
                handleTracksChanged(player, player.currentTracks)
                publishStateSnapshot(player)
                publishProgress(player)
                onAutoAdvanceListener?.invoke(nextSource)
            }

            override fun onVideoSizeChanged(videoSize: Media3VideoSize) {
                val mapped = if (videoSize.width > 0 && videoSize.height > 0) {
                    VideoSize(
                        width = videoSize.width,
                        height = videoSize.height,
                        pixelWidthHeightRatio = videoSize.pixelWidthHeightRatio,
                    )
                } else {
                    null
                }
                _status.value = _status.value.copy(videoSize = mapped)
                updateSurfaceLayout()
            }

            override fun onTracksChanged(tracks: Tracks) {
                handleTracksChanged(player, tracks)
            }

            override fun onCues(cueGroup: CueGroup) {
                if (!appliedConfig.captionVisible) {
                    _captionLines.value = emptyList()
                    return
                }
                val lines = cueGroup.cues.mapIndexedNotNull { idx, cue ->
                    val text = cue.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
                    CaptionLine(id = idx, text = text)
                }
                _captionLines.value = lines
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                _audioSessionId.value = audioSessionId.coerceAtLeast(0)
            }

            override fun onPlayerError(error: PlaybackException) {
                _status.value = _status.value.copy(
                    state = PlaybackState.Error(mapError(error)),
                )
            }
        })

        _audioSessionId.value = player.audioSessionId.coerceAtLeast(0)
        exo = player
        videoContainer?.let(::attachSurfaceToContainer)
        return player
    }

    private fun attachSurfaceToContainer(container: ViewGroup) {
        val player = exo ?: return
        val tv = TextureView(container.context).apply {
            keepScreenOn = true
        }
        textureView = tv
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER,
        )
        container.addView(tv, 0, lp)
        val cListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            mainHandler.post { updateSurfaceLayout() }
        }
        val tListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            mainHandler.post { updateSurfaceLayout() }
        }
        container.addOnLayoutChangeListener(cListener)
        tv.addOnLayoutChangeListener(tListener)
        containerLayoutListener = cListener
        textureLayoutListener = tListener
        player.setVideoTextureView(tv)
        updateSurfaceLayout()
    }

    private fun detachSurfaceFromContainer() {
        val container = videoContainer
        val tv = textureView
        containerLayoutListener?.let { listener ->
            container?.removeOnLayoutChangeListener(listener)
        }
        containerLayoutListener = null
        textureLayoutListener?.let { listener ->
            tv?.removeOnLayoutChangeListener(listener)
        }
        textureLayoutListener = null
        if (tv != null) {
            exo?.clearVideoTextureView(tv)
            (tv.parent as? ViewGroup)?.removeView(tv)
        }
        textureView = null
        videoContainer = null
    }

    private fun updateSurfaceLayout() {
        val container = videoContainer ?: return
        val tv = textureView ?: return
        val vw = tv.width.takeIf { it > 0 } ?: container.width
        val vh = tv.height.takeIf { it > 0 } ?: container.height
        if (vw <= 0 || vh <= 0) return

        val showVideo = showsVideo(appliedConfig, _videoQuality.value) && !appliedConfig.videoHidden
        tv.visibility = if (showVideo) View.VISIBLE else View.INVISIBLE

        val videoSize = _status.value.videoSize
        var sx = 1f
        var sy = 1f
        if (appliedConfig.scaleMode != ScaleMode.FILL && videoSize != null && videoSize.aspectRatio > 0f) {
            val vAspect = videoSize.aspectRatio
            val cAspect = vw.toFloat() / vh.toFloat()
            when (appliedConfig.scaleMode) {
                ScaleMode.CONTAIN -> if (cAspect > vAspect) {
                    sx = vAspect / cAspect
                } else {
                    sy = cAspect / vAspect
                }
                ScaleMode.COVER -> if (cAspect > vAspect) {
                    sy = cAspect / vAspect
                } else {
                    sx = vAspect / cAspect
                }
                ScaleMode.FILL -> Unit
            }
        }
        val matrix = Matrix().apply {
            setScale(sx, sy, vw / 2f, vh / 2f)
        }
        tv.setTransform(matrix)
        tv.invalidate()
    }

    private fun applyConfigInternal(player: ExoPlayer, next: PlaybackConfig, force: Boolean) {
        val prev = appliedConfig
        appliedConfig = next

        if (force || prev.volume != next.volume) {
            player.volume = next.volume.coerceIn(0f, 1f)
        }
        if (force || prev.speed != next.speed || prev.pitchFactor != next.pitchFactor) {
            player.playbackParameters = PlaybackParameters(
                next.speed.coerceIn(0.25f, 4f),
                next.pitchFactor.coerceIn(0.5f, 2f),
            )
        }
        if (force || prev.loop != next.loop) {
            player.repeatMode = if (next.loop) Media3Player.REPEAT_MODE_ONE else Media3Player.REPEAT_MODE_OFF
        }
        if (
            force ||
            prev.eqBands != next.eqBands ||
            prev.bassBoostDb != next.bassBoostDb ||
            prev.virtualizer != next.virtualizer ||
            prev.preampDb != next.preampDb ||
            prev.inAppAudioFx != next.inAppAudioFx
        ) {
            fxProcessor.applyFx(
                bandsDb = next.eqBands,
                bassBoostDb = next.bassBoostDb,
                virtualizer = next.virtualizer,
                preampDb = next.preampDb,
                inAppAudioFx = next.inAppAudioFx,
            )
        }

        val trackBuilder = player.trackSelectionParameters.buildUpon()
        var trackParamsChanged = false

        val hideVideo = next.audioOnly ||
            next.videoHidden ||
            next.preferVideoQuality.first == VideoQualityState.AUDIO_ONLY
        val prevHideVideo = prev.audioOnly ||
            prev.videoHidden ||
            prev.preferVideoQuality.first == VideoQualityState.AUDIO_ONLY

        if (force || hideVideo != prevHideVideo || prev.preferVideoQuality != next.preferVideoQuality) {
            trackParamsChanged = true
            trackBuilder.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, hideVideo)
            if (!hideVideo) {
                val prefQuality = next.preferVideoQuality.first
                val maxHeight = VideoQualityState.heightForQuality(prefQuality)
                targetVideoHeightPx = maxHeight
                val overrideGroup = maxHeight?.let { h -> videoQualityTrackGroups[h] }
                trackBuilder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                if (overrideGroup != null) {
                    trackBuilder.addOverride(
                        TrackSelectionOverride(overrideGroup.group.mediaTrackGroup, listOf(overrideGroup.trackIndex)),
                    )
                } else {
                    trackBuilder.setMaxVideoSize(Int.MAX_VALUE, maxHeight ?: Int.MAX_VALUE)
                }
            }
        }

        if (force || prev.captionVisible != next.captionVisible || prev.preferCaptionLanguage != next.preferCaptionLanguage) {
            trackParamsChanged = true
            trackBuilder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !next.captionVisible)
            trackBuilder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            if (next.captionVisible) {
                val wantedId = next.preferCaptionLanguage.first
                val match = captionTrackChoices.firstOrNull { (track, _) ->
                    track.id == wantedId || track.languageCode == wantedId
                }
                if (match != null) {
                    trackBuilder.addOverride(
                        TrackSelectionOverride(match.second.group.mediaTrackGroup, listOf(match.second.trackIndex)),
                    )
                } else if (wantedId != PlaybackConfig.UNDETERMINED_LANGUAGE) {
                    trackBuilder.setPreferredTextLanguage(wantedId)
                }
            } else {
                _captionLines.value = emptyList()
            }
        }

        if (trackParamsChanged) {
            player.trackSelectionParameters = trackBuilder.build()
        }

        if (force || prev.scaleMode != next.scaleMode || hideVideo != prevHideVideo) {
            player.videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            updateSurfaceLayout()
        }

        if (!next.audioOnly &&
            (next.preferVideoQuality.first != _videoQuality.value.preferredQuality ||
                _videoQuality.value.actualQuality == VideoQualityState.AUDIO_ONLY)
        ) {
            val nextPreferred = next.preferVideoQuality.first
            val nextActual = if (_videoQuality.value.actualQuality == VideoQualityState.AUDIO_ONLY) {
                nextPreferred
            } else {
                _videoQuality.value.actualQuality
            }
            _videoQuality.value = _videoQuality.value.copy(
                preferredQuality = nextPreferred,
                actualQuality = nextActual,
            )
        }
    }

    private fun handleTracksChanged(player: ExoPlayer, tracks: Tracks) {
        val discoveredAudio = mutableListOf<AudioTrack>()
        val audioMap = linkedMapOf<String, TrackGroupOption>()
        var selectedAudioId: String? = null

        val discoveredCaptions = mutableListOf<Pair<CaptionTrack, TrackGroupOption>>()
        var selectedCaptionId: String? = null

        val videoTiers = linkedMapOf<Int, TrackGroupOption>()
        var activeVideoHeight = 0
        var anyVideo = false

        tracks.groups.forEachIndexed { gIdx, group ->
            for (tIdx in 0 until group.length) {
                val format = group.getTrackFormat(tIdx)
                val selected = group.isTrackSelected(tIdx)
                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        anyVideo = true
                        if (format.height > 0) {
                            val opt = VideoQualityState.optionForHeight(format.height)
                            val h = VideoQualityState.heightForQuality(opt.quality) ?: format.height
                            videoTiers.putIfAbsent(h, TrackGroupOption(group, tIdx, format))
                            if (selected) activeVideoHeight = format.height
                        }
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        val id = "a:$gIdx:$tIdx"
                        val lang = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }
                        val langLabel = lang?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()) }
                            ?.takeIf { it.isNotBlank() }
                        val chLabel = when (format.channelCount) {
                            1 -> "Mono"
                            2 -> "Stereo"
                            6 -> "5.1"
                            else -> if (format.channelCount > 0) "${format.channelCount}ch" else null
                        }
                        val label = listOfNotNull(
                            format.label?.takeIf { it.isNotBlank() } ?: langLabel,
                            chLabel,
                        ).joinToString(" · ").ifBlank { "Track ${discoveredAudio.size + 1}" }
                        val track = AudioTrack(id = id, displayName = label)
                        discoveredAudio += track
                        audioMap[id] = TrackGroupOption(group, tIdx, format)
                        if (selected) selectedAudioId = id
                    }
                    C.TRACK_TYPE_TEXT -> {
                        val lang = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED } ?: "sub"
                        val langDisplay = Locale.forLanguageTag(lang).getDisplayLanguage(Locale.getDefault())
                            .takeIf { it.isNotBlank() } ?: lang.uppercase(Locale.US)
                        val name = format.label?.takeIf { it.isNotBlank() } ?: langDisplay
                        val id = "t:$gIdx:$tIdx:$lang"
                        val cap = CaptionTrack(languageCode = lang, displayName = name, id = id)
                        discoveredCaptions += cap to TrackGroupOption(group, tIdx, format)
                        if (selected) selectedCaptionId = id
                    }
                }
            }
        }

        hasVideoTrack = anyVideo
        trackOptions = audioMap
        captionTrackChoices = discoveredCaptions
        videoQualityTrackGroups = videoTiers

        _audioTracks.value = AudioTrackState(
            tracks = discoveredAudio,
            selectedId = selectedAudioId ?: discoveredAudio.firstOrNull()?.id,
        )
        _captions.value = CaptionState(
            tracks = discoveredCaptions.map { it.first },
            selectedLanguage = selectedCaptionId,
        )

        if (!anyVideo) {
            _videoQuality.value = VideoQualityState(
                options = emptyList(),
                actualQuality = VideoQualityState.AUDIO_ONLY,
                preferredQuality = VideoQualityState.AUDIO_ONLY,
            )
        } else {
            val tierOptions = videoTiers.keys.sorted().map { h -> VideoQualityState.optionForHeight(h) }.distinctBy { it.quality }
            val actual = when {
                appliedConfig.audioOnly -> VideoQualityState.AUDIO_ONLY
                activeVideoHeight > 0 -> VideoQualityState.optionForHeight(activeVideoHeight).quality
                else -> VideoQualityState.AUTO
            }
            val pref = if (appliedConfig.audioOnly) VideoQualityState.AUDIO_ONLY else appliedConfig.preferVideoQuality.first
            _videoQuality.value = VideoQualityState(
                options = VideoQualityState.LOCAL_BASE_OPTIONS + tierOptions,
                actualQuality = actual,
                preferredQuality = pref,
            )
        }
        updateSurfaceLayout()
    }

    private fun buildMediaItem(source: PlayableItem.LocalMedia, uri: Uri): MediaItem {
        val subs = source.subtitleUris.mapNotNull { subUriText ->
            val parsed = parseMediaUri(subUriText)
            if (!verifyLocalFileAccess(parsed)) return@mapNotNull null
            val mime = guessSubtitleMimeType(subUriText) ?: return@mapNotNull null
            val lang = guessSubtitleLanguage(subUriText)
            MediaItem.SubtitleConfiguration.Builder(parsed)
                .setMimeType(mime)
                .setLanguage(lang)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
        return MediaItem.Builder()
            .setMediaId(source.mediaKey)
            .setUri(uri)
            .setSubtitleConfigurations(subs)
            .build()
    }

    private fun parseMediaUri(raw: String): Uri {
        val parsed = Uri.parse(raw)
        return if (parsed.scheme.isNullOrBlank()) Uri.fromFile(File(raw)) else parsed
    }

    private fun verifyLocalFileAccess(uri: Uri): Boolean = when (uri.scheme?.lowercase(Locale.US)) {
        null, "", "file" -> uri.path?.let { File(it).isFile } == true
        else -> true
    }

    private fun guessSubtitleMimeType(uriText: String): String? {
        val lower = uriText.substringBefore('?').lowercase(Locale.US)
        return when {
            lower.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
            lower.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            lower.endsWith(".ass") || lower.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            lower.endsWith(".ttml") -> MimeTypes.APPLICATION_TTML
            else -> null
        }
    }

    private fun guessSubtitleLanguage(uriText: String): String {
        val name = uriText.substringBefore('?').substringAfterLast('/')
        val stem = name.substringBeforeLast('.', name)
        val candidate = stem.substringAfterLast('.', "")
        return if (candidate.length in 2..5 && candidate.all { it.isLetter() || it == '-' }) {
            candidate
        } else {
            "en"
        }
    }

    private fun mapError(error: PlaybackException): PlayerError {
        val cause = error.cause
        return when {
            cause is FileNotFoundException ||
                (cause is FileDataSource.FileDataSourceException && cause.cause is FileNotFoundException) ->
                PlayerError(
                    code = PlayerError.FILE_MISSING,
                    message = error.localizedMessage ?: "Media file missing",
                    canRetry = false,
                    cause = error,
                )
            cause is SecurityException ||
                (cause is DataSourceException && cause.reason == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) ->
                PlayerError(
                    code = PlayerError.FOLDER_ACCESS_LOST,
                    message = error.localizedMessage ?: "Cannot access media URI",
                    canRetry = false,
                    cause = error,
                )
            cause is MediaCodecRenderer.DecoderInitializationException ||
                error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
                PlayerError(
                    code = PlayerError.VIDEO_DECODER_FAILED,
                    message = error.localizedMessage ?: "Video decoder error",
                    canRetry = true,
                    needReset = true,
                    cause = error,
                )
            else ->
                PlayerError(
                    code = PlayerError.PLAYBACK_ERROR,
                    message = error.localizedMessage ?: error.errorCodeName,
                    canRetry = true,
                    needReset = false,
                    cause = error,
                )
        }
    }

    private fun publishStateSnapshot(player: ExoPlayer) {
        val existingError = (_status.value.state as? PlaybackState.Error)?.takeIf {
            player.playerError != null
        }
        val state = if (existingError != null) {
            existingError
        } else {
            val buffering = player.playbackState == Media3Player.STATE_BUFFERING
            val ended = player.playbackState == Media3Player.STATE_ENDED
            when (player.playbackState) {
                Media3Player.STATE_IDLE -> PlaybackState.Idle
                Media3Player.STATE_BUFFERING, Media3Player.STATE_READY, Media3Player.STATE_ENDED ->
                    PlaybackState.Prepared(
                        playWhenReady = player.playWhenReady,
                        buffering = buffering,
                        ended = ended,
                    )
                else -> PlaybackState.Idle
            }
        }
        _status.value = _status.value.copy(
            state = state,
            playWhenReady = player.playWhenReady,
        )
    }

    private fun publishProgress(player: ExoPlayer) {
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: activeSource?.durationMs
            ?: Progress.DURATION_UNKNOWN
        _progress.value = Progress.of(
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = dur,
            bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0L),
            seekable = player.isCurrentMediaItemSeekable,
        )
    }

    private fun startTickerIfNeeded(player: ExoPlayer) {
        tickerJob?.cancel()
        if (!player.playWhenReady && player.playbackState == Media3Player.STATE_IDLE) return
        tickerJob = scope.launch {
            while (isActive) {
                publishProgress(player)
                if (player.playbackState == Media3Player.STATE_ENDED && !player.playWhenReady) break
                delay(200L)
            }
        }
    }
}

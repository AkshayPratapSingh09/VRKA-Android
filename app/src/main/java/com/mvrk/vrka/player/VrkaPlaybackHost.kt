package com.mvrk.vrka.player

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import com.mvrk.vrka.DownloadAccounting
import com.mvrk.vrka.DownloadJob
import com.mvrk.vrka.JobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/*
 * Application-wide playback host coordinating VrkaPlayerImpl, AudioFocusCoordinator,
 * SystemAudioEffects, Picture-in-Picture state, and background PlaybackService startup.
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

internal class VrkaPlaybackHost(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    val player: Player = VrkaPlayerImpl(
        localEngineFactory = { AndroidLocalPlayer(appContext) },
        mainDispatcher = Dispatchers.Main.immediate,
    )

    private val audioFocus = AudioFocusCoordinator(appContext, player, scope)
    private val systemEffects = SystemAudioEffects(appContext, player, scope)

    private val _nowPlayingExpanded = MutableStateFlow(false)
    val nowPlayingExpanded: StateFlow<Boolean> = _nowPlayingExpanded.asStateFlow()

    private val _videoFullscreen = MutableStateFlow(false)
    val videoFullscreen: StateFlow<Boolean> = _videoFullscreen.asStateFlow()

    private val _inPip = MutableStateFlow(false)
    val inPip: StateFlow<Boolean> = _inPip.asStateFlow()

    enum class VideoRotation { Free, Landscape, Portrait }

    private val _videoRotation = MutableStateFlow(VideoRotation.Free)
    val videoRotation: StateFlow<VideoRotation> = _videoRotation.asStateFlow()

    private var demotedToAudioOnly = false
    private var serviceStartedForItem = false

    init {
        mainHandler.post {
            audioFocus.start()
            systemEffects.start()
        }
        scope.launch(Dispatchers.Main.immediate) {
            player.queue.map { it.currentItem != null }
                .distinctUntilChanged()
                .collectLatest { hasItem ->
                    if (hasItem) {
                        ensureServiceStarted()
                    } else {
                        serviceStartedForItem = false
                    }
                }
        }
    }

    private fun ensureServiceStarted() {
        val st = player.status.value
        val active = isPlaying(st, player.queue.value)
        if (!active && serviceStartedForItem) return
        val intent = Intent(appContext, PlaybackService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && active) {
                ContextCompat.startForegroundService(appContext, intent)
                serviceStartedForItem = true
            } else {
                appContext.startService(intent)
                serviceStartedForItem = true
            }
        }
    }

    fun openNowPlaying() {
        _nowPlayingExpanded.value = true
    }

    fun closeNowPlaying() {
        _videoFullscreen.value = false
        _videoRotation.value = VideoRotation.Free
        _nowPlayingExpanded.value = false
    }

    fun setFullscreen(fullscreen: Boolean) {
        _videoFullscreen.value = fullscreen
        if (!fullscreen) {
            _videoRotation.value = VideoRotation.Free
        }
    }

    fun setVideoRotation(rotation: VideoRotation) {
        _videoRotation.value = rotation
    }

    fun toggleScreenOrientation(currentlyLandscape: Boolean) {
        _videoRotation.value = if (currentlyLandscape) {
            VideoRotation.Portrait
        } else {
            VideoRotation.Landscape
        }
    }

    fun attachVideoContainer(container: ViewGroup?) {
        player.attachVideoContainer(container)
    }

    fun detachVideoContainerIfMatches(container: ViewGroup) {
        player.detachVideoContainerIfMatches(container)
    }

    fun autoEnterPipEligible(): Boolean {
        if (!player.config.value.let { showsVideo(it, player.videoQuality.value) }) return false
        if (!_nowPlayingExpanded.value && !_videoFullscreen.value) return false
        return isPlaying(player.status.value, player.queue.value)
    }

    fun onPipStarted() {
        _inPip.value = true
    }

    fun onPipStopped(inForeground: Boolean) {
        _inPip.value = false
        if (inForeground) {
            onEnterForeground()
            return
        }
        demoteToAudioOnlyForBackground()
        player.pause()
    }

    fun onLeaveToBackground() {
        if (_inPip.value) return
        if (isPlaying(player.status.value, player.queue.value)) {
            ensureServiceStarted()
        }
        demoteToAudioOnlyForBackground()
    }

    fun onEnterForeground() {
        if (demotedToAudioOnly) {
            player.setAudioOnly(false)
            demotedToAudioOnly = false
        }
    }

    private fun demoteToAudioOnlyForBackground() {
        if (player.queue.value.currentItem == null) return
        if (player.config.value.audioOnly) return
        if (player.videoQuality.value.preferredQuality == VideoQualityState.AUDIO_ONLY) return
        demotedToAudioOnly = true
        player.setAudioOnly(true)
    }

    fun playFromHistory(
        jobs: List<DownloadJob>,
        clickedJob: DownloadJob,
        clickedUri: String,
        fileExists: (String) -> Boolean,
        audioOnly: Boolean = false,
    ): Boolean {
        val (queueItems, startIndex) = buildHistoryQueue(jobs, clickedJob, clickedUri, fileExists)
        if (queueItems.isEmpty() || startIndex !in queueItems.indices) return false
        mainHandler.post {
            demotedToAudioOnly = false
            player.setAudioOnly(audioOnly)
            player.setQueue(
                items = queueItems,
                playIndex = startIndex,
                startPositionMs = 0L,
                playWhenReady = true,
                origin = QueueOrigin.History,
            )
            _nowPlayingExpanded.value = true
            ensureServiceStarted()
        }
        return true
    }

    companion object {
        internal fun buildHistoryQueue(
            jobs: List<DownloadJob>,
            clickedJob: DownloadJob,
            clickedUri: String,
            fileExists: (String) -> Boolean,
        ): Pair<List<PlayableItem.LocalMedia>, Int> {
            val doneJobs = jobs.filter { it.state == JobState.DONE }
            val result = ArrayList<PlayableItem.LocalMedia>(doneJobs.size)
            var matchedIndex = -1

            for (job in doneJobs) {
                val uris = job.outputUris.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                if (uris.isEmpty()) continue
                val (subUris, mediaUris) = uris.partition { uri ->
                    val ext = uri.substringBefore('?').substringAfterLast('.', "")
                    ext.isNotBlank() && DownloadAccounting.isSubtitleExtension(ext)
                }
                val candidateMedia = mediaUris.ifEmpty { uris }
                val existingMedia = candidateMedia.filter(fileExists)
                if (existingMedia.isEmpty()) continue

                val existingSubs = subUris.filter(fileExists)
                for (mediaUri in existingMedia) {
                    val item = PlayableItem.LocalMedia(
                        uri = mediaUri,
                        title = job.title.takeIf { it.isNotBlank() }
                            ?: mediaUri.substringAfterLast('/'),
                        artist = job.uploader.takeIf { it.isNotBlank() },
                        thumbnailUrl = job.thumbnailUrl,
                        jobId = job.id,
                        outputUris = job.outputUris,
                        subtitleUris = existingSubs,
                        durationText = job.durationText,
                        sourceUrl = job.request.url,
                        actualResolution = job.actualResolution,
                        mediaSizeBytes = job.actualFinalFileBytes,
                    )
                    if (job.id == clickedJob.id && mediaUri == clickedUri && matchedIndex < 0) {
                        matchedIndex = result.size
                    } else if (job.id == clickedJob.id && matchedIndex < 0) {
                        matchedIndex = result.size
                    }
                    result += item
                }
            }

            if (matchedIndex < 0 && fileExists(clickedUri)) {
                val item = PlayableItem.LocalMedia(
                    uri = clickedUri,
                    title = clickedJob.title.takeIf { it.isNotBlank() }
                        ?: clickedUri.substringAfterLast('/'),
                    artist = clickedJob.uploader.takeIf { it.isNotBlank() },
                    thumbnailUrl = clickedJob.thumbnailUrl,
                    jobId = clickedJob.id,
                    outputUris = clickedJob.outputUris.ifEmpty { listOf(clickedUri) },
                    durationText = clickedJob.durationText,
                    sourceUrl = clickedJob.request.url,
                    actualResolution = clickedJob.actualResolution,
                    mediaSizeBytes = clickedJob.actualFinalFileBytes,
                )
                result.add(0, item)
                matchedIndex = 0
            }

            return result to matchedIndex.coerceAtLeast(0)
        }
    }
}

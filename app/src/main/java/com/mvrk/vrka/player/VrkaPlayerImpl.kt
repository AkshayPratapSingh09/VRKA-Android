package com.mvrk.vrka.player

import android.view.ViewGroup
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.random.Random

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

internal class VrkaPlayerImpl(
    private val localEngineFactory: () -> AndroidLocalPlayer,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    random: Random = Random.Default,
) : Player {
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val controller = QueueController(random)

    private var localEngine: AndroidLocalPlayer? = null
    private var attachedVideoContainer: ViewGroup? = null

    private var playWhenReadyIntent = false
    private var released = false

    private var configSeq = 0L
    private fun nextSeq(): Long = ++configSeq

    private var loadGeneration = 0
    private var advancedGeneration = -1
    private var prepareNextIndex: Int? = null
    private var prepareNextArmed = false
    private var preloadNowGeneration = -1
    private var queueOrigin = QueueOrigin.Unknown
    private var lastChange = QueueChange.Load

    private val engineJobs = mutableListOf<Job>()
    private var sleepJob: Job? = null

    private val _status = MutableStateFlow(PlaybackStatus())
    override val status: StateFlow<PlaybackStatus> = _status.asStateFlow()

    private val _progress = MutableStateFlow(Progress())
    override val progress: StateFlow<Progress> = _progress.asStateFlow()

    private val _queue = MutableStateFlow(QueueState())
    override val queue: StateFlow<QueueState> = _queue.asStateFlow()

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

    private val _sleepTimerMs = MutableStateFlow<Long?>(null)
    override val sleepTimerMs: StateFlow<Long?> = _sleepTimerMs.asStateFlow()

    private val _sleepAfterCurrent = MutableStateFlow(false)
    override val sleepAfterCurrent: StateFlow<Boolean> = _sleepAfterCurrent.asStateFlow()

    private val _rateLocked = MutableStateFlow(false)
    override val rateLocked: StateFlow<Boolean> = _rateLocked.asStateFlow()

    private val _orderLock = MutableStateFlow<LoopMode?>(null)
    override val orderLock: StateFlow<LoopMode?> = _orderLock.asStateFlow()

    private val _queueLocked = MutableStateFlow(false)
    override val queueLocked: StateFlow<Boolean> = _queueLocked.asStateFlow()

    private val _config = MutableStateFlow(PlaybackConfig())
    override val config: StateFlow<PlaybackConfig> = _config.asStateFlow()
    private var currentConfig: PlaybackConfig
        get() = _config.value
        set(value) { _config.value = value }

    private var ducked = false
    private var fadeGain = 1f
    private var videoHidden = false
    private var loudnessScale = 1f

    private val engineConfig: PlaybackConfig
        get() = currentConfig.let {
            if (it.inAppAudioFx) {
                it
            } else {
                it.copy(eqBands = List(10) { 0f }, bassBoostDb = 0f, virtualizer = 1f, preampDb = 0f)
            }
        }.let {
            if (_rateLocked.value) it.copy(speed = 1f, pitchFactor = 1f) else it
        }.let {
            val duck = if (ducked) DUCK_VOLUME else 1f
            it.copy(
                volume = (it.volume * duck * fadeGain * (if (it.stableVolume) loudnessScale else 1f))
                    .coerceIn(0f, 1f),
                videoHidden = videoHidden,
            )
        }

    private fun ensureEngine(): AndroidLocalPlayer {
        localEngine?.let { return it }
        return localEngineFactory().also { created ->
            localEngine = created
            created.onAutoAdvanceListener = ::onEngineAutoAdvanced
            created.attachVideoContainer(attachedVideoContainer)
            bindEngine(created)
        }
    }

    private fun bindEngine(engine: AndroidLocalPlayer) {
        engineJobs.forEach { it.cancel() }
        engineJobs.clear()
        engineJobs += scope.launch {
            var ended = engine.status.value.state.isEnded()
            engine.status.collect { snapshot ->
                publishStatus(snapshot)
                val wasEnded = ended
                ended = snapshot.state.isEnded()
                if (!ended) {
                    maybePreloadNext()
                } else if (!wasEnded) {
                    onTrackEnded()
                }
            }
        }
        engineJobs += scope.launch {
            engine.progress.collect { p ->
                _progress.value = p
                maybePreloadNext()
            }
        }
        engineJobs += scope.launch { engine.videoQuality.collect { _videoQuality.value = it } }
        engineJobs += scope.launch { engine.captions.collect { _captions.value = it } }
        engineJobs += scope.launch { engine.captionLines.collect { _captionLines.value = it } }
        engineJobs += scope.launch { engine.audioTracks.collect { _audioTracks.value = it } }
        engineJobs += scope.launch { engine.audioSessionId.collect { _audioSessionId.value = it } }
    }

    override fun attachVideoContainer(container: ViewGroup?) {
        attachedVideoContainer = container
        localEngine?.attachVideoContainer(container)
    }

    override fun detachVideoContainerIfMatches(container: ViewGroup) {
        if (attachedVideoContainer === container) {
            attachedVideoContainer = null
        }
        localEngine?.detachVideoContainerIfMatches(container)
    }

    override fun setQueue(
        items: List<PlayableItem>,
        playIndex: Int,
        startPositionMs: Long,
        playWhenReady: Boolean,
        queueId: String?,
        origin: QueueOrigin,
    ) {
        if (released) return
        queueOrigin = origin
        lastChange = QueueChange.Load
        controller.setQueue(items, playIndex, queueId ?: UUID.randomUUID().toString())
        setPlayWhenReadyIntent(playWhenReady)
        if (items.isEmpty()) {
            publishQueue(refreshNext = false)
            stopActive()
        } else {
            publishQueue(refreshNext = false)
            loadCurrent(startPositionMs)
        }
    }

    override fun add(items: List<PlayableItem>, at: Int?, owner: Boolean) {
        if (released || (_queueLocked.value && !owner)) return
        controller.add(items, at)
        publishQueue()
    }

    override fun addToPlayNext(items: List<PlayableItem>) {
        if (released || _queueLocked.value) return
        controller.addNext(items)
        publishQueue()
    }

    override fun moveToPlayNext(index: Int) {
        if (released || _queueLocked.value) return
        controller.moveNext(index)
        publishQueue()
    }

    override fun move(from: Int, to: Int) {
        if (released || _queueLocked.value) return
        controller.move(from, to)
        publishQueue()
    }

    override fun move(fromIndex: Int, toIndex: Int, newIndex: Int) {
        if (released || _queueLocked.value) return
        controller.moveRange(fromIndex, toIndex, newIndex)
        publishQueue()
    }

    override fun removeAt(index: Int) {
        if (released || _queueLocked.value) return
        val removedCurrent = controller.removeAt(index)
        if (removedCurrent) {
            lastChange = QueueChange.User
            publishQueue(refreshNext = false)
            if (controller.state.currentIndex >= 0) {
                loadCurrent(0L)
            } else {
                refreshPrepareNext()
                stopActive()
            }
        } else {
            publishQueue()
        }
    }

    override fun remove(fromIndex: Int, toIndex: Int) {
        if (released || _queueLocked.value) return
        val removedCurrent = controller.removeRange(fromIndex, toIndex)
        if (removedCurrent) {
            lastChange = QueueChange.User
            publishQueue(refreshNext = false)
            if (controller.state.currentIndex >= 0) {
                loadCurrent(0L)
            } else {
                refreshPrepareNext()
                stopActive()
            }
        } else {
            publishQueue()
        }
    }

    override fun clearQueue() {
        if (released) return
        controller.clear()
        publishQueue(refreshNext = false)
        stopActive()
    }

    override fun playAt(index: Int) {
        if (released) return
        val s = _status.value
        if (index == controller.state.currentIndex && !s.state.isEnded() && s.state !is PlaybackState.Error) {
            if (!s.playWhenReady) play()
            return
        }
        if (controller.moveTo(index)) {
            lastChange = QueueChange.User
            publishQueue(refreshNext = false)
            setPlayWhenReadyIntent(true)
            loadCurrent(0L)
        }
    }

    override fun play() {
        if (released) return
        setPlayWhenReadyIntent(true)
        when (val state = _status.value.state) {
            is PlaybackState.Prepared -> {
                if (state.ended) {
                    seekTo(0L)
                }
                localEngine?.play()
            }
            is PlaybackState.Error -> if (state.error.canRetry && controller.state.currentItem != null) {
                loadCurrent(_progress.value.positionMs)
            }
            PlaybackState.Idle, is PlaybackState.Uninitialized -> if (controller.state.currentItem != null) {
                loadCurrent(_progress.value.positionMs)
            }
        }
    }

    override fun pause() {
        if (released) return
        setPlayWhenReadyIntent(false)
        localEngine?.pause()
    }

    override fun togglePlay() {
        val status = _status.value
        when {
            status.state.isEnded() -> {
                seekTo(0L)
                play()
            }
            status.playWhenReady -> pause()
            else -> play()
        }
    }

    override fun stop() {
        if (released) return
        setPlayWhenReadyIntent(false)
        stopActive()
    }

    override fun seekTo(positionMs: Long) {
        if (released) return
        localEngine?.seekTo(positionMs.coerceAtLeast(0L))
    }

    override fun skipNext() {
        if (released) return
        val next = controller.advance(userInitiated = true)
        if (next != null) {
            lastChange = QueueChange.User
            publishQueue(refreshNext = false)
            setPlayWhenReadyIntent(true)
            loadCurrent(0L)
        }
    }

    override fun skipPrev() {
        if (released) return
        if (_progress.value.positionMs > SMART_PREV_THRESHOLD_MS) {
            seekTo(0L)
            return
        }
        val prev = controller.previous()
        if (prev != null) {
            lastChange = QueueChange.User
            publishQueue(refreshNext = false)
            setPlayWhenReadyIntent(true)
            loadCurrent(0L)
        } else {
            seekTo(0L)
        }
    }

    override fun fastForward(ms: Long) {
        seekTo(_progress.value.positionMs + ms)
    }

    override fun rewind(ms: Long) {
        seekTo((_progress.value.positionMs - ms).coerceAtLeast(0L))
    }

    override fun preloadNext() {
        if (released) return
        preloadNowGeneration = loadGeneration
        maybePreloadNext()
    }

    override fun reload() {
        if (released || controller.state.currentItem == null) return
        val resumeMs = _progress.value.positionMs.coerceAtLeast(0L)
        setPlayWhenReadyIntent(true)
        localEngine?.reset("reload")
        loadCurrent(resumeMs)
    }

    override fun setLoopMode(mode: LoopMode) {
        controller.setLoopMode(mode)
        syncEngineLoop()
        publishQueue()
    }

    override fun setShuffle(enabled: Boolean) {
        controller.setShuffle(enabled)
        publishQueue()
    }

    override fun setOrderLock(loopMode: LoopMode?) {
        if (_orderLock.value == loopMode) return
        _orderLock.value = loopMode
        controller.orderLock = loopMode
        syncEngineLoop()
        publishQueue()
    }

    override fun setQueueLocked(locked: Boolean) {
        _queueLocked.value = locked
    }

    override var volume: Float
        get() = currentConfig.volume
        set(value) = pushConfig(currentConfig.copy(volume = value.coerceIn(0f, 1f)))

    override fun setDucked(ducked: Boolean) {
        if (this.ducked == ducked) return
        this.ducked = ducked
        localEngine?.setConfig(engineConfig)
    }

    override fun setFadeGain(gain: Float) {
        val clamped = gain.coerceIn(0f, 1f)
        if (fadeGain == clamped) return
        fadeGain = clamped
        localEngine?.setConfig(engineConfig)
    }

    override var speed: Float
        get() = currentConfig.speed
        set(value) = pushConfig(currentConfig.copy(speed = value.coerceIn(0.25f, 4f)))

    override fun setPitch(pitch: Float) = pushConfig(currentConfig.copy(pitchFactor = pitch.coerceIn(0.5f, 2f)))

    override fun setRateLocked(locked: Boolean) {
        if (_rateLocked.value == locked) return
        _rateLocked.value = locked
        localEngine?.setConfig(engineConfig)
    }

    override fun setEqBands(bands: List<Float>) {
        val ten = (bands + List(10) { 0f }).take(10).map { it.coerceIn(-12f, 12f) }
        pushConfig(currentConfig.copy(eqBands = ten))
    }

    override fun setBassBoost(db: Float) = pushConfig(currentConfig.copy(bassBoostDb = db.coerceIn(-12f, 12f)))

    override fun setVirtualizer(width: Float) = pushConfig(currentConfig.copy(virtualizer = width.coerceIn(0.5f, 2f)))

    override fun setPreamp(db: Float) = pushConfig(currentConfig.copy(preampDb = db.coerceIn(-12f, 12f)))

    override fun setInAppAudioFx(enabled: Boolean) = pushConfig(currentConfig.copy(inAppAudioFx = enabled))

    override fun setStableVolume(enabled: Boolean) = pushConfig(currentConfig.copy(stableVolume = enabled))

    override fun setAudioOnly(audioOnly: Boolean) = pushConfig(currentConfig.copy(audioOnly = audioOnly))

    override fun setVideoHidden(hidden: Boolean) {
        if (videoHidden == hidden) return
        videoHidden = hidden
        localEngine?.setConfig(engineConfig)
    }

    override fun selectVideoQuality(quality: String) {
        if (quality == VideoQualityState.AUDIO_ONLY) {
            setAudioOnly(true)
            return
        }
        pushConfig(
            currentConfig.copy(
                preferVideoQuality = quality to nextSeq(),
                audioOnly = false,
            ),
        )
    }

    override fun selectAudioTrack(id: String) {
        localEngine?.selectAudioTrack(id)
    }

    override fun selectCaption(languageCode: String?) {
        pushConfig(
            currentConfig.copy(
                preferCaptionLanguage = (languageCode ?: PlaybackConfig.UNDETERMINED_LANGUAGE) to nextSeq(),
            ),
        )
    }

    override fun setCaptionVisible(visible: Boolean) = pushConfig(currentConfig.copy(captionVisible = visible))

    override fun setScaleMode(mode: ScaleMode) = pushConfig(currentConfig.copy(scaleMode = mode))

    override fun setSleepTimer(durationMs: Long?) {
        if (released) return
        sleepJob?.cancel()
        sleepJob = null
        if (_sleepAfterCurrent.value) {
            _sleepAfterCurrent.value = false
            syncEngineLoop()
        }
        _sleepTimerMs.value = durationMs
        if (durationMs == null) return
        sleepJob = scope.launch {
            var remaining = durationMs
            while (remaining > 0L) {
                val step = minOf(1000L, remaining)
                delay(step)
                remaining -= step
                _sleepTimerMs.value = remaining
            }
            _sleepTimerMs.value = null
            pause()
        }
    }

    override fun setSleepAfterCurrent(enabled: Boolean) {
        if (released) return
        if (enabled) setSleepTimer(null)
        _sleepAfterCurrent.value = enabled
        syncEngineLoop()
        refreshPrepareNext()
    }

    override fun pcmLevels(out: FloatArray): Int =
        if (released || out.isEmpty()) 0 else localEngine?.pcmLevels(out) ?: 0

    override fun pcmWave(out: FloatArray): Int =
        if (released || out.isEmpty()) 0 else localEngine?.pcmWave(out) ?: 0

    override fun presentedFrames(): Int =
        if (released) 0 else localEngine?.presentedFrames() ?: 0

    override fun droppedFrames(): Int =
        if (released) 0 else localEngine?.droppedFrames() ?: 0

    override fun release() {
        if (released) return
        released = true
        scope.cancel()
        localEngine?.release()
        localEngine = null
        _audioSessionId.value = 0
    }

    private fun pushConfig(next: PlaybackConfig) {
        if (next == currentConfig) return
        currentConfig = next
        localEngine?.setConfig(engineConfig)
    }

    private fun syncEngineLoop() {
        pushConfig(currentConfig.copy(loop = controller.effectiveLoopMode == LoopMode.One && !_sleepAfterCurrent.value))
    }

    private fun publishQueue(refreshNext: Boolean = true) {
        _queue.value = controller.state.copy(origin = queueOrigin, lastChange = lastChange)
        if (refreshNext) refreshPrepareNext()
    }

    private fun refreshPrepareNext() {
        val next = if (_sleepAfterCurrent.value || controller.effectiveLoopMode == LoopMode.One) {
            null
        } else {
            controller.peekNext(userInitiated = false)
        }
        if (next != prepareNextIndex || next == null) {
            prepareNextIndex = next
            localEngine?.preload(null)
        }
        prepareNextArmed = false
        maybePreloadNext()
    }

    private fun maybePreloadNext() {
        if (released || prepareNextArmed) return
        val nextIndex = prepareNextIndex ?: return
        if (_sleepAfterCurrent.value || controller.effectiveLoopMode == LoopMode.One) {
            localEngine?.preload(null)
            prepareNextArmed = true
            return
        }
        val engine = localEngine ?: return
        val st = engine.status.value.state as? PlaybackState.Prepared ?: return
        if (!st.playWhenReady || st.buffering || st.ended) return
        val p = engine.progress.value
        val dur = p.durationMs
        if (dur <= 0L) return
        val early = preloadNowGeneration == loadGeneration
        if (!early && (p.positionMs > dur || dur - p.positionMs > PRELOAD_LEAD_MS)) return
        val nextItem = controller.state.items.getOrNull(nextIndex) as? PlayableItem.LocalMedia ?: return
        if (engine.status.value.state.readyToLoad) {
            engine.preload(nextItem)
        }
        prepareNextArmed = true
    }

    private fun loadCurrent(startPositionMs: Long) {
        val item = controller.state.currentItem as? PlayableItem.LocalMedia ?: return
        loadGeneration++
        val engine = ensureEngine()
        if (!engine.status.value.state.readyToLoad) {
            engine.reset("loadCurrent")
        }
        loudnessScale = item.loudnessScale
        engine.load(item, startPositionMs, playWhenReadyIntent, engineConfig)
        refreshPrepareNext()
    }

    internal fun onEngineAutoAdvanced(advancedItem: PlayableItem.LocalMedia) {
        if (released) return
        if (_sleepAfterCurrent.value) {
            _sleepAfterCurrent.value = false
            syncEngineLoop()
            pause()
            return
        }
        if (controller.effectiveLoopMode == LoopMode.One) return
        val next = prepareNextIndex ?: return
        val expected = controller.state.items.getOrNull(next) ?: return
        if (expected.mediaKey != advancedItem.mediaKey) return
        loadGeneration++
        advancedGeneration = loadGeneration
        controller.commitNext(next)
        lastChange = QueueChange.Auto
        loudnessScale = expected.loudnessScale
        localEngine?.setConfig(engineConfig)
        publishQueue(refreshNext = false)
        refreshPrepareNext()
    }

    private fun onTrackEnded() {
        if (advancedGeneration == loadGeneration) return
        if (_sleepAfterCurrent.value) {
            _sleepAfterCurrent.value = false
            syncEngineLoop()
            setPlayWhenReadyIntent(false)
            if (controller.effectiveLoopMode == LoopMode.One) {
                advancedGeneration = loadGeneration
                loadCurrent(0L)
            }
            return
        }
        if (controller.effectiveLoopMode == LoopMode.One) return
        advancedGeneration = loadGeneration
        val next = prepareNextIndex
        if (next != null) {
            controller.commitNext(next)
            lastChange = QueueChange.Auto
            publishQueue(refreshNext = false)
            loadCurrent(0L)
        }
    }

    private fun stopActive() {
        val engine = localEngine
        if (engine != null) {
            engine.stop()
        } else {
            publishStatus(PlaybackStatus())
            _progress.value = Progress()
        }
    }

    private fun setPlayWhenReadyIntent(value: Boolean) {
        playWhenReadyIntent = value
        _status.value = _status.value.copy(playWhenReady = value)
    }

    private fun publishStatus(fromEngine: PlaybackStatus) {
        _status.value = fromEngine.copy(playWhenReady = playWhenReadyIntent)
    }

    private companion object {
        const val DUCK_VOLUME = 0.3f
        const val SMART_PREV_THRESHOLD_MS = 3_000L
        const val PRELOAD_LEAD_MS = 10_000L
    }
}

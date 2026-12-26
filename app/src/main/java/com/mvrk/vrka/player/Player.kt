package com.mvrk.vrka.player

import android.view.ViewGroup
import kotlinx.coroutines.flow.StateFlow

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

interface Player :
    VideoQualitySelectable,
    CaptionSelectable,
    CaptionRenderable,
    AudioTrackSelectable,
    AudioSessionSource {

    val status: StateFlow<PlaybackStatus>
    val progress: StateFlow<Progress>
    val queue: StateFlow<QueueState>
    val config: StateFlow<PlaybackConfig>

    val sleepTimerMs: StateFlow<Long?>
    val sleepAfterCurrent: StateFlow<Boolean>

    val rateLocked: StateFlow<Boolean>
    val orderLock: StateFlow<LoopMode?>
    val queueLocked: StateFlow<Boolean>

    fun setQueue(
        items: List<PlayableItem>,
        playIndex: Int = 0,
        startPositionMs: Long = 0L,
        playWhenReady: Boolean = true,
        queueId: String? = null,
        origin: QueueOrigin = QueueOrigin.History,
    )

    fun add(items: List<PlayableItem>, at: Int? = null, owner: Boolean = true)
    fun addToPlayNext(items: List<PlayableItem>)
    fun moveToPlayNext(index: Int)
    fun move(from: Int, to: Int)
    fun move(fromIndex: Int, toIndex: Int, newIndex: Int)
    fun removeAt(index: Int)
    fun remove(fromIndex: Int, toIndex: Int)
    fun clearQueue()
    fun playAt(index: Int)

    fun play()
    fun pause()
    fun togglePlay()
    fun stop()
    fun seekTo(positionMs: Long)
    fun skipNext()
    fun skipPrev()
    fun fastForward(ms: Long = 10_000L)
    fun rewind(ms: Long = 10_000L)
    fun preloadNext()
    fun reload()

    fun setLoopMode(mode: LoopMode)
    fun setShuffle(enabled: Boolean)
    fun setOrderLock(loopMode: LoopMode?)
    fun setQueueLocked(locked: Boolean)

    var volume: Float
    fun setDucked(ducked: Boolean)
    fun setFadeGain(gain: Float)

    var speed: Float
    fun setPitch(pitch: Float)
    fun setRateLocked(locked: Boolean)

    fun setEqBands(bands: List<Float>)
    fun setEqBand(band: Int, db: Float) {
        val current = config.value.eqBands.toMutableList()
        while (current.size < 10) current.add(0f)
        if (band in 0..9) {
            current[band] = db.coerceIn(-12f, 12f)
            setEqBands(current)
        }
    }
    fun setBassBoost(db: Float)
    fun setVirtualizer(width: Float)
    fun setPreamp(db: Float)
    fun setInAppAudioFx(enabled: Boolean)
    fun setStableVolume(enabled: Boolean)

    fun setAudioOnly(audioOnly: Boolean)
    fun setVideoHidden(hidden: Boolean)
    fun selectVideoQuality(quality: String)
    fun selectCaption(languageCode: String?)
    fun setCaptionVisible(visible: Boolean)
    fun setScaleMode(mode: ScaleMode)

    fun setSleepTimer(durationMs: Long?)
    fun setSleepAfterCurrent(enabled: Boolean)

    fun attachVideoContainer(container: ViewGroup?)
    fun detachVideoContainerIfMatches(container: ViewGroup)

    fun pcmLevels(out: FloatArray): Int
    fun pcmWave(out: FloatArray): Int
    fun presentedFrames(): Int
    fun droppedFrames(): Int

    fun release()
}

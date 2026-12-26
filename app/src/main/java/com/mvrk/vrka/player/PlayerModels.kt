package com.mvrk.vrka.player

import kotlinx.coroutines.flow.StateFlow
import kotlin.math.pow

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

enum class LoopMode {
    None,
    One,
    All,
}

enum class ScaleMode {
    CONTAIN,
    COVER,
    FILL,
}

enum class QueueChange {
    Load,
    Auto,
    User,
}

enum class QueueOrigin {
    History,
    External,
    Unknown,
}

internal const val STABLE_VOLUME_STRENGTH = 0.5f

internal fun softenedLoudnessGain(gain: Float): Float =
    1f - (1f - gain.coerceIn(0f, 1f)) * STABLE_VOLUME_STRENGTH

sealed interface PlayableItem {
    val displayTitle: String
    val displaySubtitle: String?
    val displayThumbnailUrl: String?
    val displayDuration: String?
    val durationMs: Long?
    val jobId: String? get() = null
    val loudnessScale: Float get() = 1f
    val mediaKey: String

    data class LocalMedia(
        val uri: String,
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val thumbnailUrl: String? = null,
        override val jobId: String? = null,
        val outputUris: List<String> = listOf(uri),
        val subtitleUris: List<String> = emptyList(),
        override val durationMs: Long? = null,
        val durationText: String? = null,
        val sourceUrl: String? = null,
        val actualResolution: String? = null,
        val mediaSizeBytes: Long? = null,
        val loudnessGainDb: Double? = null,
    ) : PlayableItem {
        override val loudnessScale: Float
            get() = loudnessGainDb?.let { softenedLoudnessGain(10.0.pow(minOf(it, 0.0) / 20).toFloat()) } ?: 1f

        override val displayTitle: String
            get() = title?.takeIf { it.isNotBlank() } ?: uri.substringAfterLast('/')

        override val displaySubtitle: String?
            get() = listOfNotNull(artist?.takeIf { it.isNotBlank() }, album?.takeIf { it.isNotBlank() })
                .joinToString(" · ")
                .ifEmpty { null }

        override val displayThumbnailUrl: String?
            get() = thumbnailUrl

        override val displayDuration: String?
            get() = durationText?.takeIf { it.isNotBlank() }
                ?: durationMs?.takeIf { it > 0L }?.let(::formatProgressClock)

        override val mediaKey: String
            get() = jobId?.takeIf { it.isNotBlank() }?.let { "$it|$uri" } ?: uri
    }
}

sealed class PlaybackState(val readyToLoad: Boolean) {
    data class Uninitialized(val isInitializing: Boolean) : PlaybackState(readyToLoad = false)

    data class Error(val error: PlayerError) :
        PlaybackState(readyToLoad = !error.needReset)

    data object Idle : PlaybackState(readyToLoad = true)

    data class Prepared(
        val playWhenReady: Boolean,
        val buffering: Boolean,
        val ended: Boolean,
    ) : PlaybackState(readyToLoad = true)
}

fun PlaybackState.isPlaying(): Boolean = (this as? PlaybackState.Prepared)?.playWhenReady == true

fun PlaybackState.isEnded(): Boolean = (this as? PlaybackState.Prepared)?.ended == true

fun showsVideo(config: PlaybackConfig, quality: VideoQualityState): Boolean =
    !config.audioOnly &&
        quality.preferredQuality != VideoQualityState.AUDIO_ONLY &&
        quality.actualQuality != VideoQualityState.AUDIO_ONLY

fun isPlaying(status: PlaybackStatus, queue: QueueState): Boolean =
    queue.currentItem != null && status.playWhenReady

data class PlaybackConfig(
    val preferVideoQuality: Pair<String, Long> = VideoQualityState.AUTO to 0L,
    val audioOnly: Boolean = false,
    val captionVisible: Boolean = true,
    val volume: Float = 1f,
    val speed: Float = 1f,
    val pitchFactor: Float = 1f,
    val eqBands: List<Float> = List(10) { 0f },
    val bassBoostDb: Float = 0f,
    val virtualizer: Float = 1f,
    val preampDb: Float = 0f,
    val inAppAudioFx: Boolean = true,
    val stableVolume: Boolean = true,
    val loop: Boolean = false,
    val preferCaptionLanguage: Pair<String, Long> = UNDETERMINED_LANGUAGE to 0L,
    val scaleMode: ScaleMode = ScaleMode.CONTAIN,
    val videoHidden: Boolean = false,
) {
    init {
        require(volume in 0f..1f) { "volume out of range: $volume" }
    }

    companion object {
        const val UNDETERMINED_LANGUAGE = "und"
    }
}

data class PlayerError(
    val code: String,
    val message: String? = null,
    val userMessage: String? = null,
    val canRetry: Boolean = true,
    val needReset: Boolean = false,
    val cause: Throwable? = null,
) {
    companion object {
        const val FILE_MISSING = "file_missing"
        const val FOLDER_ACCESS_LOST = "folder_access_lost"
        const val VIDEO_DECODER_FAILED = "E60064"
        const val PLAYBACK_ERROR = "E60060"
    }
}

data class VideoSize(
    val width: Int,
    val height: Int,
    val pixelWidthHeightRatio: Float = 1f,
) {
    val aspectRatio: Float
        get() = if (height > 0) (width * pixelWidthHeightRatio) / height else 0f
}

data class Progress(
    val positionMs: Long = 0L,
    val durationMs: Long = DURATION_UNKNOWN,
    val bufferedPositionMs: Long = 0L,
    val seekable: Boolean = true,
    val isLive: Boolean = false,
    val seekableStartMs: Long = 0L,
    val seekableEndMs: Long = 0L,
) {
    val progressLabel: String?
        get() = if (durationMs > 0L || positionMs > 0L) formatProgressClock(positionMs) else null

    val durationLabel: String?
        get() = if (isLive) null else durationMs.takeIf { it > 0L }?.let(::formatProgressClock)

    companion object {
        const val DURATION_UNKNOWN: Long = -1L

        fun of(
            positionMs: Long,
            durationMs: Long,
            bufferedPositionMs: Long = 0L,
            seekable: Boolean = true,
        ): Progress {
            val dur = if (durationMs > 0L) durationMs else DURATION_UNKNOWN
            val pos = if (dur > 0L) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
            return Progress(
                positionMs = pos,
                durationMs = dur,
                bufferedPositionMs = bufferedPositionMs.coerceAtLeast(0L),
                seekable = seekable,
            )
        }
    }
}

fun formatProgressClock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    val mm = m.toString().padStart(2, '0')
    val ss = s.toString().padStart(2, '0')
    return if (h > 0) "$h:$mm:$ss" else "$mm:$ss"
}

data class PlaybackStatus(
    val state: PlaybackState = PlaybackState.Uninitialized(isInitializing = false),
    val videoSize: VideoSize? = null,
    val live: Boolean = false,
    val playWhenReady: Boolean = (state as? PlaybackState.Prepared)?.playWhenReady == true,
) {
    val error: PlayerError? get() = (state as? PlaybackState.Error)?.error
    fun showsPause(): Boolean = playWhenReady && !state.isEnded()
}

data class VideoQualityOption(val quality: String, val label: String)

data class VideoQualityState(
    val options: List<VideoQualityOption>,
    val actualQuality: String,
    val preferredQuality: String,
) {
    companion object {
        const val AUTO = "auto"
        const val AUDIO_ONLY = "zero"
        val DEFAULT = VideoQualityState(emptyList(), AUTO, AUTO)

        val LOCAL_BASE_OPTIONS = listOf(
            VideoQualityOption(AUDIO_ONLY, "Audio-only"),
            VideoQualityOption(AUTO, "Auto"),
        )

        private val LADDER = listOf(
            VideoQualityOption("tiny", "144p") to 144,
            VideoQualityOption("small", "240p") to 240,
            VideoQualityOption("medium", "360p") to 360,
            VideoQualityOption("large", "480p") to 480,
            VideoQualityOption("hd720", "720p") to 720,
            VideoQualityOption("hd1080", "1080p") to 1080,
            VideoQualityOption("hd1440", "1440p") to 1440,
            VideoQualityOption("hd2160", "4K") to 2160,
            VideoQualityOption("hd2880", "5K") to 2880,
            VideoQualityOption("highres", "8K") to 4320,
        )

        fun optionForHeight(heightPx: Int): VideoQualityOption =
            LADDER.lastOrNull { heightPx >= it.second }?.first ?: LADDER.first().first

        fun heightForQuality(quality: String): Int? =
            LADDER.firstOrNull { it.first.quality == quality }?.second
    }
}

interface VideoQualitySelectable {
    val videoQuality: StateFlow<VideoQualityState>
}

data class CaptionTrack(
    val languageCode: String,
    val displayName: String,
    val id: String = languageCode,
)

data class CaptionLine(val id: Int, val text: String)

data class CaptionState(
    val tracks: List<CaptionTrack>,
    val selectedLanguage: String?,
) {
    companion object {
        val DEFAULT = CaptionState(emptyList(), null)
    }
}

interface CaptionSelectable {
    val captions: StateFlow<CaptionState>
}

interface CaptionRenderable {
    val captionLines: StateFlow<List<CaptionLine>>
}

data class AudioTrack(val id: String, val displayName: String)

data class AudioTrackState(
    val tracks: List<AudioTrack>,
    val selectedId: String?,
) {
    companion object {
        val DEFAULT = AudioTrackState(emptyList(), null)
    }
}

interface AudioTrackSelectable {
    val audioTracks: StateFlow<AudioTrackState>
    fun selectAudioTrack(id: String)
}

interface AudioSessionSource {
    val audioSessionId: StateFlow<Int>
}

interface MediaEngine<in S : PlayableItem> {
    val status: StateFlow<PlaybackStatus>
    val progress: StateFlow<Progress>

    fun init()

    fun load(
        source: S,
        startPositionMs: Long = 0L,
        playWhenReady: Boolean = true,
        config: PlaybackConfig = PlaybackConfig(),
    )

    fun preload(source: S?) {}

    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setConfig(config: PlaybackConfig)
    fun stop()
    fun reset(reason: String = "")
    fun release()

    fun pcmLevels(out: FloatArray): Int = 0
    fun pcmWave(out: FloatArray): Int = 0
    fun presentedFrames(): Int = 0
    fun droppedFrames(): Int = 0
}

interface LocalPlayer :
    MediaEngine<PlayableItem.LocalMedia>,
    VideoQualitySelectable,
    CaptionSelectable,
    CaptionRenderable,
    AudioTrackSelectable,
    AudioSessionSource
